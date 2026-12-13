# Build artifacts

## No release was published from this tree

No APK was built or uploaded during the current work, and nothing was pushed. This page records
what exists and what it is.

## `release/` directory

| | |
| --- | --- |
| File | `release/pes2018_ml_budget_editor_unsigned.apk` |
| Metadata | `release/RELEASE.json` |
| Size | 1,928,714 bytes |
| SHA-256 | `9f6e0ebf8547d47d91855e37eee0f4409169baf21bf71bf54b13019dbad59199` |
| Version | 0.1, versionCode 9 |
| minSdk / targetSdk | 29 / 34 |
| Signed | No. Android will not install it until it is signed. |

**This APK predates the current source.** It was built before the session and durability work
and before the documentation, backup-code and UI changes in this tree. It does not contain the
current code. Rebuild it from source when a new release is authorised; do not treat this file
as a description of the current app.

## Rebuilding

```
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon :app:assembleReleaseUnsigned
```

Then verify:

```
sha256sum app/build/outputs/apk/releaseUnsigned/*.apk
aapt2 dump badging app/build/outputs/apk/releaseUnsigned/*.apk | head -3
```
