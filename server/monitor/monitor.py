#!/usr/bin/env python3
"""Private status dashboard. AMI and handset telemetry are distinct observations."""
import base64
import hashlib
import hmac
import json
import os
import re
from datetime import datetime
from zoneinfo import ZoneInfo
from pathlib import Path
import secrets
import socket
import sqlite3
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from http.cookies import CookieError, SimpleCookie
from urllib.parse import urlsplit

HERE = Path(__file__).resolve().parent
HANDSET_STALE_SECONDS = 45 * 60
TELEMETRY_ALERT_SECONDS = 90 * 60
MAINTENANCE_TIMEZONE = 'Asia/Shanghai'


def validate_maintenance(data):
    if not isinstance(data, dict):
        raise ValueError('维护设置格式无效')
    if type(data.get('enabled')) is not bool:
        raise ValueError('请选择是否启用计划维护')
    if 'windows' in data:
        windows = data['windows']
        if not isinstance(windows, list) or not 1 <= len(windows) <= 8:
            raise ValueError('请设置 1 至 8 个维护时段')
        cleaned = []
        for window in windows:
            if not isinstance(window, dict):
                raise ValueError('维护时段格式无效')
            checked = validate_maintenance(dict(enabled=True, start=window.get('start'), end=window.get('end')))
            cleaned.append(dict(start=checked['start'], end=checked['end']))
        return dict(enabled=data['enabled'], windows=cleaned)
    for key in ('start', 'end'):
        value = data.get(key)
        if not isinstance(value, str) or not re.fullmatch(r'(?:[01][0-9]|2[0-3]):[0-5][0-9]', value):
            raise ValueError('请输入有效的开始和结束时间')
    start, end = [int(data[k][:2]) * 60 + int(data[k][3:]) for k in ('start', 'end')]
    if not 1 <= (end - start) % 1440 <= 120:
        raise ValueError('维护时段应为 1 分钟至 2 小时')
    return {key: data[key] for key in ('enabled', 'start', 'end')}


def maintenance_active(config, now):
    if not config['enabled']:
        return False
    if 'windows' in config:
        return any(maintenance_active(dict(enabled=True, **window), now) for window in config['windows'])
    local = datetime.fromtimestamp(now, ZoneInfo(MAINTENANCE_TIMEZONE))
    minute = local.hour * 60 + local.minute
    start, end = [int(config[k][:2]) * 60 + int(config[k][3:]) for k in ('start', 'end')]
    return start <= minute < end if start < end else minute >= start or minute < end


def password_hash(password, salt):
    return hashlib.scrypt(password.encode(), salt=bytes.fromhex(salt), n=16384, r=8, p=1).hex()


class Ami:
    def __init__(self, config):
        self.sock = socket.create_connection(('127.0.0.1', config['ami_port']), timeout=5)
        self.file = self.sock.makefile('rb')
        self.file.readline()
        try:
            self.action('Login', Username=config['ami_user'], Secret=config['ami_secret'], Events='off')
        except Exception:
            self.close()
            raise

    def frame(self):
        result = {}
        total = 0
        while True:
            raw = self.file.readline(16385)
            total += len(raw)
            if not raw or total > 65536:
                raise ConnectionError('Invalid AMI frame')
            line = raw.decode(errors='replace').strip('\r\n')
            if not line:
                if result:
                    return result
                continue
            if ': ' in line:
                key, value = line.split(': ', 1)
                result[key] = value

    def action(self, action, complete=None, **fields):
        aid = secrets.token_hex(8)
        fields = dict(Action=action, ActionID=aid, **fields)
        if any('\r' in str(v) or '\n' in str(v) for v in fields.values()):
            raise ValueError('Invalid AMI value')
        self.sock.sendall(('\r\n'.join(f'{k}: {v}' for k, v in fields.items()) + '\r\n\r\n').encode())
        events = []
        deadline = time.monotonic() + 8
        while time.monotonic() < deadline:
            frame = self.frame()
            if frame.get('ActionID') != aid:
                continue
            if frame.get('Response') == 'Error':
                raise ConnectionError('AMI action rejected')
            if frame.get('Response') == 'Success' and not complete:
                return frame
            if frame.get('Event') == complete:
                return events
            if 'Event' in frame:
                events.append(frame)
        raise TimeoutError('AMI action timed out')

    def close(self):
        self.file.close()
        self.sock.close()


