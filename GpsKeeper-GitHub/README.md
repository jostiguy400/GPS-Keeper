# GPS Keeper

Android app for maintaining GPS updates during Android Auto projection and assisting with cellular-call Bluetooth audio selection.

## Build

Open this project in a current Android Studio installation with Android SDK Platform 37 and JDK 17. The uploaded original project did not include the Gradle wrapper scripts or wrapper JAR, so use Android Studio's Gradle project import with a local Gradle 9.9.2 installation, or generate a wrapper from Gradle after import. Then sync and build the `app` module. The archive intentionally does not include a signing key; configure a private release signing key in Android Studio/Gradle before generating a Play Store App Bundle.

## Version

1.4.0 (versionCode 5)

See `RELEASE_NOTES_1.4.0.md` for changes and known limitations.


Build compatibility: AppCompat has been removed. MainActivity now uses AndroidX ComponentActivity directly, avoiding the problematic AppCompat resource bundle.
