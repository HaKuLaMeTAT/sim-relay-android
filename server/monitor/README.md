# Private status dashboard / 私有状态页

A small Python 3 standard-library service and static Chinese dashboard. It monitors
both the Android gateway and the iPhone SIP account. Acrobits notifications remain
SIP MESSAGE messages; the browser does not use Web Push or background polling.

本组件提供网页主动查询，以及通过 Acrobits 发送的异常／恢复消息。Android 使用独立
HTTPS 上报，不依赖 SIP 注册或 Shizuku 正常运行。网页不包含短信正文、号码或 SIP 凭据。

The dashboard has a system overview and separate Huawei/iPhone detail pages.
Hash navigation preserves browser back/forward and direct links, with grouped
lists, system typography, safe-area spacing and light/dark appearance. The iPhone
page contains the existing receipt test. Only the visible page is shown; browsing
between pages does not start additional polling.

首页展示整体运行状态和设备入口，华为与 iPhone 详情分别放在独立子页面。
支持返回、深色模式；短信待提交或提醒积压会让首页显示待处理状态。

## What the status means

- **Gateway SIP:** Asterisk's qualified Contact must be `Reachable`. An existing
  registration alone, `Unknown`, or `NonQualified` does not count as ready.
- **Handset health:** a report younger than 45 minutes includes Shizuku, takeover,
  SIM count, readiness, battery, uptime and pending SMS count. A stale/missing
  report is unknown, never a cached green health result.
- **iPhone direct registration:** a reachable non-SIPIS Contact on the dedicated
  iPhone account. This is not proof that calls or notifications reach the device.
- **iPhone push registration:** a reachable Contact whose User-Agent contains
  `SIPIS`. This proves the proxy registration is reachable, **not** the iPhone's
  current connectivity or notification permission. Do not hardcode vendor IPs.
- **Actual receipt:** the user requests a test notification and enters its
  six-digit code on the page. Only this explicit confirmation updates the last
  confirmed receipt time. The code is never returned by the status API.

iPhone 休眠时只有推送代注册在线属于正常情况。iPhone 断网、关机或禁用通知时，
代注册仍可能在线，所以不能把该状态显示成“手机一定在线”。收件确认只证明当次送达。

## Server setup

Install Python 3 and an HTTPS reverse proxy such as nginx. Run the service as the
same unprivileged user that owns the private state directory. No pip dependencies
or Node runtime are needed on the server. `monitor.py`, `relay_route.py` and `static/` must be adjacent.

Create a mode-0640 configuration readable by the service user. Use a dedicated
web passphrase and a separate random agent token, never the SIP account password:

```json
{
  "database": "/var/lib/simrelay/monitor.db",
  "ami_port": 5039,
  "ami_user": "sim-monitor",
  "ami_secret": "REPLACE_WITH_RANDOM_AMI_SECRET",
  "gateway": "mate40",
  "destination": "iphone",
  "sip_domain": "sip.example.com",
  "public_url": "https://sip.example.com",
  "agent_token": "REPLACE_WITH_32_OR_MORE_URL_SAFE_RANDOM_CHARACTERS",
  "password_salt": "REPLACE_WITH_RANDOM_HEX_SALT",
  "password_hash": "REPLACE_WITH_SCRYPT_HASH",
  "http_port": 8766
}
```

Generate a salt with `secrets.token_hex(16)` and derive the password hash with
`monitor.password_hash(password, salt)` (scrypt N=16384, r=8, p=1). Do not put
live configuration, browser passphrases, tokens, databases or screenshots with
private data in this repository. `SIM_MONITOR_CONFIG` selects the config path.

Add a dedicated loopback-only AMI account with `read=system`,
`write=system,message`, and a 127.0.0.1 permit ACL. `PJSIPShowContacts` needs system
privilege. Do not broaden the existing receive-only SMS adapter's account.
Reload the Asterisk manager configuration; no media or dialplan restart is needed.

Run `python3 /opt/sim-relay/monitor/monitor.py` under a supervised service.
It binds **only to 127.0.0.1**. The reverse proxy must terminate valid HTTPS,
overwrite `X-Real-IP` with the actual client address, cap request bodies at 8 KiB
and set timeouts. Do not expose the backend port or AMI to the public network.
Set `public_url` to the exact HTTPS origin, without a trailing slash. Configure
certificate renewal and proxy reload; preserve existing ACME challenge ports.

The dashboard uses a password login with rate limiting, expiring HttpOnly/Secure/
SameSite cookies, same-origin JSON requests, no-store responses and a restrictive
Content Security Policy. Telemetry uses a separate bearer token. No remote dial,
SMS-send, restart or system-management API is exposed.

## Android setup

Build/install this fork with `MonitorReporter`. Provision through the DUMP-guarded
adb receiver (read the token from a private file rather than shell history):

```sh
adb shell am broadcast -a io.github.sparkcyf.voicesipagent.CONTROL \
  -n io.github.sparkcyf.voicesipagent.fork/io.github.sparkcyf.voicesipagent.app.AdbControlReceiver \
  --es op monitor-config --ez on true \
  --es url https://sip.example.com/api/telemetry --es token "$MONITOR_TOKEN"
```

