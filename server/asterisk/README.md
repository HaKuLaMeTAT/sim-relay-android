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
