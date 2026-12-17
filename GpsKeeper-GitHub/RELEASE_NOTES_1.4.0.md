# GPS Keeper 1.4.0 — development release

## Call-audio routing
- Adds Bluetooth HFP profile inspection when Android exposes the public HEADSET profile.
- Records connected HFP devices and whether HFP audio is active.
- Records communication-device changes and the selected endpoint.
- Confirms a successful route only when Android reports the saved Bluetooth endpoint (address first, product-name fallback).
- Uses bounded, rate-limited Accessibility retries when a mismatch is positively observed or the saved HFP device is connected while no communication endpoint is reported.
- Keeps Accessibility as the actual call-selector controller; does not claim that a third-party app can force cellular-call routing through AudioManager or Bluetooth APIs.
- Restricts failure diagnostics to route-related UI labels rather than dumping arbitrary call-screen content.

## GPS and service controls
- Adds a visible Stop control in the app and in the ongoing notification.
- Persists the user's enabled/disabled choice so boot/Bluetooth receiver events do not restart a service the user explicitly stopped.
- Makes battery-optimization exemption optional; removes the restricted REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission from the manifest.
- Adds a clear background-location disclosure before requesting all-the-time location access.

## Interface and identity
- Replaces the basic control list with a dark, high-contrast dashboard.
- Adds live GPS, Wi-Fi, Bluetooth, HFP and route telemetry.
- Adds a custom adaptive launcher icon and monochrome icon artwork.
- Adds an Accessibility disclosure and affirmative-consent step before opening Android Accessibility settings.

## Important limitations / validation still required
- HFP profile inspection is best-effort. Android/OEM builds may restrict or omit profile state; the app reports unavailable rather than assuming.
- The app cannot guarantee that every phone dialer exposes an accessible audio selector or that Android will accept the requested route.
- The app has not been built with an Android SDK or tested on a physical phone in this environment. Validate compilation, Android 12–16 behavior, incoming/outgoing calls, wireless Android Auto projection, Audi OEM Bluetooth selection, screen-off operation, and Play policy declarations before release.
- Application ID remains `com.example.gpskeeper`. Choose the final permanent application ID before first Play Store publication; changing it later creates a different app.
- Adds a lightweight Accessibility-service polling loop while a routing attempt is armed, so retries do not depend entirely on another UI accessibility event arriving.

## Build compatibility patch
- Pins AndroidX AppCompat to 1.7.1 because AppCompat 1.8.0 caused AAPT2 resource-merging to fail in the reported Android Studio/Gradle environment (`a11y_description`: invalid Unicode escape). This does not change app behavior or routing logic.


## Build-fix revision 1.4.1

- Removed the AppCompat dependency entirely instead of repeatedly downgrading it.
- Migrated `MainActivity` from `AppCompatActivity` to AndroidX `ComponentActivity`; the existing Activity Result permission flow is preserved.
- Replaced the AppCompat theme reference with the platform Material no-action-bar theme. The app's dashboard uses its own explicit colors and styling.
- Added AndroidX Activity 1.13.0 as the direct activity-result host dependency.
- Bumped versionCode to 6 and versionName to 1.4.1.
- This is intended to remove the `a11y_description` resource that has repeatedly failed AAPT2 compilation. A local Android Studio build is still required to confirm.
