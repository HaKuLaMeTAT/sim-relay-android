# Mate 40 Pro microphone-mute compatibility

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
adb shell am broadcast -a io.github.sparkcyf.voicesipagent.ADB_CONTROL \
  -n io.github.sparkcyf.voicesipagent/io.github.sparkcyf.voicesipagent.app.AdbControlReceiver \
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

These observations concern the diagnostic APK. This source port adds a setting
around the same bypass; it still requires a source-built APK and device retest.
Subsequent local SIP tests with the same diagnostic APK established inbound and
outbound two-way speech via Asterisk and foreground iOS Linphone. The recipient
confirmed the spare SIM's real caller ID on the outbound call, and hangup cleaned
up both legs. One earlier inbound call had effectively silent downlink capture
(`downVoiced=0`); the next call worked without an audio configuration change.
The cause of that intermittent failure is still unresolved.

These tests do not establish Bluetooth or speakerphone isolation, long-duration
stability, or iOS background delivery. The iPhone's SIP contact was absent after
tests; the reason for unregistering has not yet been verified.
Manual microphone mute may silence injected audio. Recheck isolation after
changing routing, connecting a headset, or updating the OS. No automatic model
detection or universal isolation guarantee is provided.

## Regression coverage

`CellularOwnershipTest` covers bypass cleanup without altering an existing user
mute and rejection after a second call appears. Existing tests exercise normal
mute ownership and restoration. `ConfigFileTest` round-trips the disabled value.

```sh
./gradlew :telephony:testDebugUnitTest :app:testDebugUnitTest :sip:test :gateway:test
```

Logs, phone numbers, SIP credentials, signing keys and diagnostic APKs are not
part of this source change.

Source-port validation: `:telephony:testDebugUnitTest :sip:test :gateway:test`
passed (90 tests, zero failures). `:app:testDebugUnitTest` is blocked by the
missing generated pjsua2 binding (`:sip-pjsua2:checkPjsua2`), so the configuration
test update and full app build have not yet been executed successfully.
