# Building OpenVoice

You need JDK 17 or newer and the Android SDK with platform 36, NDK 28.2.13676358 and CMake 3.31.6. Android Studio offers to install what is missing.

```bash
git clone --recurse-submodules https://github.com/CrossbowCraft13/OpenVoice.git
cd OpenVoice
./gradlew assembleDebug
```

The first build downloads about 100 MB of speech library and models from the sherpa-onnx releases, checks their hashes and keeps them in `~/.gradle/openvoice-speech`.

## Tests

```bash
./gradlew testDebugUnitTest          # command understanding, memory, text handling
./gradlew connectedDebugAndroidTest  # the real app on a connected phone or emulator
```

The device tests play recordings into the app in place of the microphone and use the real speech models. To include the language model test, push a small GGUF chat model to `/data/local/tmp/openvoice-test.gguf` with `adb`. The voice test downloads the natural voices (129 MB) onto the device.

## Signed releases

Create `keystore.properties` in the project folder. Git ignores it.

```properties
storeFile=/path/to/release.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

Then run `./gradlew assembleRelease`. Android only installs an update when it is signed with the same key as the installed version, so keep the keystore and its password safe.

To publish from GitHub, add the repository secrets `SIGNING_KEY` (the keystore, base64 encoded), `KEY_ALIAS`, `KEY_STORE_PASSWORD` and `KEY_PASSWORD`, raise `versionCode` and `versionName` in `app/build.gradle.kts`, and push a tag such as `v2.0.1`.

Installed apps find the new version through GitHub's "latest release", so:

- the tag has to match `versionName`, and `versionCode` has to go up,
- the release has to include the signed APK and must not be marked as a pre-release,
- the key has to stay the same.

## Trying an update

Debug builds look for updates at `http://127.0.0.1:8099/latest.json` in place of GitHub. `./gradlew assembleDebug -PnextVersion=true` builds a version 99.0.0 to update to. The end of `.github/device-tests.sh` shows the whole round trip.
