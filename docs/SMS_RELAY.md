# Receive-only SMS relay

The Mate 40 fork integrates carrier SMS reception into the existing SIM relay APK.
No SEND_SMS or READ_SMS permission, default-SMS role, root, or separate SMS app is required.
Reception uses Android SMS_RECEIVED; device permission restrictions still need validation.

## Phone setup

In Device / SMS relay, grant RECEIVE_SMS, enable forwarding, and save the server
message destination (default: `sms`). Only new SMS received after enabling are captured.
The normal Huawei SMS app remains in place. Multipart PDUs are joined before enqueueing.
The existing PJSIP account, transport and credentials are reused. Built-in Kotlin SIP
is not supported. SIP registration still follows the existing takeover/readiness gates:
when takeover is off or registration is held, SMS is stored but not forwarded. After a
reboot, unlock the phone and restore Shizuku as required for the existing gateway.

## Wire contract for the PBX

A page-mode SIP MESSAGE is sent to `sip:<destination>@<configured-domain>` through the
existing account/proxy. From remains the authenticated gateway account, not the SMS sender.
Body is UTF-8 text/plain;charset=UTF-8, with these custom headers:

- X-VSA-SMS-ID: stable lowercase SHA-256 of subscription and length-delimited raw PDUs.
- X-VSA-SMS-From-B64: standard Base64 of the UTF-8 original sender (not encryption).
- X-VSA-SMS-Subscription: Android subscription ID, or -1 if absent; NOT a SIM slot index.

The authenticated gateway endpoint must have an Asterisk `message_context` routing the
destination. In an out-of-call message context use MESSAGE(body) and MESSAGE_DATA(header),
not PJSIP_HEADER (there is no call channel). A server adapter must decode the sender,
preserve service/short/alphanumeric sender identities, and forward to the selected iPhone
extension. The server must durably queue and deduplicate by gateway identity + X-VSA-SMS-ID
before returning acceptance. Asterisk's receipt/MessageSend success alone does not prove
that the downstream iPhone has received the message. No PBX configuration is installed
by this APK; an unconfigured server will leave messages pending or may accept without routing.

The same ID is retained across retries. Delivery is at-least-once, not exactly-once:
a lost acknowledgement or crash after server acceptance can cause a replay. Server-side
deduplication is required. Do not enable forwarding to an unconfigured production endpoint.

## Persistence and lifecycle

SQLite stores messages atomically in the app sandbox, excluded from Android backup.
Identical incoming PDU broadcasts are ignored while their ID remains in the database.
One message is submitted at a time, oldest eligible first. Attempts are persisted before
network submission, with a 120-second lease to recover an interrupted process. Native
requests time out after 60 seconds. Failed submissions back off from 30 seconds to 15
minutes; the existing 60-second health timer and successful registration trigger retries.
An explicit Retry action resets pending deadlines. All queue operations run on the
existing runtime executor; SIP/JNI operations run on the PJSIP owner thread.

A SIP 2xx marks `server accepted`, not delivered/read. Pending messages remain until
accepted; accepted history is pruned after seven days when the queue is refreshed.
Uninstalling or clearing app data removes the queue. Turning forwarding off stops capture
of new SMS and future submissions, but cannot retract an in-flight MESSAGE.
The UI displays the most recent 20 entries and the total pending count.
SMS bodies are not written to application logs. Native verbose SIP diagnostics may expose
message content: leave verbose logging off when handling personal SMS. TLS should be used
for public SIP transport. App storage itself is not additionally encrypted by this feature.

## Validation

Automated checks: app compilation, existing app lifecycle and gateway/PJSIP tests;
new tests cover replay identity, subscription separation, PDU boundary ambiguity and
bounded retry delays. Native bindings must be regenerated with the updated Buddy profile.

Required device/server acceptance tests (not implied by a successful build):
1. Receive a real Chinese multipart SMS; confirm local sender/body and one queue row.
2. Disconnect SIP, receive another SMS, restore SIP; confirm eventual forwarding.
3. Have the server reject MESSAGE; confirm pending status and bounded retries.
4. Lose a server acknowledgement; verify server-side ID deduplication.
5. Restart the app/process with queued data and confirm recovery without loss.
6. Confirm iPhone foreground and background receipt separately, including offline recovery.
7. Recheck inbound/outbound voice, caller ID, two-way audio and hangup after the JNI update.

Reference design: yyano/voice-sip-agent-selfhost SmsReceiver.kt / GatewayRuntime.forwardSms.
This implementation retains this fork's PJSIP/PBX architecture and adds its own SQLite outbox.


## Local Asterisk adapter

The reference lab adapter and its delivery limits are documented in
[server/sms-relay/README.md](../server/sms-relay/README.md). Asterisk 20 accepts
inbound messages before AGI persistence, and AMI submission is not client delivery.
The current local adapter does not yet meet the durable-before-acceptance target
above; do not infer production-grade offline reliability from foreground tests.
