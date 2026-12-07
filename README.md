# Muse Phone — Redmi Note 11 port of Muse r1

> **This copy is the phone port, not the upstream r1 app.** See
> [`../SETUP.md`](../SETUP.md) for install/pairing instructions. The r1
> docs below (`docs/lineageos.md`, `docs/setup.md` steps 4–5, the side
> button, the scroll wheel) do **not** apply to this port.

Turn a spare Android phone (target: Redmi Note 11, HyperOS, Android 13)
into a Muse Charm-style gadget. Hold the character — or the orange
**HOLD TO TALK** button — speak, and release. Muse replies with text, and
Android reads it aloud.

It uses Meta's [Muse gadget SDK protocol](https://github.com/facebookincubator/muse-gadget-sdk).
It is not an official Meta app. App label: **Muse Phone**, package
`dev.cameronpak.muser1`, version `0.2.0-phone` (versionCode 2).

## Get started

See [`../SETUP.md`](../SETUP.md): install the APK, provision your SDK
token over USB, pair from the Muse app, set HyperOS permissions, and
optionally set Muse Phone as the Home app (reversible).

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
  normally. The 20-second recording cap now always auto-submits on release
  (the old "hold to keep, wheel to discard" path is gone).
- **HOME is optional and reversible:** device controls now offer
  **Exit to launcher**, which opens the Home-app chooser; the app never
  traps the user in Muse.
- **Wording:** "r1" references in the UI now say "this phone".
- **Unchanged:** BLE pairing, Noise-encrypted transport, credential
  storage (Keystore AES-GCM), voice recorder (16 kHz PCM), TTS, display
  history, shake-to-clear. No SDK token is hardcoded anywhere.

## What to expect

- Voice notes, not streaming dictation. Recordings last between 0.3 and 20 seconds.
- A full-screen character and reply text. Hold the character (or the
  HOLD TO TALK button) to talk; tap the character to open device controls.
- Android text-to-speech, not Muse's native voice. Missing transcripts do not block replies or playback.
- Pairing preserved by same-signed app updates. Uninstalling or clearing app data requires pairing again.

This project currently uses source-built debug APKs (see `../build.sh`;
Gradle is not used — its daemon IPC is blocked in this VM).
See [verification status and limitations](docs/development.md#verification-status) before relying on a feature or firmware configuration.
**Not yet verified on real hardware:** BLE pairing on the Redmi Note 11,
first launch / TTS on HyperOS, and touchscreen recording on the Redmi Note 11 have not been exercised on a physical phone. Clean build + APK signature + 29/29 JVM
unit tests pass (see `../SETUP.md`).
The obsolete Rabbit side-button instrumentation suite has been removed. The current build runs the JVM unit tests; physical-device touch, microphone, BLE pairing, and HyperOS behavior still require verification on the Redmi Note 11.

## For contributors

- [Build and verify](docs/development.md)
- [How the app works](docs/architecture.md)
- [RabbitMuseOS direction and side-button plan](docs/rabbit-muse-os.md)
- [Project glossary](CONTEXT.md)
- [Agent guidance](AGENTS.md)

## License

First-party code and documentation are licensed under [MIT](LICENSE). Vendored code retains its existing licenses and notices.
The character illustration is not covered by this license; its redistribution rights are not established here.
