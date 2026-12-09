# Muse Phone architecture

Muse Phone is a native Kotlin Android port of a Muse gadget for the Redmi Note 11. The UI is built with native Android Views; BLE pairing, encrypted transport, voice capture, text-to-speech and device controls run on the phone. This is an independent community implementation, not an official Meta application.

## Muse SDK integration

The upstream [Muse Gadget SDK](https://github.com/facebookincubator/muse-gadget-sdk) currently publishes device SDKs for ESP32, Linux and Zephyr. It does not publish a drop-in Android client SDK. The phone app therefore implements the gadget protocol natively in Kotlin; running the Linux SDK on the phone or putting the ESP32 SDK into an Android APK would be the wrong integration boundary.

Keep the implementation aligned with the upstream [gadget protocol](https://github.com/facebookincubator/muse-gadget-sdk/tree/main/protocols) and its pairing/transport behavior. Keep the BLE, credential and transport layers separate from the UI so upstream protocol changes can be reviewed and ported independently.

## Token setup and credential storage

The SDK token is obtained from **gadgets.muse.ai → Account → SDK tokens**. The first-run flow and **Device controls → Muse account & connection** allow the user to paste it from the clipboard directly into the app. The input is validated against the upstream `mgst_` token format and then encrypted using Android Keystore AES-GCM.

`CredentialStore` stores the SDK token and the device credentials issued during pairing in an encrypted file under `noBackupFilesDir`. Android backup is disabled. The token is never hardcoded, written to the APK, or intentionally printed in logs. The older `files/pending-sdk-token` USB import remains available for development and recovery.

The store exposes separate reset scopes:
- `clearPairing()` removes only the issued device session and preserves the SDK token and stable device identity.
- `clearMuseSetup()` removes the SDK token and issued device session, while preserving the local gadget identity so a fresh pairing uses the same advertised identity.

## Pairing and repair

`PairingServer`, `PairingCrypto` and `BleFraming` implement the phone's BLE peripheral pairing flow. `DeviceIdentity` supplies the stable node ID, device ID and `MuseGadget…` BLE name. The user completes pairing in the Muse app on their primary phone; the resulting device credentials are verified and stored before the app starts the transport.

The connection screen offers three recovery scopes:
1. **Reconnect now** closes and recreates the live session without deleting the pairing.
2. **Repair / re-pair Muse** removes the saved device session, keeps the SDK token and identity, and opens a fresh BLE pairing window.
3. **Forget SDK token and pairing** clears both local credentials. It does not delete the user's Muse account or server-side conversations.

If the SDK token is replaced or revoked, pair the gadget again using the replacement token. The SDK token used for a pairing is recorded by Muse at pairing time.

## Transport and retry behavior

`MuseConnection` discovers the account's Muse VM, refreshes device credentials when needed, and opens a Noise-encrypted WebSocket session. `NoiseSession` handles the handshake and cipher states; `WireCodec` handles the wire envelopes; `ReplyTracker` associates acknowledgments, user transcripts and reply events with the active turn.

`MainActivity` supervises the transport while the app is in the foreground. If the socket is lost or an initial connection attempt fails, it retries with bounded exponential backoff (1, 2, 4, 8, 16, then 32 seconds). Manual reconnect cancels the retry loop and starts a fresh session. Leaving the app stops foreground retry activity; returning to the app attempts to reconnect using the saved pairing.

## Voice path

1. The user holds the character or the **HOLD TO TALK** control.
2. `VoiceRecorder` records 16 kHz, mono, PCM16 samples and wraps them as a WAV file in memory.
3. On release, the app sends the voice note through `MuseConnection`. Recordings shorter than 0.3 seconds are discarded; capture stops at 20 seconds.
4. Muse returns reply text. `MuseScreen` renders it and `SpeechOutput` reads the completed reply through Android text-to-speech.

The app requests text output because Muse voice-output requests returned generic server errors in earlier live tests. Android TTS is the fallback; it is not Muse's native voice. Missing transcripts do not block replies or playback.

## Avatar and interface states

`MuseScreen.Character` draws the existing avatar bitmap with state-driven animation. Idle includes breathing, floating, a gentle sway, an occasional perk-up-and-settle gesture and orbiting glints. Listening adds expanding ripples; thinking adds orbiting particles; speaking adds a rotating accent arc and voice bars. The UI transitions between idle and conversation layouts without replacing the avatar asset.

StandBy uses a custom-drawn Liquid Glass clock and icon-only quick controls. The Home Assistant dashboard reads confirmed entity states from the configured Home Assistant instance and sends domain-specific service calls.

## Local device features

- **Ultra-dim:** changes only the current app window brightness and restores the previous value on the next tap or when leaving the app.
- **Morning alarm:** uses Android alarm scheduling, local preferences and the system notification/alarm UI.
- **Hey Muse:** optional on-device speech-recognition experiment. It is not required for normal push-to-talk use and is not part of the Muse SDK connection.
- **Display history:** local transcript/reply text only; it does not retain audio files or delete server-side Muse history.

## Upstream provenance

The transport and session behavior are based on Meta's [Muse Gadget SDK](https://github.com/facebookincubator/muse-gadget-sdk). Keep the [protocol provenance](../app/src/main/java/dev/cameronpak/muser1/transport/PROVENANCE.md), Apache-2.0 license and third-party notices intact.
