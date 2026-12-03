# Mate 40 Pro microphone-mute compatibility

## Chinese interface in this fork

The debug launcher label is now **SIM 中继 · 开发版** (formerly VSA Mate40 Dev),
with an adaptive SIM-and-waveform icon. The package remains
`io.github.sparkcyf.voicesipagent.fork`, so installing an update preserves settings.
The Chinese interface has Overview, SMS, Connection, Device and Logs tabs, a pine-green
light/dark theme, and localized dialer/notification text. Connection security and
protocol controls are expandable; the existing SIP draft ViewModel retains edits
when switching tabs. Raw diagnostic logs and protocol identifiers remain intact.

The UI changes do not change call ownership, audio routing or takeover behavior.
Source-built fork APKs subsequently passed real inbound/outbound calls and SMS
tests, including Acrobits over the public network and locked-screen notifications.
Keep Shizuku installed. Disable takeover in obsolete gateway/diagnostic apps
before removing them; run only one gateway at a time.

## Why this option exists

On a Kirin 9000 Mate 40 Pro (NOH-AN00), HarmonyOS 4.2 / Android API 31,
Telecom's global microphone mute also silenced audio injected into TELEPHONY_TX.
Capture and playback frame counters continued advancing, so counters alone did
not establish that the remote party could hear the injected audio.

The fork adds `muteMicrophone` (default **true**). Disabling it skips acquisition
of the global microphone-mute lease after the existing active, owned, single
cellular-call checks. Cleanup still releases any lease actually acquired. It
does not force an existing user mute off or change the audio backend.

## Configuration

In the app, disable **Mute phone microphone during gateway calls** for a device
whose local microphone isolation has been physically verified. Changes during
calls are deferred until calls finish. The setting persists across app restarts.

Equivalent adb control (use the package of the installed build):

```sh
adb shell am broadcast -a io.github.sparkcyf.voicesipagent.CONTROL \
  -n io.github.sparkcyf.voicesipagent.fork/io.github.sparkcyf.voicesipagent.app.AdbControlReceiver \
  --es op provision --ez mute_microphone false
```

JSON import/export uses `device.muteMicrophone`. Older upstream versions reject
this new key; remove it before importing a fork-exported configuration there.
Restoring `true` returns to the upstream mute policy. Status includes
`microphone_mute=on|off`.

## Device evidence and limits

The diagnostic APK based on v0.4.3 was tested with direct audio (method 2),
16 kHz PCM, and earpiece muting disabled:

- An injected fixed tone was inaudible with global mute and audible without it.
- With the mute bypass, an inbound call auto-answered and a clear digital echo
  was audible to the caller. Speech beside the Huawei handset was not audible
  to that caller in the tested setup.
- Echo/tone test takeover was disabled after testing.

These initial observations concern the historical diagnostic APK. The source
port adds a setting around the same bypass and was subsequently retested.
Subsequent local SIP tests with the same diagnostic APK established inbound and
outbound two-way speech via Asterisk and foreground iOS Linphone. The recipient
confirmed the spare SIM's real caller ID on the outbound call, and hangup cleaned
up both legs. One earlier inbound call had effectively silent downlink capture
(`downVoiced=0`); the next call worked without an audio configuration change.
The cause of that intermittent failure is still unresolved.

At that early Linphone stage, iOS background delivery was unverified and the
iPhone's SIP contact was absent after testing. Later source-built fork testing
with Asterisk 20 and Acrobits Softphone passed real two-way incoming/outgoing
calls, SIM caller ID, hangup, mobile-data access, locked-screen ringing and SMS
notifications. The tested setup used TLS and SDES-SRTP; Acrobits SIPIS and Apple
APNs provide background notifications. This does not retroactively explain the
early downlink failure or establish long-duration stability, Bluetooth or
speakerphone isolation.
Manual microphone mute may silence injected audio. Recheck isolation after
changing routing, connecting a headset, or updating the OS. No automatic model
detection or universal isolation guarantee is provided.

## Regression coverage

### Source-built test application

The fork's debug build installs as `io.github.sparkcyf.voicesipagent.fork`, labeled
**SIM 中继 · 开发版** (previously VSA Mate40 Dev), so it can coexist with upstream and the earlier diagnostic
APK. Grant Shizuku access to this package separately. Run only one gateway's
takeover at a time. The workaround remains opt-in in source builds.

Build native dependencies on Linux/WSL with the Linux NDK (28.2.13676358), SWIG
and a C/C++ build toolchain. Use an LF checkout for shell scripts. For a Windows
Gradle build, copy the resulting `sip-pjsua2/src/generated` directory back to the
Windows checkout. Generated files are intentionally not committed.

```sh
ANDROID_HOME=/path/to/sdk ANDROID_NDK_ROOT=/path/to/linux-ndk \
  APP_PLATFORM=android-30 ABIS=arm64-v8a bash sip-pjsua2/native/build-pjsua2.sh
./gradlew :app:assembleDebug
```

The native script explicitly passes the selected API to OpenSSL too; otherwise
OpenSSL can default to a newer NDK API than the phone supports.

For adb control of the debug build, the component is
`io.github.sparkcyf.voicesipagent.fork/io.github.sparkcyf.voicesipagent.app.AdbControlReceiver`.
Use `provision --ez mute_microphone false --ei audio_method 2` and
`earpiece-mute --ez on false` for the tested Mate 40 configuration.

### Tests

`CellularOwnershipTest` covers bypass cleanup without altering an existing user
mute and rejection after a second call appears. Existing tests exercise normal
mute ownership and restoration. `ConfigFileTest` round-trips the disabled value.

```sh
./gradlew :telephony:testDebugUnitTest :app:testDebugUnitTest :sip:test :gateway:test
```

Logs, phone numbers, SIP credentials, signing keys and diagnostic APKs are not
part of this source change.

Source-port validation: `:telephony:testDebugUnitTest :sip:test :gateway:test`,
`:app:testDebugUnitTest :privileged:testDebugUnitTest :sip-pjsua2:testDebugUnitTest`
passed at the source-port stage (260 tests in total, zero failures). This includes
the configuration round-trip with microphone mute disabled. Native bindings are
generated from upstream release sources. Later physical-call validation is
summarized above; these historical counts are not a claim that every later build
reran the full suite.

### Gateway UI closeout (sms2)

The sms2 build adds a dedicated SMS tab and a home summary for local pending
messages and the latest received timestamp. Server acceptance is explicitly
distinguished from iPhone delivery or read status; message bodies are collapsed
by default. The gateway switch explains that pausing also suspends SMS forwarding,
while SMS capture remains enabled independently and queues messages locally.

Audio mute controls and echo diagnostics are collapsed on the device page.
The Mate 40 compatibility hint compares the current direct-audio and mute settings
with the previously verified combination; it is not an automatic audio-isolation
measurement. Displayed card numbers start at 1; stored slot IDs and SIP headers
remain zero-based. No audio-routing or SIP/SMS transport implementation changes
are included. Existing app unit tests (99) and the debug build passed, followed by
on-device navigation, message expansion and permission/registration checks.