def contact_summary(contacts, endpoint, now=None):
    now = time.time() if now is None else now
    rows = [c for c in contacts if c.get('Endpoint') == endpoint]
    # Expired dynamic contacts must not count as a valid registration, even if
    # Asterisk has not removed their last successful qualification result yet.
    active = [c for c in rows if not str(c.get('ExpirationTime', '')).isdigit()
              or int(c['ExpirationTime']) == 0 or int(c['ExpirationTime']) > now]
    live = [c for c in active if c.get('Status') == 'Reachable']
    state = ('reachable' if live else 'missing' if not active else
             'unreachable' if all(c.get('Status') == 'Unreachable' for c in active) else 'unknown')
    push = any('sipis' in c.get('UserAgent', '').lower() for c in live)
    direct = any('sipis' not in c.get('UserAgent', '').lower() for c in live)
    rtt = [float(c['RoundtripUsec']) / 1000 for c in live if c.get('RoundtripUsec', '').replace('.', '', 1).isdigit()]
    return dict(reachable=bool(live), registered=bool(active), probe_state=state,
                contacts=len(active), push=push, direct=direct,
                rtt_ms=round(min(rtt), 1) if rtt else None)


def endpoint_policy(summary, name):
    state = summary.get('probe_state', 'unknown')
    healthy = True if state == 'reachable' else False if state in ('missing', 'unreachable') else None
    debounce = 300 if name == 'gateway' and state == 'unreachable' else 90
    recovery = 60 if name == 'gateway' else 15
    reason = {'reachable': '服务器已重新确认 SIP 探测可达。',
              'missing': '服务器未找到有效 SIP 注册，持续至少 90 秒。',
              'unreachable': f'注册记录仍在，但 SIP 探测持续至少 {debounce} 秒未通过；不代表手机程序已停止。',
              'unknown': 'SIP 探测状态未知，暂不能判断链路是否可达。'}[state]
    return healthy, debounce, recovery, reason


def validate_telemetry(data):
    if not isinstance(data, dict) or data.get('version') != 1:
        raise ValueError('Unsupported telemetry')
    clean = {'version': 1}
    for key in ('takeover', 'sip_ready', 'cellular_ready', 'audio_ready', 'charging', 'sms_enabled'):
        if type(data.get(key)) is not bool:
            raise ValueError('Invalid boolean')
        clean[key] = data[key]
    for key, maximum in (('battery', 100), ('pending_sms', 1000000), ('uptime_seconds', 315360000), ('sim_count', 16)):
        value = data.get(key)
        if type(value) is not int or not 0 <= value <= maximum:
            raise ValueError('Invalid integer')
        clean[key] = value
    if data.get('shizuku') not in ('CONNECTED', 'SHIZUKU_NOT_RUNNING', 'PERMISSION_REQUIRED', 'DISCONNECTED', 'BINDING', 'UNKNOWN'):
        raise ValueError('Invalid Shizuku state')
    clean['shizuku'] = data['shizuku']
    return clean


def handset_condition(report, now):
    if now - report['received_at'] >= HANDSET_STALE_SECONDS:
        return None, '手机详细状态超过 45 分钟未更新，运行状态暂不能确认。'
    problems = []
    if report['shizuku'] != 'CONNECTED':
        problems.append('Shizuku 未连接')
    # This legacy field includes SIP readiness, not just cellular/SIM health.
    if report.get('audio_ready') is False:
        problems.append('通话音频未就绪')
    if report.get('sim_count') == 0:
        problems.append('未检测到可用 SIM 卡')
    if not report['cellular_ready'] and report['sip_ready']:
        problems.append('通话网关未就绪，请检查权限及音频准备状态')
    if not report['takeover']:
        problems.append('网关接管已关闭')
    if not report['sip_ready']:
        problems.append('手机报告 SIP 未就绪')
    return (False, '手机最新上报：' + '；'.join(problems) + '。') if problems else (True, '已收到有效手机上报，网关准备状态正常。')


