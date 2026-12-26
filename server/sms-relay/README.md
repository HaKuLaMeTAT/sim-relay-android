# Asterisk SMS relay (receive only)

This adapter connects the Android gateway's SIP MESSAGE output to an Acrobits
SIMPLE account using the existing Asterisk server. It does not send carrier SMS.
The Android side must use the PJSIP stack and target the `sms` extension.

## Configuration

Copy relay.py to a private executable directory on the Asterisk host. Both the
Asterisk process and the dispatcher must run as the same unprivileged OS user.
Install Python 3; the relay has no third-party Python dependencies.
Create ~/.config/sim-relay-sms/config.json (permissions 0600):

```json
{
  "database": "/absolute/private/path/sms.db",
  "asterisk_config": "/absolute/path/asterisk.conf",
  "destination": "iphone",
  "domain": "pbx.example.test",
  "ami_port": 5039,
  "ami_user": "sms-relay",
  "ami_secret": "REPLACE_WITH_RANDOM_SECRET"
}
```

Enable AMI bound ONLY to 127.0.0.1, with a dedicated account restricted to
`write=message`, no event access, and a loopback-only permit ACL. Do not expose
this management port publicly. SIM_SMS_CONFIG can override the configuration
path (set it for both the AGI and dispatcher).

Add `message_context=sms-from-mate40` only to the authenticated gateway endpoint.
Do not set it on the public/default/anonymous or iPhone endpoint. Add a dialplan:

```ini
[sms-from-mate40]
exten => sms,1,AGI(/absolute/private/path/relay.py,ingest)
 same => n,Hangup()
```

Run `python3 relay.py` as a supervised user service. The worker checks every
10 seconds, queues while the destination has no registered Contact, and retries
failed AMI submissions. Keep exactly one dispatcher process for this database.
Numbers, short codes and alphanumeric senders are encoded into the SIP From URI;
the full UTF-8 body (including newlines) goes through AMI Base64Body. Incoming
IDs are deduplicated in SQLite. No bodies are logged. The database contains
private SMS text: restrict directory access and include it in your retention policy.

## Important delivery limits

Asterisk 20 sends the upstream SIP acceptance BEFORE the AGI database insert.
Therefore a crash/disk failure in that interval can leave the phone marked as
accepted without durable server storage. The phone retains its local history,
but this adapter does not yet implement an application-level durable receipt.

AMI MessageSend Success means Asterisk accepted the outbound request, not that
the client acknowledged it. The database state is intentionally `submitted`,
not `delivered`. A stale client Contact can therefore cause a handoff without
actual client receipt. Real carrier messages and locked-screen Acrobits notifications
have passed manual tests, but this does not guarantee loss-free offline delivery
or long-term push reliability. Stronger delivery guarantees need end-to-end
receipts or a messaging backend that reports delivery; application receipts
must also close the upstream acceptance/storage gap.

The Android and server databases deduplicate replays, but a crash after outbound
handoff and before state commit can still cause duplicate display on the client.
Use a server/database per gateway with this single-line configuration.

## Checks

Run `python3 -m unittest -v` in this directory. Test the real client while in the
foreground first, then real SIM SMS, then network interruption/background push
separately. The Android adb control receiver accepts `sms-config --ez on true
--es target sms` and `sms-test` (synthetic Chinese/newline message; never sends a
carrier SMS). On Huawei supply `-a io.github.sparkcyf.voicesipagent.CONTROL` as
well as the full receiver component. Existing voice routes remain unchanged.

For concurrent phone and push registrations, follow the
[shared routing setup](../asterisk/README.md#acrobits-foreground-and-push-registrations).
Without `route_config` the worker keeps its standalone single-contact behavior.
