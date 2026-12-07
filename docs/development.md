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

1. Install the app and securely provision your Muse SDK token using the project setup instructions. Never commit the token to the repository.
2. Open Muse Phone and grant microphone access when prompted.
3. Enable Bluetooth and grant the requested Bluetooth permissions.
4. In the Muse app on your primary phone, add a gadget and select the identity shown by Muse Phone.
5. Keep both phones on a network that permits the gadget connection.
6. Confirm the status changes to **READY**, then hold the on-screen talk control and speak.
7. Confirm that the reply appears in the conversation and Android text-to-speech reads it aloud.

If pairing or connection fails, use the device controls to reconnect and verify Bluetooth, Wi-Fi, and Android app permissions. HyperOS battery restrictions may also affect background activity; keep the app unrestricted while testing.

## Verification status and limitations

- The Gradle build and JVM unit tests can be run with the commands above.
- The old Rabbit side-button instrumentation suite has been removed because it referenced code that is not part of this touchscreen port.
- The touch interaction, microphone capture, BLE pairing, Muse cloud response, and text-to-speech still need hands-on verification on the target Redmi Note 11. A successful APK build alone does not prove those hardware and account-dependent paths work.
- This is an independent phone port using the Muse gadget SDK protocol, not an official Meta application.
