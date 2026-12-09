# Build and verify Muse Phone

This repository is the touchscreen Android phone port of Muse Phone. It does not use the Rabbit r1 side-button service, keylayout overrides, or the old r1 instrumentation fixtures.

## Requirements

- JDK 17–25 (the project has been tested with the supported Gradle toolchain range).
- Android SDK Platform 36.
- Android SDK Build Tools installed through Android Studio's SDK Manager.
- A Redmi Note 11 or Android emulator for device verification.

Set `ANDROID_HOME` to your Android SDK directory, or create a local, untracked `local.properties` containing:

```properties
sdk.dir=C:/Users/YOUR_USER/AppData/Local/Android/Sdk
```

On Windows, the repository includes a build script that checks Java and the Android SDK:

```powershell
.\build-apk.ps1 -Clean
```

To build without running JVM tests:

```powershell
.\build-apk.ps1 -SkipTests
```

On macOS or Linux, use the Gradle wrapper:

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

The APK is written to:

```
app/build/outputs/apk/debug/app-debug.apk
```

The build script runs the app assemble task and JVM unit tests. The obsolete Rabbit side-button Android instrumentation test was removed; there is no Android test APK to install.

## Install on the phone

Enable Developer options and USB debugging on the Redmi Note 11, connect it to the computer, approve the USB debugging prompt, then run:

```powershell
.\adb.exe devices
.\adb.exe install -r .\app\build\outputs\apk\debug\app-debug.apk
.\adb.exe shell am start -n dev.cameronpak.muser1/.MainActivity
```

If `adb.exe` is not in the current directory, use its full path or run these commands from Android SDK `platform-tools`.

## Touch controls

- **Hold the character or orange HOLD TO TALK button** to record.
- **Release after at least 300 ms** to submit the voice note. A shorter touch cancels the recording.
- A recording automatically submits at the 20-second limit.
- If Android shows the microphone permission prompt, grant it, then deliberately hold the control again to record.
- With TalkBack, activate the HOLD TO TALK button once to start recording and activate it again to submit.
- Tap the character briefly to open device controls.
- Long-press the empty background to open device controls.
- The Android power button remains under Android's normal control; the app does not intercept it.

The app requires an active Muse pairing and network connectivity before voice notes can be sent. Bluetooth is used for the initial gadget pairing flow; voice transport uses the phone's current network connection.

## First-run checklist

1. Install the app and open **Device controls → Muse account & connection → Paste or replace SDK token**.
2. On `gadgets.muse.ai`, open **Account → SDK tokens**, copy your `mgst_…` token, then use **Paste from clipboard** in Muse Phone. The app validates it and stores it encrypted with Android Keystore; it is not written to the APK or logs.
3. Open **Pair with Muse**. Enable Bluetooth and grant the requested Bluetooth permissions.
4. In the Muse app on your primary phone, add a gadget and select the `MuseGadget…` identity shown by Muse Phone.
5. Keep both phones on a network that permits the gadget connection.
6. Confirm the status changes to **READY**, then hold the on-screen talk control and speak.
7. Confirm that the reply appears in the conversation and Android text-to-speech reads it aloud.

**Connection recovery:** the app retries a dropped connection automatically with increasing delays while Muse Phone is open. Open **Device controls → Muse account & connection** for manual recovery: **Reconnect now** restarts the live session without deleting pairing credentials; **Repair / re-pair Muse** removes the saved device session but preserves the SDK token and stable gadget identity, then opens a fresh BLE pairing window; **Forget SDK token and pairing** clears both credentials from this phone without deleting your Muse account or conversations. If you replace or revoke the SDK token, pair the gadget again with the replacement token. HyperOS battery restrictions may also affect background activity; keep the app unrestricted while testing.


## Home Assistant dashboard

