import json
from pathlib import Path
import tempfile
import threading
import time
import unittest
from datetime import datetime
from urllib.request import Request, urlopen
from urllib.error import HTTPError
from http.server import ThreadingHTTPServer

from monitor import Monitor, Handler, Store, contact_summary, endpoint_policy, handset_condition, password_hash, validate_telemetry, validate_maintenance, maintenance_active


class StateTests(unittest.TestCase):
    def test_multiple_maintenance_windows(self):
        config = validate_maintenance(dict(enabled=True, windows=[dict(start='03:00',end='03:15'),dict(start='15:00',end='15:30'),dict(start='23:50',end='00:10')]))
        for clock, expected in [('03:05',True),('15:15',True),('15:30',False),('12:00',False),('00:05',True)]:
            self.assertEqual(expected, maintenance_active(config,datetime.fromisoformat('2026-12-09T'+clock+'+08:00').timestamp()))
        for windows in [[],[{}],None,[dict(start='03:00',end='03:15')]*9]:
            with self.assertRaises(ValueError):
                validate_maintenance(dict(enabled=True,windows=windows))

    def test_maintenance_uses_beijing_time_and_handles_midnight(self):
        config = validate_maintenance(dict(enabled=True, start='03:00', end='03:15'))
        for clock, active in [('02:59:59', False), ('03:00:00', True), ('03:14:59', True), ('03:15:00', False)]:
            at = datetime.fromisoformat('2026-12-06T' + clock + '+08:00').timestamp()
            self.assertEqual(active, maintenance_active(config, at))
        overnight = validate_maintenance(dict(enabled=True, start='23:50', end='00:10'))
        for clock, active in [('23:55', True), ('00:05', True), ('00:10', False)]:
            self.assertEqual(active, maintenance_active(overnight, datetime.fromisoformat('2026-12-06T' + clock + '+08:00').timestamp()))
        for start, end in [('03:00', '03:00'), ('25:00', '03:15'), ('03:00', '06:00')]:
            with self.assertRaises(ValueError):
                validate_maintenance(dict(enabled=True, start=start, end=end))

    def test_maintenance_outage_and_recovery_are_recorded_without_notifications(self):
        with tempfile.TemporaryDirectory() as directory:
            store = Store(str(Path(directory) / 'status.db'))
            store.observe('gateway', True, 0)
            for at in (30, 60, 90, 120):
                store.observe('gateway', False, at, notify=False)
            for at in (150, 180, 210):
                store.observe('gateway', True, at, recovery=60)
            store.observe('gateway', True, 240)
            self.assertEqual([0, 1], [r[0] for r in store.db.execute('SELECT healthy FROM events ORDER BY id')])
            self.assertEqual(0, store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            store.db.close()

    def test_maintenance_overrun_notifies_once_after_restart(self):
        with tempfile.TemporaryDirectory() as directory:
            path = str(Path(directory) / 'status.db')
            store = Store(path)
            store.observe('gateway', True, 0)
            for at in (30, 60, 90, 120):
                store.observe('gateway', False, at, notify=False)
            store.db.close()
            store = Store(path)
            store.observe('gateway', False, 150)
            store.observe('gateway', False, 180)
            self.assertEqual(1, store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            store.observe('gateway', True, 210)
            store.observe('gateway', True, 240)
            self.assertEqual(2, store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            store.db.close()

    def test_maintenance_does_not_suppress_shizuku_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            monitor = Monitor(dict(database=str(Path(directory) / 'status.db')))
            monitor.store.set('maintenance',dict(enabled=True,start='03:00',end='03:15'))
            start = datetime.fromisoformat('2026-12-06T03:01:00+08:00').timestamp()
            report = dict(received_at=start, shizuku='CONNECTED', takeover=True, cellular_ready=False,
                          sip_ready=False, audio_ready=True, sim_count=1)
            monitor.store.set('handset', report)
            for offset in range(0, 121, 15):
                monitor.observe_handset(start + offset)
            self.assertEqual(0, monitor.store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            report.update(shizuku='DISCONNECTED', received_at=start + 135)
            monitor.store.set('handset', report)
            for offset in range(135, 241, 15):
                monitor.observe_handset(start + offset)
            self.assertEqual(1, monitor.store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            self.assertIn('Shizuku', monitor.store.db.execute('SELECT body FROM outbox').fetchone()[0])
            monitor.store.db.close()

    def test_single_sip_notification_pair_with_delayed_phone_recovery(self):
        with tempfile.TemporaryDirectory() as directory:
            monitor = Monitor(dict(database=str(Path(directory) / 'status.db')))
            store = monitor.store
            for at in range(0, 540, 15):
                ready = at >= 465
                store.set('handset', dict(received_at=at, shizuku='CONNECTED', takeover=True,
                    cellular_ready=ready, sip_ready=ready, audio_ready=True, sim_count=1))
                monitor.observe_handset(at)
                state = 'missing' if 30 <= at < 180 else 'reachable'
                ok, delay, recovery, reason = endpoint_policy(dict(probe_state=state), 'gateway')
                store.observe('gateway', ok, at, delay, recovery, reason)
            rows = store.db.execute('SELECT at,body FROM outbox ORDER BY id').fetchall()
            self.assertEqual([120, 240], [r[0] for r in rows])
            self.assertTrue(all('华为 SIP 链路' in r[1] for r in rows))
            self.assertEqual(4, store.db.execute('SELECT count(*) FROM events').fetchone()[0])
            store.db.close()

    def test_push_registration_is_not_handset_direct_registration(self):
        contacts = [dict(Endpoint='iphone', Status='Reachable', UserAgent='Acrobits SIPIS', RoundtripUsec='74000')]
        result = contact_summary(contacts, 'iphone')
        self.assertTrue(result['push'])
        self.assertFalse(result['direct'])
        self.assertEqual(74, result['rtt_ms'])
        self.assertFalse(contact_summary(contacts, 'mate40')['reachable'])

    def test_unknown_or_unreachable_is_not_ready(self):
        self.assertFalse(contact_summary([dict(Endpoint='iphone', Status='Unknown')], 'iphone')['reachable'])
        self.assertFalse(contact_summary([dict(Endpoint='iphone', Status='Unreachable')], 'iphone')['reachable'])

    def test_debounce_recovery_persistence_and_unknown(self):
        with tempfile.TemporaryDirectory() as directory:
            path = str(Path(directory) / 'status.db')
            store = Store(path)
            store.observe('gateway', True, 0)
            store.observe('gateway', False, 10)
            store.observe('gateway', False, 40)
            store.observe('gateway', False, 70)
            store.observe('gateway', False, 80)
            self.assertEqual(0, store.db.execute('SELECT count(*) FROM events').fetchone()[0])
            store.observe('gateway', None, 90)
            store.observe('gateway', False, 101)
            self.assertEqual(0, store.db.execute('SELECT count(*) FROM events').fetchone()[0])
            store.observe('gateway', False, 131)
            store.observe('gateway', False, 161)
            store.observe('gateway', False, 192)
            store.db.close()
            store = Store(path)
            store.observe('gateway', False, 200)
            self.assertEqual(1, store.db.execute('SELECT count(*) FROM events').fetchone()[0])
            store.observe('gateway', True, 210)
            store.observe('gateway', True, 226)
            self.assertEqual([0, 1], [r[0] for r in store.db.execute('SELECT healthy FROM events ORDER BY id')])
            self.assertEqual(2, store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            store.db.close()

    def test_unknown_does_not_create_initial_alarm(self):
        with tempfile.TemporaryDirectory() as directory:
            store = Store(str(Path(directory) / 'status.db'))
            store.observe('iphone', None, 0)
            store.observe('iphone', None, 1000)
            self.assertIsNone(store.get('watch:iphone'))
            store.db.close()

    def test_registration_and_qualification_are_distinct(self):
        for status, expected, health in [('Reachable', 'reachable', True),
                ('Unreachable', 'unreachable', False), ('Unknown', 'unknown', None),
                ('NonQualified', 'unknown', None)]:
            summary = contact_summary([dict(Endpoint='mate40', Status=status, ExpirationTime='200')], 'mate40', now=100)
            self.assertTrue(summary['registered'])
            self.assertEqual(expected, summary['probe_state'])
            self.assertIs(health, endpoint_policy(summary, 'gateway')[0])
        expired = contact_summary([dict(Endpoint='mate40', Status='Reachable', ExpirationTime='99')], 'mate40', now=100)
        self.assertEqual('missing', expired['probe_state'])
        self.assertFalse(expired['reachable'])
        self.assertFalse(expired['registered'])

    def apply_probe(self, store, state, at):
        healthy, delay, recovery, reason = endpoint_policy({'probe_state': state}, 'gateway')
        store.observe('gateway', healthy, at, debounce=delay, recovery=recovery, reason=reason)

    def test_short_probe_failure_sends_no_outage_or_recovery(self):
        with tempfile.TemporaryDirectory() as directory:
            store = Store(str(Path(directory) / 'status.db'))
            self.apply_probe(store, 'reachable', 0)
            for at in range(30, 211, 30):
                self.apply_probe(store, 'unreachable', at)
            for at in range(240, 331, 30):
                self.apply_probe(store, 'reachable', at)
            self.assertEqual(0, store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            store.db.close()

    def test_persistent_probe_failure_and_stable_recovery(self):
        with tempfile.TemporaryDirectory() as directory:
            store = Store(str(Path(directory) / 'status.db'))
            self.apply_probe(store, 'reachable', 0)
            for at in range(30, 331, 30):
                self.apply_probe(store, 'unreachable', at)
            self.assertEqual(1, store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            self.assertIn('注册记录仍在', store.db.execute('SELECT reason FROM events').fetchone()[0])
            self.apply_probe(store, 'reachable', 360)
            self.apply_probe(store, 'unreachable', 390)
            self.assertEqual(1, store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            for at in (420, 450, 480):
                self.apply_probe(store, 'reachable', at)
            self.assertEqual([0, 1], [r[0] for r in store.db.execute('SELECT healthy FROM events ORDER BY id')])
            store.db.close()

    def test_missing_registration_still_alerts_after_ninety_seconds(self):
        with tempfile.TemporaryDirectory() as directory:
            store = Store(str(Path(directory) / 'status.db'))
            self.apply_probe(store, 'reachable', 0)
            for at in (30, 60, 90):
                self.apply_probe(store, 'missing', at)
            self.assertEqual(0, store.db.execute('SELECT count(*) FROM events').fetchone()[0])
            self.apply_probe(store, 'missing', 120)
            self.assertIn('未找到有效 SIP 注册', store.db.execute('SELECT reason FROM events').fetchone()[0])
            store.db.close()

    def test_observation_gap_does_not_count_as_continuous_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            store = Store(str(Path(directory) / 'status.db'))
            self.apply_probe(store, 'reachable', 0)
            self.apply_probe(store, 'missing', 10)
            self.apply_probe(store, 'missing', 500)
            self.assertEqual(0, store.db.execute('SELECT count(*) FROM events').fetchone()[0])
            for at in (530, 560, 590):
                self.apply_probe(store, 'missing', at)
            self.assertEqual(1, store.db.execute('SELECT count(*) FROM events').fetchone()[0])
            store.db.close()

    def test_probe_history_only_records_changes_without_private_fields(self):
        with tempfile.TemporaryDirectory() as directory:
            store = Store(str(Path(directory) / 'status.db'))
            summary = dict(probe_state='unreachable', contacts=1, rtt_ms=None, Uri='private-address')
            store.record_probe('gateway', summary, 0)
            store.record_probe('gateway', summary, 15)
            self.assertEqual(1, store.db.execute('SELECT count(*) FROM observations').fetchone()[0])
            self.assertNotIn('private-address', str(store.get('probe:gateway')))
            self.assertNotIn('Uri', dict(store.db.execute('SELECT * FROM observations').fetchone()))
            store.db.close()

    def test_telemetry_discards_private_fields_and_rejects_bad_types(self):
        data = dict(version=1, takeover=True, sip_ready=True, cellular_ready=True, audio_ready=True,
                    charging=True, sms_enabled=True, battery=80, pending_sms=0, uptime_seconds=60,
                    sim_count=1, shizuku='CONNECTED', password='never forward', body='private message')
        clean = validate_telemetry(data)
        self.assertNotIn('password', clean)
        self.assertNotIn('body', clean)
        data['sip_ready'] = 'false'
        with self.assertRaises(ValueError):
            validate_telemetry(data)

    def test_handset_alert_explains_delay_or_specific_runtime_failure(self):
        report = dict(received_at=100, shizuku='CONNECTED', takeover=True, cellular_ready=True, sip_ready=True)
        self.assertTrue(handset_condition(report, 1000)[0])
        healthy, reason = handset_condition(report, 2800)
        self.assertIsNone(healthy)
        self.assertIn('45 分钟未更新', reason)
        report.update(received_at=2200, shizuku='DISCONNECTED', sip_ready=False)
        healthy, reason = handset_condition(report, 2201)
        self.assertFalse(healthy)
        self.assertIn('Shizuku 未连接', reason)
        self.assertIn('SIP 未就绪', reason)
        self.assertNotIn('未上报', reason)

    def test_sip_failure_is_not_reported_as_a_separate_cellular_fault(self):
        report = dict(received_at=100, shizuku='CONNECTED', takeover=True,
                      cellular_ready=False, sip_ready=False)
        healthy, reason = handset_condition(report, 101)
        self.assertFalse(healthy)
        self.assertIn('SIP 未就绪', reason)
        self.assertNotIn('蜂窝', reason)
        self.assertNotIn('通话网关未就绪', reason)
        report['sip_ready'] = True
        healthy, reason = handset_condition(report, 102)
        self.assertFalse(healthy)
        self.assertIn('通话网关未就绪', reason)

    def test_report_history_is_sanitized_and_expires_after_seven_days(self):
        data = dict(version=1, takeover=True, sip_ready=True, cellular_ready=True, audio_ready=True,
                    charging=True, sms_enabled=True, battery=80, pending_sms=0, uptime_seconds=60,
                    sim_count=1, shizuku='CONNECTED', password='private', body='private')
        with tempfile.TemporaryDirectory() as directory:
            store = Store(str(Path(directory) / 'status.db'))
            store.receive_report(data, 100)
            saved = json.loads(store.db.execute('SELECT report FROM telemetry').fetchone()[0])
            self.assertNotIn('password', saved)
            self.assertNotIn('body', saved)
            self.assertEqual(100, saved['received_at'])
            self.assertEqual(saved, store.get('handset'))
            store.prune(7 * 86400 + 101)
            self.assertEqual(0, store.db.execute('SELECT count(*) FROM telemetry').fetchone()[0])
            store.db.close()

    def test_delayed_reports_do_not_generate_gateway_or_recovery_alerts(self):
        with tempfile.TemporaryDirectory() as directory:
            monitor = Monitor(dict(database=str(Path(directory) / 'status.db')))
            report = dict(received_at=0, shizuku='CONNECTED', takeover=True, cellular_ready=True, sip_ready=True)
            monitor.store.set('handset', report)
            for at in range(0, 37 * 60 + 16, 15):
                monitor.observe_handset(at)
            self.assertTrue(handset_condition(report, 37 * 60)[0])
            # Even a 50-minute gap is unknown detail, not a gateway failure.
            for at in range(37 * 60 + 30, 50 * 60 + 1, 15):
                monitor.observe_handset(at)
            self.assertIsNone(handset_condition(report, 50 * 60)[0])
            report['received_at'] = 50 * 60
            monitor.store.set('handset', report)
            monitor.observe_handset(50 * 60 + 15)
            monitor.observe_handset(50 * 60 + 30)
            self.assertEqual(0, monitor.store.db.execute('SELECT count(*) FROM outbox').fetchone()[0])
            monitor.store.db.close()

    def test_missing_reports_have_a_separate_ninety_minute_alert(self):
        with tempfile.TemporaryDirectory() as directory:
            monitor = Monitor(dict(database=str(Path(directory) / 'status.db')))
            report = dict(received_at=0, shizuku='CONNECTED', takeover=True, cellular_ready=True, sip_ready=True)
            monitor.store.set('handset', report)
            for at in range(0, 90 * 60, 15):
                monitor.observe_handset(at)
            self.assertEqual(0, monitor.store.db.execute('SELECT count(*) FROM events').fetchone()[0])
            monitor.observe_handset(90 * 60)
            self.assertEqual([('telemetry', 0)], [tuple(r) for r in monitor.store.db.execute('SELECT name,healthy FROM events')])
            monitor.observe_handset(90 * 60 + 15)
            report['received_at'] = 90 * 60 + 30
            monitor.store.set('handset', report)
            monitor.observe_handset(90 * 60 + 30)
            monitor.observe_handset(90 * 60 + 45)
            self.assertEqual([('telemetry', 0), ('telemetry', 1)], [tuple(r) for r in monitor.store.db.execute('SELECT name,healthy FROM events')])
            monitor.store.db.close()

    def test_fresh_runtime_failure_still_alerts_and_staleness_is_not_recovery(self):
        with tempfile.TemporaryDirectory() as directory:
            monitor = Monitor(dict(database=str(Path(directory) / 'status.db')))
            report = dict(received_at=0, shizuku='DISCONNECTED', takeover=True, cellular_ready=True, sip_ready=True)
            monitor.store.set('handset', report)
            for at in range(0, 46 * 60, 15):
                monitor.observe_handset(at)
            self.assertEqual([('handset', 0)], [tuple(r) for r in monitor.store.db.execute('SELECT name,healthy FROM events')])
            monitor.store.db.close()


class HttpTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        salt = '01' * 16
        self.monitor = Monitor(dict(database=str(Path(self.directory.name) / 'status.db'),
            public_url='https://status.example.test', agent_token='test-agent-' + 'a' * 32,
            password_salt=salt, password_hash=password_hash('test-passphrase', salt)))
        self.server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        self.server.monitor = self.monitor
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.base = 'http://127.0.0.1:' + str(self.server.server_port)

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()
        self.monitor.store.db.close()
        self.directory.cleanup()

    def request(self, path, data=None, cookie=None, origin=True, token=None):
        headers = {}
        if data is not None:
            headers = {'Content-Type': 'application/json', 'X-SIM-Relay': '1'}
            if origin:
                headers['Origin'] = 'https://status.example.test'
        if cookie:
            headers['Cookie'] = cookie
        if token:
            headers['Authorization'] = 'Bearer ' + token
        request = Request(self.base + path, json.dumps(data).encode() if data is not None else None, headers)
        try:
            response = urlopen(request, timeout=3)
        except HTTPError as error:
            response = error
        return response.status, json.loads(response.read()), response.headers

    def login(self):
        status, _, headers = self.request('/api/login', {'password': 'test-passphrase'})
        self.assertEqual(200, status)
        self.assertIn('HttpOnly', headers['Set-Cookie'])
        self.assertIn('Secure', headers['Set-Cookie'])
        return headers['Set-Cookie'].split(';')[0]

    def test_auth_csrf_and_logout(self):
        self.assertEqual(401, self.request('/api/status')[0])
        self.assertEqual(403, self.request('/api/login', {'password': 'test-passphrase'}, origin=False)[0])
        cookie = self.login()
        self.assertEqual(200, self.request('/api/status', cookie=cookie)[0])
        self.assertEqual(403, self.request('/api/test', {}, cookie=cookie, origin=False)[0])
        self.assertEqual(200, self.request('/api/logout', {}, cookie=cookie)[0])
        self.assertEqual(401, self.request('/api/status', cookie=cookie)[0])

    def test_maintenance_settings_require_auth_and_survive_restart(self):
        data = dict(enabled=True, start='03:00', end='03:15')
        self.assertEqual(401, self.request('/api/maintenance', data)[0])
        cookie = self.login()
        self.assertEqual(403, self.request('/api/maintenance', data, cookie=cookie, origin=False)[0])
        self.assertEqual(400, self.request('/api/maintenance', dict(enabled=True,start='03:00',end='03:00'), cookie=cookie)[0])
        self.assertEqual(200, self.request('/api/maintenance', data, cookie=cookie)[0])
        reopened = Store(self.monitor.config['database'])
        self.assertEqual(data, reopened.get('maintenance'))
        reopened.db.close()
        self.assertEqual('Asia/Shanghai', self.request('/api/status', cookie=cookie)[1]['maintenance']['timezone'])

    def test_confirmation_requires_received_code_and_cannot_replay(self):
        cookie = self.login()
        self.assertEqual(202, self.request('/api/test', {}, cookie=cookie)[0])
        status, data, _ = self.request('/api/status', cookie=cookie)
        self.assertNotIn('challenge', data)
        self.assertIsNone(data['last_confirmed'])
        row = self.monitor.store.db.execute('SELECT body FROM outbox').fetchone()[0]
        code = row.split('确认码：')[1].split('\n')[0]
        self.assertEqual(400, self.request('/api/confirm', {'code': 'invalid'}, cookie=cookie)[0])
        self.assertEqual(200, self.request('/api/confirm', {'code': code}, cookie=cookie)[0])
        self.assertEqual(400, self.request('/api/confirm', {'code': code}, cookie=cookie)[0])

    def test_stale_handset_report_never_shows_fresh(self):
        self.monitor.store.set('handset', dict(received_at=time.time() - 30 * 60))
        self.assertTrue(self.monitor.snapshot()['handset_fresh'])
        self.monitor.store.set('handset', dict(received_at=time.time() - 45 * 60 - 1))
        self.assertFalse(self.monitor.snapshot()['handset_fresh'])
        self.assertEqual(401, self.request('/api/telemetry', {}, token='wrong')[0])


if __name__ == '__main__':
    unittest.main()
