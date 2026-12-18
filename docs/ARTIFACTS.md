# Build artifacts

## Unsigned release APK

| | |
| --- | --- |
| File | `release/pes2018_ml_budget_editor_unsigned.apk` |
| Metadata | `release/RELEASE.json` |
| Package | `com.typhon.peseditor` |
| Size | 1,950,270 bytes |
| SHA-256 | `53ac28459ede0bc2fa02b5b51c33a7ad646e88038bb408be0eb59c9f16fcecfb` |
| Version | 0.1-unsigned, versionCode 9 |
| minSdk / targetSdk | 29 / 34 |
| Source commit | `2a45ada9defa1874cb8ebacb57bc26bba96ef09d` |
| Signed | No. `apksigner verify` reports `DOES NOT VERIFY` and no signature files are in the archive. Android will not install it until it is signed. |

The APK is the `releaseUnsigned` build of that commit: R8 minified, not debuggable, and never
signed. It was not attached to a GitHub release. The bytes are in the GitHub `main` branch and as
a mirrored file on the Gofile page above. No real-save or in-game test was done, because
the private fixtures are absent and no device was used.

## Download links

| Link | Direct download |
| --- | --- |
| `https://github.com/typhon-op/Pes-save-editor-android/raw/main/release/pes2018_ml_budget_editor_unsigned.apk` | Yes. This is the direct download. |
| `https://gofile.io/d/tbCNLjQy` | No. This is a public file page only. |

The Gofile mirror is a public file page. It cannot give a cold direct download link: the store
URL needs a token and a cookie from the open page. Use the GitHub raw link for a direct download.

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
