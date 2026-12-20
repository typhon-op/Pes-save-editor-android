# Building TYphon from source

## Requirements

| Tool | Version used | Notes |
| --- | --- | --- |
| JDK | 17 (Temurin 17.0.21) | AGP 8.4 needs 17 or newer |
| Android SDK | Platform 34, Build-Tools 34.0.0 | `ANDROID_HOME` must point at it |
| Gradle | 8.7 (wrapper included) | no global install needed |
| OS | any | CPU-only build, no NDK |

## Commands

```bash
git clone https://github.com/typhon-op/Pes-save-editor-android.git
cd Pes-save-editor-android

export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties      # if not already present

./gradlew --no-daemon :app:testDebugUnitTest   # 160 tests, 36 skip without private saves
./gradlew :app:assembleDebug                   # app/build/outputs/apk/debug/app-debug.apk
```

`--no-daemon` is useful in containers. The unit-test heap is set to 1536 MB in
`app/build.gradle.kts`; the largest synthetic payload is about 11 MB.

## App identity

| Field | Value |
| --- | --- |
| Application ID | `com.typhon.peseditor` (debug suffix `.debug`) |
| Version | `0.3`, versionCode `13` |
| App label | `Pes save editor` (`values/strings.xml`, the only locale) |
| minSdk | 29 (Android 10) |
| targetSdk / compileSdk | 34 |
| Permissions | `INTERNET` only, for the GitHub update check |

## Signing

`app/build.gradle.kts` has a `release` signing config that points at
`app/keystore/typhon-release.jks` (alias `typhon`, passwords `typhon-release`). The key is
committed on purpose so a build installs over the previous one. It is not a secret and must not
be used for anything else.

The `releaseUnsigned` variant is the release build with `signingConfig = null`. It produces an
APK that is not installable until it is signed with your own key.

## Project layout

```
app/src/main/java/com/typhon/peseditor/
  MainActivity.kt            activity, file picker, update check URL
  core/Hashing.kt            SHA-256 helper
  export/                    MediaStore export, journal, recovery
  save/                      import router, native format, budget block, sessions, snapshots
  ui/                        one-screen Compose UI, state, themes, update checker
app/src/test/java/…          149 JVM tests; private fixtures in fixtures/raw (not committed)
```

## No native code

All logic is Kotlin. The APK has no `lib/` directory, so it does not depend on ARMv8.2
instructions or native libraries.
