# Direct mobile dialing through the SIM gateway

`mobile-outbound.conf` lets an authenticated SIP client dial a mainland China
mobile number directly instead of using a fixed test extension. It accepts an
11-digit `1[3-9]` mobile number, optionally prefixed with `+86`, `0086`, or `86`.
Country prefixes are removed before sending the call to the cellular gateway.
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
; Keep existing echo tests and other routes here.
```

The example targets the `mate40` PJSIP endpoint and sets `X-VSA-SIMSLOT=0` on the
outgoing channel. Adjust these two values for another gateway or SIM slot.
Include this context only where outbound cellular dialing is authorized. The
patterns deliberately cover mobile numbers only; they do not add international,
landline, service-code, or arbitrary SIP URI dialing.

Reload using `dialplan reload`; no Asterisk restart is required. Check routing
without placing a call using `dialplan show 13900000000@from-iphone`, and repeat
with `+8613900000000`, `008613900000000`, and `8613900000000`. Confirm a malformed
number does not match. Then make a user-assisted call to a known test phone and
verify the displayed SIM number, two-way audio, and hangup.

The SIP app must be used to place the call. Selecting a contact's normal iOS
cellular-call action instead uses the iPhone's own carrier line. No per-contact
server mapping or client number-rewriting rule is needed for the formats above.
