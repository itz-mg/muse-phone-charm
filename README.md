# Muse Phone — Redmi Note 11 port of Muse r1

> **This is the touchscreen phone port, not the upstream Rabbit r1 app.** Build, install, pairing, and verification instructions are in [docs/development.md](docs/development.md). The old r1 side-button, scroll-wheel, keylayout, and LineageOS instructions do **not** apply.

Turn a spare Android phone (target: Redmi Note 11, HyperOS, Android 13)
into a Muse Charm-style gadget. Hold the character — or the orange
**HOLD TO TALK** button — speak, and release. Muse replies with text, and
Android reads it aloud.

It uses Meta's [Muse gadget SDK protocol](https://github.com/facebookincubator/muse-gadget-sdk).
It is not an official Meta app. App label: **Muse Phone**, package
`dev.cameronpak.muser1`, version `0.2.0-phone` (versionCode 2).

## Get started

Follow [Build and verify](docs/development.md) to build and install the APK, paste your SDK token directly into Muse Phone, pair from the Muse app, and configure Android permissions. The app includes reconnect, repair/re-pair, and full credential-reset controls. Setting Muse Phone as the Home app is optional and reversible.

## What changed vs upstream muse-r1

- **Character:** the r1 illustration is replaced by the user's own Snorlax
  avatar (transparent-background PNG, 1024×1024, in
  `app/src/main/res/drawable-nodpi/muse_character.png`). The upstream
  character's redistribution rights were never established, so it is not
  reused.
- **Talk controls:** hold the character or the orange **HOLD TO TALK** button to record; release to send. The button also supports TalkBack: double-tap to start recording, then double-tap again to send. It shows LISTENING / THINKING / SPEAKING states. The layout adapts to the phone's landscape display; the hint sits above the button and the conversation scroll clears it.
- **Rabbit r1 hardware removed:** `SideButtonService` + `SideButtonGesture`
  (accessibility service, tap-to-lock, wheel volume), the `mtk-kpd.kl`
  keylayout, and `SideButtonGestureTest` are deleted. No LineageOS install,
  no power-button replacement, no keylayout — the power button works
  normally. Recordings auto-submit when the 20-second limit is reached.
- **Home Assistant:** connect with a Home Assistant long-lived access token, search and select the devices, scenes, scripts, buttons and automations to show on the StandBy dashboard. Switches display the last confirmed Home Assistant state and refresh every 2.5 seconds; commands use explicit on/off services and then fetch the real state again. Automations have separate enable/disable and Run actions. The dashboard uses translucent glass-style cards and keeps the last confirmed view visible during a temporary connection loss.
- **Animated Muse presence:** the character visibly breathes, floats and sways, occasionally perks up and settles, and has orbiting light glints while idle. Listening, thinking, and speaking have distinct animated states. Conversation layout and character size adapt to the current interaction state.
- **Liquid Glass StandBy clock:** oversized, softly illuminated gradient numerals with a subtle breathing animation, date, and glass quick controls.
- **Hey Muse (on-device):** an opt-in foreground microphone service uses Android's on-device speech recognizer only. It never falls back to a cloud recognizer. The persistent microphone control and notification action both stop listening immediately.
- **Ultra-dim:** temporarily lowers this app window's brightness to 1%; one tap restores the previous window brightness. Leaving the app also restores it.
- **Morning alarm:** local one-time or repeating alarms, configurable time, system alarm ringtones, and a custom audio file picker. Uses Android alarm scheduling and a full-screen alarm notification.
- **HOME is optional and reversible:** device controls now offer
  **Exit to launcher**, which opens the Home-app chooser; the app never
  traps the user in Muse.
- **Wording:** "r1" references in the UI now say "this phone".
- **Muse setup and recovery:** paste or replace the 48-character SDK token inside the app; the token and issued device credentials are encrypted with Android Keystore. Reconnect keeps the pairing, repair/re-pair clears only the device session, and full reset forgets both token and pairing. No SDK token is hardcoded anywhere.
- **Unchanged:** BLE pairing, Noise-encrypted transport, voice recorder (16 kHz PCM), TTS, display history, shake-to-clear.

## What to expect

- Voice notes, not streaming dictation. Recordings last between 0.3 and 20 seconds.
- A full-screen character and reply text. Hold the character (or the
  HOLD TO TALK button) to talk; tap the character to open device controls.
- An optional on-device “Hey Muse” listener. Android 12+ and a supported
  on-device speech recognition service/language model are required; this
  implementation intentionally has no cloud fallback. It uses Android's
  on-device speech recognizer rather than a dedicated low-power DSP wake-word
  model, so battery use and availability must be checked on the target phone.
- A local morning alarm and a temporary ultra-dim display mode.
- Android text-to-speech, not Muse's native voice. Missing transcripts do not block replies or playback.
- Pairing preserved by same-signed app updates. Uninstalling or clearing app data requires pairing again.

Build the debug APK with the Gradle wrapper or the Windows helper script described in [docs/development.md](docs/development.md). The JVM unit tests are run as part of the standard Windows build. The obsolete Rabbit side-button instrumentation suite has been removed. **Not yet verified on the physical Redmi Note 11:** touchscreen recording, microphone capture, BLE pairing, Muse replies, and text-to-speech on HyperOS still require hands-on testing.

## For contributors

- [Build and verify](docs/development.md)
- [How the app works](docs/architecture.md)
- [RabbitMuseOS direction and side-button plan](docs/rabbit-muse-os.md)
- [Project glossary](CONTEXT.md)
- [Agent guidance](AGENTS.md)

## License

First-party code and documentation are licensed under [MIT](LICENSE). Vendored code retains its existing licenses and notices.
The character illustration is not covered by this license; its redistribution rights are not established here.
