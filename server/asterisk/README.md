# Direct number dialing through the SIM gateway

`mobile-outbound.conf` lets an authenticated SIP client dial a mainland China
mobile number directly instead of using a fixed test extension. It accepts an
11-digit `1[3-9]` mobile number, optionally prefixed with `+86`, `0086`, or `86`.
Country prefixes are removed before sending the call to the cellular gateway.
Pure numeric 3-8 digit carrier service numbers and corporate short numbers are
passed through unchanged. Corporate short dialing must be available on the
gateway SIM's carrier plan; this does not provide access to a private company PBX.
The carrier call originates from the SIM selected by the gateway, preserving its
carrier-assigned caller number. No call forwarding is involved.

Copy the file into the Asterisk configuration directory and add this top-level
directive to `extensions.conf`:

```ini
#include "mobile-outbound.conf"
```

In the context assigned to the authenticated softphone endpoint, add:

```ini
[from-iphone]
include => sim-relay-mobile
exten => *600,1,Answer()
 same => n,Echo()
 same => n,Hangup()
```

The example targets the `mate40` PJSIP endpoint and sets `X-VSA-SIMSLOT=0` on the
outgoing channel. Adjust these two values for another gateway or SIM slot.
Include this context only where outbound cellular dialing is authorized. The
patterns cover mobile numbers and 3-8 digit numbers; they do not add international,
area-code landline, USSD/star/hash service-code, or arbitrary SIP URI dialing.
The Android gateway continues to refuse numbers recognized as emergency numbers.

Remove fixed numeric test aliases such as `602` from the softphone context and
move its echo test from `600` to `*600`: exact extensions take precedence over
the included number patterns. Leave gateway inbound routing in its own context
unchanged (for example, `601` in `from-mate40` can still ring the softphone).

Reload using `dialplan reload`; no Asterisk restart is required. Check routing
without placing a call using `dialplan show 13900000000@from-iphone`, and repeat
with `+8613900000000`, `008613900000000`, and `8613900000000`. Confirm a malformed
number does not match. Also inspect `10000`, `10086`, `10010`, `95588`, and a
corporate short number; `600` and `602` must now use the numeric route, while
`*600` must run Echo. These are routing inspections, not actual calls.
Then make a user-assisted call to a known test phone and
verify the displayed SIM number, two-way audio, and hangup.

The SIP app must be used to place the call. Selecting a contact's normal iOS
cellular-call action instead uses the iPhone's own carrier line. No per-contact
server mapping or client number-rewriting rule is needed for the formats above.

## Log retention

The included logrotate configuration targets the dedicated SIM Relay installation
under `/etc/sim-relay` and `/var/log/sim-relay`, running as `simrelay`.
Install `logrotate.conf` as `/etc/sim-relay/logrotate.conf` (root-owned, mode 0644),
and install `sim-relay-logrotate.service` and `sim-relay-logrotate.timer` under
`/etc/systemd/system`. Ensure logrotate is installed and `/var/lib/logrotate` exists.
Run `systemctl daemon-reload` and `systemctl enable --now sim-relay-logrotate.timer`.

The timer checks hourly. Nonempty logs rotate daily, or when over 10 MiB at a
check; this is not a hard size cap between checks. Each file keeps at most 14
archives, with compression starting on the following rotation. Files remain mode
0600 and owned by `simrelay`. The postrotate command reopens the logger without
restarting Asterisk or interrupting calls. This does not change system journal
retention or unrelated services' logs.

Use `logrotate --debug --state /var/lib/logrotate/sim-relay.status
/etc/sim-relay/logrotate.conf` to inspect the policy without changing files.
Do not also install this configuration in `/etc/logrotate.d`: the dedicated timer
owns its state and avoids overlapping schedules with the global logrotate job.

## Acrobits foreground and push registrations

On the dedicated iPhone AOR only, set `max_contacts=2`, `remove_existing=yes`,
`remove_unavailable=yes` and `qualify_frequency=30`. Keep contact rewriting
enabled on the endpoint. These are two shared slots, not a reservation per device.
Replace the gateway's existing 601 entry with [iphone-inbound.conf](iphone-inbound.conf)
inside the authenticated gateway context. Adapt the endpoint name and paths together.

Install [relay_route.py](../monitor/relay_route.py) as an executable next to
`monitor.py`. The AGI reads `/etc/sim-relay/monitor.json` for local AMI access.
Allow the service user to read that private file only in a trusted shared deployment.
For SMS, link the same module next to `relay.py` and set `route_config` in the SMS
JSON to the monitor JSON path. The separate SMS account still submits messages.

The selector takes a snapshot of qualified, unexpired SIP contacts, preferring
a direct registration to SIPIS. It sends to one URI only. Without a matching
contact the call ends and messages remain queued. A stale probe or a registration
change during dispatch may still prevent delivery. Verify foreground, lock screen,
incoming calls and messages separately after deployment.
