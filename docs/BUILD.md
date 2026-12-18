# Building

All four apps build from this repository with one command and are signed with one key.

## In Termux

1. Install [Termux](https://f-droid.org/packages/com.termux/) from F-Droid and grant storage access once:

   ```
   termux-setup-storage
   ```

2. Get the source, either with Git:

   ```
   pkg install -y git
   git clone https://github.com/0x44616D69616E/i2p-android ~/i2p-android-development/i2p-android
   ```

   or from a source archive: put `i2p-android-<version>.zip` and `build-from-downloads.sh` (a copy of `tools/build-from-downloads.sh`) in Downloads and run

   ```
   bash /sdcard/Download/build-from-downloads.sh
   ```

   It unpacks the newest `i2p-android*.zip` from Downloads into `~/i2p-android-development/i2p-android`, keeps any existing Git history there (saving uncommitted changes to a backup archive first), and starts the build.

3. Create the signing key once (skip this if you already have the suite key in `~/.local/share/i2p-suite/signing`):

   ```
   bash ~/i2p-android-development/i2p-android/tools/init-signing.sh
   ```

4. Build:

   ```
   bash ~/i2p-android-development/i2p-android/tools/build.sh
   ```

The script installs what it needs (OpenJDK 21, aapt2, zipalign, apksigner, Gradle, the Android platform and build tools), verifies every download against a pinned SHA-256, runs the unit tests, builds the release APKs, signs them and copies them with a checksum file to Downloads. It asks for the signing password once, at the start, and ignores any password left in the environment. After signing it checks every APK's certificate, package name, version name and version code.

The first build downloads several hundred megabytes of tools and libraries and can take half an hour or more on a phone; later builds reuse them. Keep Termux in the foreground, or acquire a wake lock from its notification. The build uses up to 45 % of the device's memory; close other apps on phones with 6 GB or less. On constrained devices the lint pass is skipped; set `I2P_ANDROID_LINT=1` to run it.

In Fish, run the commands exactly as shown; each one starts Bash itself.

## On Linux

Requirements: JDK 17 or newer, `curl`, `unzip`, and either an Android SDK or nothing (the script installs the platform and build tools into `~/android-sdk`).

```
tools/init-signing.sh
tools/build.sh
```

Signed APKs and `SHA256SUMS-v<version>.txt` are written to `dist/`. Set `OUTPUT_DIR` to choose another folder, `ANDROID_HOME` to use an existing SDK, and `SUITE_SIGNING_DIR` to keep the key elsewhere.

For development, Android Studio opens the project directly, and `./gradlew` builds unsigned APKs and runs the tests. Run `tools/prepare-router.sh` once before the first build so the i2pd binaries are in place.

## Outputs

| File | Contents |
|---|---|
| `Umbra-v<version>.apk` | arm64, 32-bit ARM, x86_64 |
| `Hush-v<version>.apk` | arm64, 32-bit ARM, x86_64 |
| `Veil-v<version>.apk` | arm64 |
| `Veil-v<version>-armeabi-v7a.apk` | 32-bit ARM |
| `Shadowboard-v<version>.apk` | arm64, 32-bit ARM, x86_64 |
| `<apk>.sha256` | Checksum of each APK |
| `SHA256SUMS-v<version>.txt` | Checksums of all APKs |

## Interface screenshots

The screens can be rendered on the JVM with Robolectric for review. This is optional, is never part of a release build, and needs network access to Maven Central:

```
./gradlew --dependency-verification lenient -Psuite.screenshots=true testDebugUnitTest --tests '*Screenshots*'
```

Images are written to `<app>/build/screenshots/`.

## Signing

All four apps must carry the same certificate: Umbra only serves suite apps signed like itself, and Android only installs updates signed with the original key. `tools/sign-apk.sh` refuses to produce an APK whose certificate differs from the fingerprint saved when the key was created.

Back up `~/.local/share/i2p-suite/signing` and the password offline. A lost key means users must uninstall and reinstall to get future versions.
