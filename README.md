# SIM Relay

**English** · [简体中文](README.zh.md)

Turn a spare Android phone into a **cellular call and receive-only SMS gateway**.
Leave the SIM at home, then make and receive its calls and receive its messages
from a SIP client. Outgoing calls use the gateway SIM's carrier-assigned number;
carrier call forwarding is not required.

SIM Relay / **SIM 中继** is a fork of
[Voice SIP Agent](https://github.com/sparkcyf/android-voice-sip-agent), adding
Huawei Mate 40 Pro audio compatibility, integrated SMS forwarding, a Chinese
interface and Asterisk integration examples. It uses **Shizuku without root**.
Call-audio access depends on firmware: installing successfully does not establish compatibility.

## Screenshots

<table>
  <tr><th>Overview</th><th>Received messages</th><th>Device and audio</th></tr>
  <tr>
    <td><img src="docs/images/overview.png" width="240" alt="Gateway and SMS status"></td>
    <td><img src="docs/images/messages.png" width="240" alt="Receive-only SMS queue and submission status"></td>
    <td><img src="docs/images/device.png" width="240" alt="Mate 40 audio settings and SIM selection"></td>
  </tr>
</table>

Actual screenshots selected without personal phone numbers, message bodies,
credentials or server addresses. The app UI is currently Chinese; documentation is bilingual.

## Features and scope

| Capability | Current scope |
|---|---|
| Incoming calls | Ring a SIP client; bridge the carrier call when the client answers. |
| Outgoing calls | Dial through the physical SIM, with two-way audio and the SIM's actual caller ID. |
| Direct dialing | Included Asterisk routes accept mainland China mobile numbers and numeric 3–8 digit carrier/company short codes. |
| Received SMS | Forward newly received carrier SMS as SIP MESSAGE, including Chinese text and newlines. **No remote SMS sending.** |
| SMS history | Persistent phone queue; accepted records retained for 7 days, pending records until success. No import of old system SMS. |
| iPhone background use | Acrobits Softphone locked-screen calls and SMS notifications tested; requires its SIPIS service and Apple APNs. |
| Management | Overview, SMS, connection, device and logs tabs; SIM selection and expandable audio controls. |
| Remote status | Private web dashboard for gateway health and iPhone direct/push registrations, with Acrobits outage/recovery alerts and manual notification receipt verification. |

Only **one cellular call at a time** is supported. A corporate short code must
be available on the gateway SIM's carrier plan. The supplied routes do not add
arbitrary international, area-code landline, USSD or SIP URI dialing. Emergency
numbers recognized by Android are refused; use a normal phone for emergency calls.

## Architecture

```mermaid
flowchart LR
    Carrier[Carrier network] <-->|Calls| Phone[Android SIM Relay + Shizuku]
    Phone <-->|SIP / audio| PBX[Self-hosted Asterisk]
    PBX <-->|SIP / audio| Client[SIP client]
    Carrier -->|Received SMS| Phone
    Phone -->|SIP MESSAGE| Relay[Asterisk + Python SMS relay]
    Relay -->|SIP MESSAGE / SIMPLE| Client
    SIPIS[Acrobits SIPIS] -.->|Registers for sleeping client| PBX
    SIPIS -.-> APNs[Apple APNs]
    APNs -.->|Wake-up / notification| Client
```

The Android app, PBX and SMS adapter are separate components. This repository
contains source and integration snippets, **not a turnkey PBX installer**.
The tested public connection uses TLS for SIP and SDES-SRTP for audio.
TLS signaling does not turn the audio stream into TCP.

A self-hosted PBX does not eliminate the push provider: Acrobits SIPIS registers
the account on the iPhone's behalf while it sleeps, and APNs delivers notifications.
This shares that SIP account's credentials with Acrobits. Its client is a separate
product, not bundled here. Other SIP clients need their own background-use testing.

## Verified configuration

These are this fork's device-test observations, not a universal support list.

| Item | Tested configuration / result |
|---|---|
| Gateway | Huawei Mate 40 Pro, Kirin 9000, NOH-AN00; HarmonyOS 4.2 / Android API 31 |
| Privileges | Non-root Shizuku 13.6.0 |
| Audio | Direct audio method 2; global microphone mute off; earpiece mute off |
| Isolation | Fixed-tone and echo tests, then clear two-way calls; speech beside the Huawei was not audible remotely in the tested setup |
| Server / client | Asterisk 20; Acrobits Softphone on iPhone |
| Calls | Incoming/outgoing, correct SIM caller ID, normal hangup; iPhone cellular data and locked-screen incoming calls |
| Messages | Real carrier SMS, Chinese/newlines and locked-screen notifications |
| Dialing | Direct mobile numbers and carrier/company short codes |

An early diagnostic call had silent downlink audio; later tests passed. Those
successful tests do not establish long-term availability or explain every earlier
failure. Other devices, firmware updates, Bluetooth/headsets, speakerphone changes,
multi-call behavior and network handovers need independent validation. Upstream
device reports are not presented here as tests of this fork.

## Setup

### Android gateway

1. Use a compatible Android phone with an active voice/SMS SIM and stable network.
   The build minimum is Android 11 / API 30; actual audio support is device-specific.
2. Install and start [Shizuku](https://github.com/RikkaApps/Shizuku), install this
   fork, open **SIM 中继**, and grant its Shizuku and requested phone/SMS/notification
   permissions. Run only one gateway app's takeover at a time.
3. Allow the gateway and Shizuku under the phone's background/power settings.
   On HarmonyOS 4.3 and earlier, enable **Stay connected while asleep** under
   **Settings > Battery > More battery settings**, and keep power saving off.
   A foreground service and Doze exemption alone do not guarantee Wi-Fi stays
   connected. See [Huawei's standby-network guidance](https://consumer.huawei.com/cn/support/content/zh-cn00413178/).
   After reboot, restart non-root Shizuku, open SIM Relay and check readiness.
   This is not an unattended boot solution.
4. For the tested Mate 40 Pro, use direct audio method 2 and disable global
   microphone mute and earpiece mute. Read the [compatibility notes](docs/MATE40_AUDIO_COMPAT.md).
   Microphone mute defaults to **on**; bypassing it is opt-in and requires a physical isolation test.

### PBX and dialing

Create separate authenticated SIP endpoints for the gateway and remote client.
Choose the **PJSIP** stack in SIM Relay; the built-in UDP stack is not the tested
SMS/TLS path. Use your own domain, certificate and credentials.

| Example | Purpose |
|---|---|
| `sip.example.com:5061`, TLS | Placeholder PBX address; replace with your own |
| `mate40` | Gateway endpoint used by the supplied dialplan |
| `iphone` | Client endpoint used by the SMS adapter |
| `601` in `from-mate40` | Example gateway incoming destination; configure the PBX to ring the client |
| `sms` | SMS target in the authenticated gateway's message context |
| `X-VSA-SIMSLOT=0` | First SIM slot; displayed as card 1 in the app |

These are example names, not automatically provisioned accounts. Keep gateway
incoming and client outgoing routes in separate contexts. Use valid TLS
certificates and matching SRTP settings; do not disable certificate verification
to bypass a hostname mismatch. Open only required SIP/configured media ports,
and allow outbound routes only for authenticated, authorized users.

Follow the [Asterisk dialing and log-retention guide](server/asterisk/README.md).
Normal numbers go directly to the SIM. `*600` is the optional PBX echo test;
numeric `600` and `602` are **not** fixed test aliases. Initiate calls inside the
SIP app, including calls from contacts; the ordinary iOS cellular-call action
uses the iPhone's own SIM.

### Received SMS and iPhone push

Follow the [SMS adapter guide](server/sms-relay/README.md): Python 3, SQLite and
a loopback-only Asterisk Manager Interface (AMI) account are required. Enable
SMS reception in SIM Relay, target `sms`, and SIP MESSAGE / SIMPLE in the client.

On Acrobits, select **Push Notifications** for incoming calls, match TLS and
SDES-SRTP settings, and allow iOS notifications. Push lets the iPhone sleep instead
of continuously maintaining the app's SIP connection. Battery usage still depends
on the network and any VPN/proxy; no battery benchmark is claimed here.

Pausing the gateway pauses call and SMS forwarding. With SMS reception still
enabled, new messages queue locally and forwarding resumes with the gateway.
**“Server accepted” is not a delivery or read receipt.** The server adapter has an
acceptance/storage gap and possible duplicate delivery after a crash; read its
[delivery limits](server/sms-relay/README.md#important-delivery-limits).

### Validation

Test PBX echo, then a call to a known test phone. Confirm SIM caller ID, both audio
directions, local microphone isolation and hangup. Then test a real incoming call
and SMS with the remote client locked and on mobile data. Recheck after firmware,
routing, audio or push changes. The UI compatibility hint compares settings;
it does not measure isolation.

## Build from source

Use the maintained `mate40-audio-compat` branch. The tested fork build is
`0.4.5-mate40-dev-reconnect`, package `io.github.sparkcyf.voicesipagent.fork`.
The repository rename does not change the Android application ID.

Requirements: JDK 21, Android SDK platform 37, NDK r28c (`28.2.13676358`), and
Linux/macOS/WSL with Bash, a C/C++ toolchain, SWIG, Make, Perl, curl and archive/patch
utilities for native builds. The wrapper pins Gradle 9.6.0; AGP is 9.4.1.
Java bytecode targets 17.

```sh
git clone --branch mate40-audio-compat https://github.com/HaKuLaMeTAT/sim-relay-android.git
cd sim-relay-android
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_ROOT="$ANDROID_HOME/ndk/28.2.13676358"

# Required on a clean checkout: downloads and verifies pinned native sources.
ABIS=arm64-v8a APP_PLATFORM=android-30 bash sip-pjsua2/native/build-pjsua2.sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The native script builds PJSIP 2.17, OpenSSL 3.5.9 and Opus 1.6.1. Generated JNI
libraries and Java bindings are intentionally Git-ignored. The current app packages
only `arm64-v8a`. On Windows, build native dependencies in WSL with the Linux NDK;
if using a separate checkout, copy `sip-pjsua2/src/generated` back before running
`gradlew.bat` on Windows.

Updates need the installed package ID **and signing key** to retain app data.
A locally generated debug key may not match another builder's APK. Release signing
uses `vsa.signing.*` in private Gradle properties; without them, release APKs are unsigned.

```sh
./gradlew :sip:test :gateway:test
./gradlew :telephony:testDebugUnitTest :app:testDebugUnitTest
(cd server/sms-relay && python3 -m unittest -v)
(cd server/monitor && python3 -m unittest -v)
```

The first command needs no native build. Android/app tests need the SDK and, for
the app, generated PJSIP bindings. Unit tests cannot verify carrier audio.

## Remote status and notifications

The private dashboard uses an iOS-style layout with grouped lists, back navigation,
light/dark appearance and separate pages:

- **Overview:** overall monitored system health, device links, server status and recent events.
- **Huawei gateway:** SIP, Shizuku, SIM readiness, SMS queue, battery and last report.
- **iPhone:** direct/push registration and the notification receipt test.
- **Planned maintenance:** configure a daily router-restart window in Beijing time.
  SIP-related Huawei alerts pause during the window; live status/history remain
  visible, and confirmed outages that persist after it ends are reported.
  Shizuku and other independent faults remain monitored. Disabled by default.

Android reports every **30 minutes** when unchanged. SIP readiness transitions
queue an immediate HTTPS attempt. Other changes and retries use the existing
periodic check. Sleep or network failures can delay delivery. The server SIP
probe owns notifications for SIP-only outages. The dashboard retains both
observations. Independent phone faults still alert separately.

For transient PJSIP registration failures, the gateway attempts a fresh
registration and can rebuild a stalled TLS connection when idle. The first
CPU wake window is capped at 48 seconds and rate-limited to once per two
minutes. A single inexact wake alarm backs off from 2 to 5, 10 and 15 minutes
with up to 15 seconds of CPU time per attempt. Android can defer these alarms.
Recovery or shutdown cancels the alarm and releases the lock. This works only
while the gateway is running. No periodic wake alarm is added during normal use.

With monitoring enabled, a private local SQLite journal in
`no_backup/relay-events.db` keeps about seven days of SIP codes, failure
categories, reconnect times, network changes, screen/idle state, cumulative
suspend time between events and report outcomes. Pruning runs hourly while
active and at startup. The journal is never uploaded and excludes raw errors,
addresses, numbers, message bodies and credentials. Reports become stale after
**45 minutes**. Server-side SIP checks remain independent, so a longer handset
report interval does not slow SIP monitoring. Stale detail is unknown, not a gateway failure. Only a report gap of **90 minutes**
triggers a separate telemetry alert; fresh reports of runtime failures still use
the existing gateway-health checks.
For Huawei, failed SIP qualification with a valid registration requires 5 continuous
minutes before an alert; a missing registration still requires 90 seconds. Recovery
requires 60 seconds of reachability. Unknown states interrupt confirmation and
remain visibly unknown. Notifications include the failure reason.
No new wake locks or exact alarms are added. The page refreshes every 30 seconds
while visible and pauses automatic refresh in the background.

For Acrobits, the [dual registration setup](server/asterisk/README.md#acrobits-foreground-and-push-registrations)
allows the app and SIPIS to coexist. Calls, inbound SMS and alerts select one
reachable contact, preferring the app while it is registered and reachable.

The optional [private status dashboard](server/monitor/README.md) combines
server-side SIP checks with independent Android HTTPS reports. SIPIS registration
is labeled separately from direct client registration; neither proves that the
iPhone currently has connectivity or notification permission. A user-confirmed
test message records actual receipt at that moment. The dashboard requires its
own login and adds no browser background polling or carrier SMS sending.

See the [monitor deployment guide](server/monitor/README.md) for setup, alerts,
authentication and delivery limitations.

## Privacy and references

Examples use placeholder hosts and credentials. Keep real SIP passwords, signing
keys, exported settings, SMS databases, logs and private infrastructure notes out
of Git. **Configuration exports contain the SIP password in plain text.** Restrict
access to the server SMS database and define its retention policy. TLS/SRTP protects
the configured links, not against the PBX or push provider participating in them.

- [Mate 40 audio compatibility and test history](docs/MATE40_AUDIO_COMPAT.md)
- [Direct dialing and Asterisk log rotation](server/asterisk/README.md)
- [Receive-only SMS adapter and delivery limits](server/sms-relay/README.md)
- [Technical reference inherited from upstream](TECHNICAL.md)
- [Third-party notices](THIRD_PARTY_NOTICES.md)

Thanks to [sparkcyf / Voice SIP Agent](https://github.com/sparkcyf/android-voice-sip-agent)
for the original gateway, [Shizuku](https://github.com/RikkaApps/Shizuku) for
privileged access and [PJSIP](https://github.com/pjsip/pjproject) for SIP/media.
This fork adds Mate 40 compatibility, SMS integration, the Chinese UI and deployment
examples. Upstream and third-party products do not endorse this fork.

## License

Copyright (C) 2026 sparkcyf. Fork changes are contributed by this repository's contributors.

This program is free software; you can redistribute it and/or modify it under the
terms of the GNU General Public License as published by the Free Software
Foundation; either version 2 of the License, or (at your option) any later version.
See [LICENSE](LICENSE). As a special exception, linking with any library licensed
under the Apache License, Version 2.0 is permitted, provided all other code
complies with the GPL.

Planned maintenance supports up to 8 daily windows, each 1–120 minutes in Asia/Shanghai. Add/remove windows in settings; overlapping windows form a union. Existing single-window settings remain valid.