class Store:
    def __init__(self, path):
        self.lock = threading.RLock()
        self.db = sqlite3.connect(path, check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        self.db.executescript('''
        PRAGMA journal_mode=WAL;
        CREATE TABLE IF NOT EXISTS kv (key TEXT PRIMARY KEY, value TEXT NOT NULL);
        CREATE TABLE IF NOT EXISTS events (id INTEGER PRIMARY KEY, at REAL, name TEXT, healthy INTEGER);
        CREATE TABLE IF NOT EXISTS outbox (id INTEGER PRIMARY KEY, at REAL, body TEXT, submitted REAL, retry REAL DEFAULT 0);
        CREATE TABLE IF NOT EXISTS sessions (hash TEXT PRIMARY KEY, expires REAL);
        CREATE TABLE IF NOT EXISTS observations (id INTEGER PRIMARY KEY, at REAL, name TEXT, state TEXT, contacts INTEGER, rtt_ms REAL);
        CREATE TABLE IF NOT EXISTS telemetry (id INTEGER PRIMARY KEY, at REAL, report TEXT NOT NULL);
        ''')
        if 'reason' not in {row[1] for row in self.db.execute('PRAGMA table_info(events)')}:
            self.db.execute("ALTER TABLE events ADD COLUMN reason TEXT NOT NULL DEFAULT ''")
            self.db.commit()

    def get(self, key, default=None):
        with self.lock:
            row = self.db.execute('SELECT value FROM kv WHERE key=?', (key,)).fetchone()
            return json.loads(row[0]) if row else default

    def set(self, key, value):
        with self.lock, self.db:
            self.db.execute('INSERT OR REPLACE INTO kv VALUES(?,?)', (key, json.dumps(value)))

    def receive_report(self, data, now):
        # Persist only the validated, non-sensitive fields, for incident timelines.
        report = validate_telemetry(data)
        report['received_at'] = now
        encoded = json.dumps(report)
        with self.lock, self.db:
            self.db.execute('INSERT OR REPLACE INTO kv VALUES(?,?)', ('handset', encoded))
            self.db.execute('INSERT INTO telemetry(at,report) VALUES(?,?)', (now, encoded))

    def record_probe(self, name, summary, now):
        # Keep only state transitions, without contact addresses or credentials.
        value = dict(state=summary.get('probe_state', 'unknown'), contacts=summary.get('contacts', 0))
        with self.lock, self.db:
            if self.get('probe:' + name) != value:
                self.db.execute('INSERT INTO observations(at,name,state,contacts,rtt_ms) VALUES(?,?,?,?,?)',
                                (now, name, value['state'], value['contacts'], summary.get('rtt_ms')))
                self.set('probe:' + name, value)

    def observe(self, name, healthy, now, debounce=90, recovery=15, reason='', notify=True):
        """Unknown observations never produce a false endpoint-down event."""
        if healthy is None:
            with self.lock:
                state = self.get('watch:' + name)
                if state:
                    state.update(candidate=None, since=now, observed_at=now)
                    self.set('watch:' + name, state)
            return
        with self.lock, self.db:
            state = self.get('watch:' + name)
            if state is None:
                self.set('watch:' + name, dict(stable=True, candidate=healthy, since=now,
                                             observed_at=now, candidate_reason=reason, alerted=False))
                return
            # Existing confirmed outages were already submitted by older versions.
            state.setdefault('alerted', not state['stable'])
            gap = now - state.get('observed_at', now)
            if (state['candidate'] != healthy or state.get('candidate_reason', '') != reason
                    or gap > 60 or gap < 0):
                state.update(candidate=healthy, since=now)
            state.update(observed_at=now, candidate_reason=reason)
            confirmed = now - state['since'] >= (recovery if healthy else debounce)
            if state['stable'] != healthy and confirmed:
                state['stable'] = healthy
                event_reason = reason + (('（由 SIP 链路统一通知。）' if name == 'handset'
                                         else '（计划维护期间，仅记录。）') if not notify else '')
                self.db.execute('INSERT INTO events(at,name,healthy,reason) VALUES(?,?,?,?)', (now, name, healthy, event_reason))
            # Evaluate on every confirmed poll so an outage that outlasts a
            # maintenance window is reported, including after a monitor restart.
            needs_message = (healthy and state['alerted']) or (not healthy and not state['alerted'])
            if confirmed and notify and needs_message:
                labels = {'gateway': '华为 SIP 链路', 'handset': '华为网关状态', 'telemetry': '华为状态上报', 'iphone': 'iPhone SIP / 推送注册', 'pbx': '电话服务器'}
                when = time.strftime('%m-%d %H:%M', time.localtime(now))
                detail = ('\n' + reason) if reason else ''
                body = f"SIM 中继 · {'已恢复' if healthy else '异常'}\n{labels[name]}\n发生时间：{when}{detail}\n打开状态页查看详情。iPhone 代注册在线不等于实机收到通知。"
                self.enqueue(body, now)
                state['alerted'] = not healthy
            self.set('watch:' + name, state)

    def enqueue(self, body, now):
        with self.lock, self.db:
            self.db.execute('INSERT INTO outbox(at,body) VALUES(?,?)', (now, body))

    def prune(self, now):
        with self.lock, self.db:
            self.db.execute('DELETE FROM sessions WHERE expires<?', (now,))
            self.db.execute('DELETE FROM events WHERE at<?', (now - 7 * 86400,))
            self.db.execute('DELETE FROM observations WHERE at<?', (now - 7 * 86400,))
            self.db.execute('DELETE FROM telemetry WHERE at<?', (now - 7 * 86400,))
            self.db.execute('DELETE FROM outbox WHERE at<?', (now - 86400,))


class Monitor:
    def __init__(self, config):
        self.config = config
        self.store = Store(config['database'])
        self.lock = threading.RLock()
        self.observation = {'checked_at': 0, 'pbx': False, 'gateway': {}, 'iphone': {}}
        self.failures = {}

    def maintenance(self, now):
        config = self.store.get('maintenance', dict(enabled=False, start='03:00', end='03:15'))
        return dict(**config, timezone=MAINTENANCE_TIMEZONE, active=maintenance_active(config, now))

    def snapshot(self):
        now = time.time()
        with self.lock:
            result = dict(self.observation)
        result['monitor_fresh'] = now - result['checked_at'] < 60
        report = self.store.get('handset')
        result['handset'] = report
        result['handset_fresh'] = bool(report and now - report['received_at'] < HANDSET_STALE_SECONDS)
        result['server_time'] = now
        result['maintenance'] = self.maintenance(now)
        result['last_confirmed'] = self.store.get('last_confirmed')
        challenge = self.store.get('challenge')
        result['test_pending'] = bool(challenge and challenge['expires'] > now)
        with self.store.lock:
            result['events'] = [dict(row) for row in self.store.db.execute('SELECT at,name,healthy,reason FROM events ORDER BY id DESC LIMIT 12')]
            result['gateway_alert_confirmed'] = self.store.get('watch:gateway', {}).get('stable') is False
            result['notification_queue'] = self.store.db.execute('SELECT count(*) FROM outbox WHERE submitted IS NULL AND at>?', (now - 86400,)).fetchone()[0]
        return result

    def observe_handset(self, now):
        report = self.store.get('handset')
        if not report:
            return
        # A late report is missing evidence, not evidence of a gateway failure.
        healthy, reason = handset_condition(report, now)
        # SIP loss also clears composite cellular_ready. Do not silence independent
        # Shizuku/audio/takeover faults during router maintenance.
        sip_only = (healthy is False and not report['sip_ready'] and report['shizuku'] == 'CONNECTED'
                    and report['takeover'] and report.get('audio_ready') is True
                    and report.get('sim_count', 0) > 0)
        # Only the endpoint watcher pages for SIP. Keep the raw phone event
        # for diagnosis, without opening a second notification lifecycle.
        self.store.observe('handset', healthy, now, reason=reason, notify=not sip_only)
        reporting = now - report['received_at'] < TELEMETRY_ALERT_SECONDS
        reason = ('已重新收到手机详细状态上报。' if reporting else
                  '手机详细状态持续 90 分钟未上报，请检查上报任务或网络；SIP 连接由服务器独立监测，这不等于电话网关已停止。')
        # The age threshold already supplies the delay; no extra failure debounce.
        self.store.observe('telemetry', reporting, now, debounce=0, reason=reason)

    def poll(self):
        now = time.time()
        manager = None
        try:
            manager = Ami(self.config)
            contacts = manager.action('PJSIPShowContacts', complete='ContactListComplete')
            observation = dict(checked_at=now, pbx=True,
                gateway=contact_summary(contacts, self.config['gateway']),
                iphone=contact_summary(contacts, self.config['destination']))
        except (OSError, ValueError):
            observation = dict(checked_at=now, pbx=False, gateway={}, iphone={})
        with self.lock:
            self.observation = observation
        self.store.observe('pbx', observation['pbx'], now)
        for name in ('gateway', 'iphone'):
            summary = observation[name] if observation['pbx'] else {}
            self.store.record_probe(name, summary, now)
            healthy, debounce, recovery, reason = endpoint_policy(summary, name)
            notify = not (name == 'gateway' and healthy is False and self.maintenance(now)['active'])
            self.store.observe(name, healthy, now, debounce=debounce, recovery=recovery, reason=reason, notify=notify)
        self.observe_handset(now)
        try:
            if manager and observation['pbx'] and observation['iphone']['reachable']:
                with self.store.lock:
                    rows = self.store.db.execute('SELECT id,body FROM outbox WHERE submitted IS NULL AND retry<=? AND at>? ORDER BY id LIMIT 5', (now, now - 86400)).fetchall()
                for row in rows:
                    with self.store.lock, self.store.db:
                        self.store.db.execute('UPDATE outbox SET retry=? WHERE id=?', (now + 60, row['id']))
                    manager.action('MessageSend', Destination='pjsip:' + self.config['destination'],
                        From='sip:SIM-Relay-Status@' + self.config['sip_domain'],
                        Base64Body=base64.b64encode(row['body'].encode()).decode())
                    with self.store.lock, self.store.db:
                        self.store.db.execute('UPDATE outbox SET submitted=? WHERE id=?', (time.time(), row['id']))
        except (OSError, ValueError):
            pass  # Retry submission; AMI acceptance is explicitly not a delivery receipt.
        finally:
            if manager:
                manager.close()
        self.store.prune(now)

    def run(self):
        while True:
            try:
                self.poll()
            except Exception as exc:
                print('Monitor poll failed:', type(exc).__name__, flush=True)
            time.sleep(15)


class Handler(BaseHTTPRequestHandler):
    server_version = 'SIMRelay'

    def log_message(self, *_):
        pass  # Never log credentials, tokens, SMS text or confirmation codes.

    @property
    def monitor(self):
        return self.server.monitor

    def send(self, code, data, cookie=None, content_type='application/json; charset=utf-8'):
        body = json.dumps(data, ensure_ascii=False).encode() if content_type.startswith('application/json') else data
        self.send_response(code)
        self.send_header('Content-Type', content_type)
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('X-Frame-Options', 'DENY')
        self.send_header('Referrer-Policy', 'no-referrer')
        self.send_header('Content-Security-Policy', "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
        if cookie:
            self.send_header('Set-Cookie', cookie)
        self.end_headers()
        self.wfile.write(body)

    def session_hash(self):
        try:
            cookie = SimpleCookie(self.headers.get('Cookie', ''))
            value = cookie['sim_session'].value
            if len(value) > 200:
                return ''
            return hashlib.sha256(value.encode()).hexdigest()
        except (KeyError, ValueError, CookieError):
            return ''

    def authorized(self):
        with self.monitor.store.lock:
            return self.monitor.store.db.execute('SELECT 1 FROM sessions WHERE hash=? AND expires>?', (self.session_hash(), time.time())).fetchone() is not None

    def do_GET(self):
        path = urlsplit(self.path).path
        files = {'/': ('index.html', 'text/html; charset=utf-8'), '/app.js': ('app.js', 'text/javascript; charset=utf-8'), '/style.css': ('style.css', 'text/css; charset=utf-8'), '/icon.svg': ('icon.svg', 'image/svg+xml')}
        if path in files:
            name, kind = files[path]
            return self.send(200, (HERE / 'static' / name).read_bytes(), content_type=kind)
        if path == '/api/status':
            return self.send(200, self.monitor.snapshot()) if self.authorized() else self.send(401, {'error': '请先登录'})
        self.send(404, {'error': 'Not found'})

    def do_POST(self):
        try:
            length = int(self.headers.get('Content-Length', '0'))
            if not 0 < length <= 8192 or not self.headers.get('Content-Type', '').startswith('application/json'):
                return self.send(400, {'error': 'Invalid request'})
            data = json.loads(self.rfile.read(length))
            if not isinstance(data, dict):
                raise ValueError('Invalid body')
            path = urlsplit(self.path).path
            config = self.monitor.config
            if path == '/api/telemetry':
                token = self.headers.get('Authorization', '').removeprefix('Bearer ')
                if not hmac.compare_digest(token, config['agent_token']):
                    return self.send(401, {'error': 'Unauthorized'})
                self.monitor.store.receive_report(data, time.time())
                return self.send(200, {'accepted': True})
            if self.headers.get('Origin') != config['public_url'] or self.headers.get('X-SIM-Relay') != '1':
                return self.send(403, {'error': 'Invalid origin'})
            if path == '/api/login':
                ip = self.headers.get('X-Real-IP', self.client_address[0])
                now = time.time()
                with self.monitor.lock:
                    if len(self.monitor.failures) > 1000:
                        self.monitor.failures = {k: v for k, v in self.monitor.failures.items() if now - v[1] < 900}
                    count, last = self.monitor.failures.get(ip, (0, now))
                    if now - last > 900:
                        count = 0
                    if count >= 10:
                        return self.send(429, {'error': '尝试次数过多，请 15 分钟后重试'})
                    self.monitor.failures[ip] = (count + 1, now)
                password = data.get('password', '')
                if not isinstance(password, str) or len(password) > 256 or not hmac.compare_digest(password_hash(password, config['password_salt']), config['password_hash']):
                    return self.send(401, {'error': '访问口令不正确'})
                token = secrets.token_urlsafe(32)
                with self.monitor.store.lock, self.monitor.store.db:
                    self.monitor.store.db.execute('INSERT INTO sessions VALUES(?,?)', (hashlib.sha256(token.encode()).hexdigest(), now + 14 * 86400))
                with self.monitor.lock:
                    self.monitor.failures.pop(ip, None)
                return self.send(200, {'ok': True}, cookie=f'sim_session={token}; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=1209600')
            if not self.authorized():
                return self.send(401, {'error': '请先登录'})
            if path == '/api/maintenance':
                try:
                    value = validate_maintenance(data)
                except ValueError as error:
                    return self.send(400, {'error': str(error)})
                self.monitor.store.set('maintenance', value)
                return self.send(200, self.monitor.maintenance(time.time()))
            if path == '/api/logout':
                with self.monitor.store.lock, self.monitor.store.db:
                    self.monitor.store.db.execute('DELETE FROM sessions WHERE hash=?', (self.session_hash(),))
                return self.send(200, {'ok': True}, cookie='sim_session=; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=0')
            if path == '/api/test':
                now = time.time()
                with self.monitor.store.lock:
                    old = self.monitor.store.get('challenge')
                    if old and now - old['created'] < 60:
                        return self.send(429, {'error': '请稍候再测试'})
                    code = str(secrets.randbelow(900000) + 100000)
                    self.monitor.store.set('challenge', dict(hash=hashlib.sha256(code.encode()).hexdigest(), created=now, expires=now + 600, attempts=0))
                    self.monitor.store.enqueue(f'SIM 中继 · 收件测试\n确认码：{code}\n请回到状态页输入此码，确认 iPhone 实际收到通知。有效期 10 分钟。', now)
                return self.send(202, {'ok': True})
            if path == '/api/confirm':
                with self.monitor.store.lock:
                    challenge = self.monitor.store.get('challenge')
                    code = data.get('code', '')
                    if not challenge or challenge['expires'] < time.time() or challenge['attempts'] >= 5:
                        return self.send(400, {'error': '请重新发送测试通知'})
                    challenge['attempts'] += 1
                    self.monitor.store.set('challenge', challenge)
                    if not isinstance(code, str) or not hmac.compare_digest(hashlib.sha256(code.encode()).hexdigest(), challenge['hash']):
                        return self.send(400, {'error': '确认码不正确'})
                    self.monitor.store.set('last_confirmed', time.time())
                    self.monitor.store.set('challenge', None)
                return self.send(200, {'ok': True})
            return self.send(404, {'error': 'Not found'})
        except (ValueError, TypeError, json.JSONDecodeError):
            self.send(400, {'error': 'Invalid request'})


def main():
    os.umask(0o077)
    config = json.loads(Path(os.environ.get('SIM_MONITOR_CONFIG', '/etc/sim-relay/monitor.json')).read_text())
    monitor = Monitor(config)
    threading.Thread(target=monitor.run, daemon=True).start()
    server = ThreadingHTTPServer(('127.0.0.1', config.get('http_port', 8766)), Handler)
    server.monitor = monitor
    server.serve_forever()


if __name__ == '__main__':
    main()