Disable with `--es op monitor-config --ez on false`. The monitoring credentials
are stored separately in app-private preferences and are not included in SIP
configuration exports. HTTPS certificate/hostname verification stays enabled and
redirects are refused. Network work uses a separate thread, never the call/audio worker.

Every 30 seconds, the app checks whether relevant state changed; if unchanged it
sends at most once every 30 minutes. There are no new wake locks or exact alarms.
Battery optimization, a stopped app, pre-unlock boot or lost network can delay
reports; the server marks these as stale. This feature does not start non-root
Shizuku after a reboot and does not guarantee pre-unlock operation.

## Alerts and delivery limits

The server polls every 15 seconds. Qualification and registration are evaluated
separately; a registration record is never treated as proof of reachability.

- Huawei with a valid registration but failed OPTIONS qualification: alert only
  after 5 continuous minutes. The page shows a pending warning before confirmation.
- Missing/expired Huawei registration: alert after 90 continuous seconds.
- Huawei recovery: require 60 continuous seconds of reachability. A transient
  failure that never generated an alert does not generate a recovery notification.
- Unknown/NonQualified contacts or unavailable PBX observations: mark unknown and
  interrupt the endpoint confirmation window; do not fabricate a disconnect.
- Other confirmed failures keep the 90-second window; iPhone/PBX/handset recovery
  keeps the 15-second window. A poll gap over 60 seconds resets confirmation.

An old healthy handset report cannot override failed server-side qualification.
The phone report interval remains 30 minutes with a 45-minute stale threshold.
Alert messages and web history include the detected failure reason. Sanitized
probe transitions (state, contact count, RTT) are retained for 7 days without
addresses or credentials. Queued alerts are kept for up to 24 hours. Restarting
the monitor preserves alert state and its outbox, but unobserved time is not
counted as continuous failure.

Stale handset reports are unknown, not gateway failures. Only a gap of 90 minutes
generates a separate telemetry alert, without an additional debounce. A delayed
report below that threshold does not generate an outage/recovery pair. Fresh
reports of Shizuku, cellular readiness, takeover or SIP readiness failures still
use the 90-second handset-health confirmation window. Staleness cannot clear an
existing runtime failure; recovery requires a fresh healthy report.
The legacy `cellular_ready` report field is composite gateway readiness and includes
SIP readiness. A false value together with `sip_ready=false` must not be described
as a separate SIM/carrier failure. Planned router restarts can legitimately remove
SIP registrations; these outages are suppressed only when an explicit maintenance window is enabled.
Sanitized handset reports are retained for
7 days to correlate future incidents; no SMS content, numbers, tokens or contact
addresses are stored in this history. This history starts when the feature is
deployed and cannot explain older alerts retrospectively.

AMI acceptance marks a notification as submitted, not delivered. There is no
automatic device delivery receipt. A crash after handoff can cause a duplicate,
and a stale SIPIS/client Contact can accept a submission that never reaches the
iPhone. An iPhone registration outage can prevent its own alert from arriving;
queued alerts may arrive after recovery, with their original event time. If the
whole VPS is down, this same-VPS monitor cannot notify you. Use an independent
monitor if that failure needs coverage.

告警与真实短信使用不同的 SIP 发件人 `SIM-Relay-Status`，不发送运营商短信。
手机上报超过 45 分钟后仅显示详细状态待确认，不判断网关故障；持续 90 分钟未上报，
才单独发送状态上报中断提醒。真实 SIP 故障和新鲜上报中的运行故障仍独立判断。网页打开时每 30 秒刷新，隐藏后暂停刷新。

## Checks

```sh
cd server/monitor
python3 -m unittest -v
```

Tests cover registration versus qualification, short/long probe failures, stable
recovery, missing registration, observation gaps, privacy of transition history,
telemetry filtering, staleness, persistent
debounce/recovery, login/CSRF/logout, and receipt confirmation/replay rejection.
Also verify real TLS, the phone's independent telemetry, mobile layout, and a real
Acrobits notification. An account registration test is not an audio call test.


## Planned router maintenance

The private web settings page can enable daily windows, using `Asia/Shanghai`
(UTC+8) regardless of the browser/server timezone. The initial suggested times
are 03:00–03:15, but new installations default to disabled. A window can cross
midnight and must last 1–120 minutes. Settings persist in SQLite and the write API
requires the existing login session and same-origin protection.

Only confirmed Huawei SIP outages and handset reports of SIP-related readiness
loss are silenced. Actual state transitions remain recorded and visible. Unknown
states remain unknown. Shizuku, audio/takeover faults, PBX, iPhone and long telemetry
gaps are not silenced. A reported outage from before maintenance can still send
its recovery; an outage first suppressed during maintenance does not send an
orphan recovery. If a confirmed outage persists beyond the window (or the rule is
disabled), the next confirmed observation enqueues one alert. A monitor restart
preserves this distinction. Normal confirmation delays still apply to a failure
that begins just before the window ends. Maintenance does not reboot any device.

Planned maintenance supports up to 8 daily windows, each 1–120 minutes in Asia/Shanghai. Add/remove windows in settings; overlapping windows form a union. Existing single-window settings remain valid.
