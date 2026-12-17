# GPS Keeper

**GPS Keeper** is an Android application project focused on maintaining GPS monitoring while Android Auto is in use and assisting with selection of a preferred Bluetooth audio endpoint during phone calls.

> **Project status:** Version 1.4.1 successfully built as a debug APK on December 17, 2026. The build has not, based on the project notes available for this README, been fully validated across Android devices, head units, and vehicle configurations. Treat the release as a testing build until real-device testing is complete.

## Contents

- [What it does](#what-it-does)
- [Current status and limitations](#current-status-and-limitations)
- [Requirements](#requirements)
- [Get the source](#get-the-source)
- [Build and run](#build-and-run)
- [Install the debug APK](#install-the-debug-apk)
- [Permissions and Android settings](#permissions-and-android-settings)
- [Bluetooth call-audio behavior](#bluetooth-call-audio-behavior)
- [Prepare a GitHub copy](#prepare-a-github-copy)
- [Create a signed release APK](#create-a-signed-release-apk)
- [Publish a GitHub Release](#publish-a-github-release)
- [Troubleshooting](#troubleshooting)
- [Change log](#change-log)
- [Privacy and security](#privacy-and-security)
- [Contributing](#contributing)
- [License](#license)

## What it does

The project is designed around two related use cases:

1. **GPS monitoring / Android Auto continuity** — run GPS monitoring through an Android foreground service and observe the Android Auto connection state.
2. **Bluetooth call-audio assistance** — use an Accessibility Service to identify the active phone-call audio selector and select the Bluetooth device chosen by the user.

The call-audio workflow uses Android UI accessibility rather than claiming that an ordinary third-party app can forcibly take over the phone application's active call-audio route. The app also includes Bluetooth/audio route diagnostics to help determine whether the requested endpoint was selected.

## Current status and limitations

- The project builds successfully with the configuration documented below.
- The app uses AndroidX Car App's `CarConnection` API to observe Android Auto connection state.
- The app's accessibility workflow depends on the phone's call UI and its accessibility node labels/layout. Android updates, phone manufacturers, dialer apps, and language settings can change that UI.
- Bluetooth routing behavior must be tested with the target phone, vehicle, and head unit. A successful build does **not** prove that a call will route to the intended vehicle.
- The project has been developed with a setup involving an aftermarket wireless Android Auto display and an Audi OEM Bluetooth hands-free system. Other combinations may behave differently.
- The app's minimum SDK is Android 12 (API 31). Actual compatibility still depends on the device's Android implementation and permissions.

## Requirements

The current project configuration uses:

| Component | Configuration |
|---|---|
| Application ID | `com.example.gpskeeper` |
| Version | `1.4.1` |
| Version code | `6` |
| Minimum Android SDK | 31 (Android 12) |
| Target Android SDK | 36 |
| Compile SDK | 37 |
| Java compatibility | Java 17 |
| Gradle | Use the included Gradle Wrapper |
| Android build plugin | `com.android.application` 9.5.3 |

Use a compatible, current Android Studio installation and the JDK configured by Android Studio. The Gradle Wrapper files in the repository should be used rather than installing a separate Gradle version.

## Get the source

Clone the repository after it has been published:

```bash
git clone https://github.com/YOUR-GITHUB-ACCOUNT/GPS-Keeper.git
cd GPS-Keeper
```

Replace `YOUR-GITHUB-ACCOUNT` with the GitHub account or organization that owns the repository.

Alternatively, download the repository ZIP from GitHub and extract it.

## Build and run

### Open in Android Studio

1. Open Android Studio.
2. Choose **Open** and select the project folder.
3. Allow Gradle sync to complete.
4. Connect an Android device with USB debugging enabled, or use a suitable emulator.
5. Select the `app` run configuration and press **Run**.

### Build from Windows PowerShell

Open PowerShell in the project root and run:

```powershell
.\gradlew.bat clean :app:assembleDebug
```

The debug APK is normally created at:

```text
app\build\outputs\apk\debug\app-debug.apk
```

### Build from macOS or Linux

From the project root:

```bash
chmod +x ./gradlew
./gradlew clean :app:assembleDebug
```

The debug APK is normally created at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Install the debug APK

Install from Android Studio using the Run button, or install with Android Debug Bridge:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

If Android blocks installation, enable installation from the source you are using (for example, the browser or file manager) in Android settings. Only install APKs from sources you trust.

## Permissions and Android settings

The app's manifest and features require Android permissions and user-granted settings. Depending on the device and which features are used, setup can include:

- **Location:** grant the location permissions requested by the app. Background location may require a separate settings step and an additional explanation on newer Android versions.
- **Notifications:** allow notifications so the foreground service can show its ongoing notification.
- **Bluetooth:** grant nearby-device / Bluetooth permissions requested by the app.
- **Phone state:** grant phone-state access if requested by the installed version.
- **Accessibility:** manually enable the GPS Keeper accessibility service in Android Accessibility settings. This is needed for the assisted call-audio selection workflow.
- **Battery optimization:** if GPS monitoring is interrupted while the app is in the background, review the phone manufacturer's battery/background restrictions. Only change battery settings if needed and understood.

Android menu names vary by manufacturer and OS version. Grant only the permissions needed for the features you intend to use. Do not enable Accessibility for an app unless you understand what it does.

## Bluetooth call-audio behavior

The intended use case is to keep wireless Android Auto connected to the aftermarket display while using the vehicle's OEM Bluetooth hands-free system for cellular call audio.

Important technical notes:

- Wireless Android Auto commonly uses Bluetooth during connection setup and Wi-Fi for projection. Changing Bluetooth settings can therefore affect Android Auto connectivity.
- Android controls call-audio routing through the active call and telephony stack. A normal app cannot assume it can directly force the active cellular call route using `AudioManager`.
- GPS Keeper's assisted workflow uses Accessibility to interact with the phone-call audio selection UI. Its success depends on the phone's dialer and the audio selector UI.
- The preferred Bluetooth device must be paired and available to the phone.
- Test with a non-critical call before relying on the behavior while driving. Configure and troubleshoot only while parked.

## Prepare a GitHub copy

A PowerShell helper script, `Prepare-GpsKeeper-GitHub.ps1`, is provided separately with this project workflow. It creates a clean sibling folder for GitHub upload and excludes common generated files, local configuration, APKs, and signing-key file types.

From the project root, run:

```powershell
powershell -ExecutionPolicy Bypass -File .\Prepare-GpsKeeper-GitHub.ps1
```

By default, the script creates a sibling folder named `GpsKeeper-GitHub`.

**Review the staged folder before publishing.** The script is a convenience filter, not a security audit. Search the source for passwords, API keys, tokens, private URLs, personal information, and other secrets. Do not publish a release keystore or signing passwords.

## Create a signed release APK

A debug APK is useful for testing. For distribution, create a signed release APK:

1. In Android Studio, select **Build → Generate Signed Bundle / APK**.
2. Select **APK** and continue.
3. Create a new keystore if you do not already have one for this app.
4. Store the keystore and passwords in a secure backup location.
5. Select the `release` build variant and complete the wizard.
6. Install and test the resulting release APK on a real device before publishing.

The output is normally under:

```text
app/build/outputs/apk/release/
```

### Signing-key security

- Keep the `.jks` or `.keystore` file private.
- Never commit signing keys, passwords, or signing property files to GitHub.
- Back up the keystore securely. Future updates intended to install over an existing installation must be signed with the same signing identity.
- If the signing key is lost, you may not be able to publish an update that installs as an update to users' existing copy.

## Publish a GitHub Release

1. Push the reviewed source project to a GitHub repository.
2. Open the repository's **Releases** page.
3. Choose **Draft a new release**.
4. Create a version tag, for example `v1.4.1`.
5. Add a concise release title and notes.
6. Attach the tested, signed release APK.
7. Publish the release.

Do not attach a debug APK as though it were a production release. Clearly label test builds and known limitations.

## Troubleshooting

### `mergeDebugResources` fails with an `a11y_description` Unicode escape error

During development, Android resource compilation failed because the `a11y_description` string contained an apostrophe in the phrase `the user's chosen Bluetooth device`. The string was rewritten to avoid the apostrophe. After that change, `:app:mergeDebugResources` and `:app:assembleDebug` completed successfully.

If this error reappears:

1. Check `app/src/main/res/values/strings.xml`.
2. Inspect the `a11y_description` string for unescaped apostrophes or backslashes.
3. Inspect Gradle's merged resource file under `app/build/intermediates/incremental/`.
4. Re-run:

```powershell
.\gradlew.bat clean :app:assembleDebug
```

Do not remove AndroidX Car App just to work around this resource error; the app uses its `CarConnection` API.

### Deprecated system-bar API warnings

The successful 1.4.1 build reported three Kotlin warnings in `MainActivity.kt` for deprecated APIs:

- `statusBarColor` (line 67)
- `navigationBarColor` (line 68)
- `systemUiVisibility` (line 69)

These were warnings, not build errors. They did not prevent APK generation. They can be modernized in a later change and should be retested after modification.

### Android Auto disconnects when changing Bluetooth settings

The Android Auto connection and the phone's Bluetooth call-audio connection can interact. Do not assume that changing the default Bluetooth device or disabling a Bluetooth profile will preserve wireless Android Auto. Test changes while parked and record the phone model, Android version, head unit, and vehicle Bluetooth behavior when reporting a problem.

### Accessibility service does not select the vehicle

Check that:

1. The vehicle's OEM Bluetooth hands-free system is paired and connected.
2. The GPS Keeper accessibility service is enabled.
3. A phone call is active and the call-audio selector is available.
4. The phone's dialer exposes accessible labels and controls for the audio selector.
5. The device selected in the app matches the paired vehicle endpoint.

If it still fails, report the phone model, Android version, dialer app, vehicle/head unit, and the exact steps that reproduce the issue. Avoid sharing phone numbers, contact names, or call content.

## Change log

This log records the changes and build results documented during the development work available for this README. It is not a substitute for a complete Git commit history.

### 1.4.1 — December 17, 2026

**Build status: successful debug build**

- Removed the AppCompat activity dependency from the app's activity implementation and migrated the main activity to AndroidX `ComponentActivity`.
- Switched to a platform Material no-action-bar theme.
- Updated the activity dependency used by the project.
- Retained AndroidX Car App integration for Android Auto connection observation.
- Reworked the accessibility service description string to avoid the resource compiler issue caused by the apostrophe in the original string.
- Confirmed `:app:mergeDebugResources`, Kotlin compilation, DEX processing, APK packaging, and `:app:assembleDebug` completed successfully.
- Remaining warnings: deprecated system-bar properties in `MainActivity.kt` (`statusBarColor`, `navigationBarColor`, and `systemUiVisibility`).

### 1.4.0 — Development release

The 1.4.0 development work included:

- A redesigned dark dashboard with teal accents.
- Updated application icon.
- Bluetooth hands-free diagnostics and audio-route status information.
- Accessibility-assisted call-audio endpoint selection improvements.
- Bounded retries and route verification logic.
- Service controls and accessibility disclosure.
- Optional battery-optimization guidance.

The first 1.4.0 build attempt encountered an Android resource compilation failure. Subsequent work led to the 1.4.1 dependency/activity migration and resource-string correction described above.

### Earlier development

Earlier iterations included GPS monitoring, Android Auto connection observation, and the accessibility-based call-audio selection workflow. A complete historical list of changes for versions before 1.4.0 has not been reconstructed here.

## Privacy and security

GPS Keeper uses sensitive Android capabilities, including location and Accessibility. Before public distribution:

- Publish a privacy policy that accurately describes what the app accesses, why it accesses it, whether any data is stored, and whether anything is transmitted.
- Verify the actual behavior of the code and all dependencies before making privacy claims.
- Explain the Accessibility Service clearly to users before they enable it.
- Do not collect or publish call content, contact details, location history, or diagnostic logs containing personal information unless there is a clear need and appropriate user consent.
- Keep signing credentials and secrets out of the repository.

The accessibility service description in the app says it inspects only labels needed to find the call audio selector and selected Bluetooth device and does not store or transmit message or contact content. Review the implementation before treating that description as a complete privacy audit.

## Contributing

Bug reports and pull requests are welcome once the repository is public.

When reporting a bug, include:

- GPS Keeper version.
- Phone manufacturer and model.
- Android version.
- Vehicle and head-unit configuration, if relevant.
- Steps to reproduce the issue.
- Relevant sanitized build logs.

Do not include personal data, phone numbers, contact names, passwords, signing keys, or unredacted location traces.

## License

No license has been selected in this README. Until a license file is added, do not assume that the code is available for reuse, redistribution, or modification under an open-source license.

Choose a license (for example, MIT, Apache-2.0, or GPL-3.0) and add its full license text in a file named `LICENSE` before describing the repository as open source.