Open **Device controls → Connect Home Assistant** and enter the base URL and a Home Assistant long-lived access token. HTTPS is recommended. Plain HTTP is accepted only for local/private addresses such as `192.168.x.x`, `10.x.x.x`, `172.16–31.x.x`, `localhost`, or a `.local` hostname; do not send a bearer token over public, untrusted HTTP.

After connecting, enter StandBy mode and tap **Edit** beside Home. Search for and select the lights, switches, fans, covers, climate devices, media players, locks, scripts, scenes, buttons, vacuums, and automations you want displayed. The selection is saved on the phone and survives restarts. You can reopen **Edit** at any time to change it.

The dashboard reads current entity states from Home Assistant every 2.5 seconds. A switch is rendered from the server's confirmed state, not from the last local tap. Commands use explicit on/off services rather than Home Assistant's `toggle` service, then the app immediately fetches state again. This avoids stale local assumptions and race conditions when another Home Assistant client changes the same device. A failed request leaves the last confirmed state visible and reports the connection problem.

Automations have an enable/disable switch and a separate **RUN** action. Scenes, scripts, and button entities are one-shot **RUN** actions. Locks, covers, media players, climate devices, and vacuums use domain-specific Home Assistant services.

The StandBy dashboard is a glass-style native Android interface with translucent cards, subtle borders, rounded controls, and a custom-drawn Liquid Glass clock with a moving specular highlight. Its quick controls include microphone privacy, ultra-dim, and the morning alarm. It does not require a separate Home Assistant app or cloud service; the phone connects directly to the configured Home Assistant URL.

## Ambient interaction, wake word, display dimming and alarm

- The Muse character has a more expressive idle loop: visible breathing, gentle floating and swaying, an occasional perk-up-and-settle gesture, and orbiting light glints. Listening adds expanding ripples; thinking adds orbiting particles; speaking adds a rotating accent arc and voice bars. The conversation layout expands and contracts around the character based on the active interaction.
- **Hey Muse** is opt-in. The app uses SpeechRecognizer.createOnDeviceSpeechRecognizer() on Android 12+ and does not use a network recognizer fallback. The persistent foreground notification says that local listening is active and includes a **Turn mic off** action. The on-screen **MIC ACTIVE · LOCAL** control also stops the service and disables the preference.
- Android must expose an on-device recognition service and have the English (en-US) offline model available. If it does not, the app disables the feature and explains that on-device recognition is unavailable. This is continuous on-device speech recognition with phrase matching, not a dedicated low-power DSP wake-word model; expect higher battery use than a hardware wake-word engine. Test microphone arbitration, screen-off behavior, and HyperOS background restrictions on the actual Redmi Note 11 before relying on it.
- Only the wake phrase is recognized locally. After “Hey Muse” is detected, the app starts its normal voice-note capture and sends that recording through the existing Muse gadget connection, as the current Muse interaction requires.
- **Ultra-dim** sets the current app window brightness to 1% and consumes the next tap to restore the previous window brightness. The original setting is restored when the app is paused or destroyed; this does not change the phone's global brightness slider.
- **Morning alarm** stores its time, repeat weekdays, and sound URI locally. The sound can be selected from system alarm ringtones or an audio file using Android's document picker. A one-time alarm disables itself after ringing; selected weekdays schedule the next occurrence. Android 12+ may require granting **Alarms & reminders / exact alarm** access in system settings before enabling it. The alarm is rescheduled after device boot and rings through a full-screen alarm notification. If Android blocks full-screen notifications, the notification remains available to open the alarm screen.

## Verification status and limitations

- The Gradle build and JVM unit tests can be run with the commands above.
- The old Rabbit side-button instrumentation suite has been removed because it referenced code that is not part of this touchscreen port.
- The touch interaction, microphone capture, BLE pairing, Muse cloud response, and text-to-speech still need hands-on verification on the target Redmi Note 11. A successful APK build alone does not prove those hardware and account-dependent paths work.
- This is an independent phone port using the Muse gadget SDK protocol, not an official Meta application.
