# Verification report

Everything below was produced by running the commands on this tree. Nothing here is a claim
about behaviour that was not observed.

## 2026-12-14 — export writes a real ZIP (third run)

Environment: OpenJDK 17 (Temurin, `/tmp/jdk`), Android SDK 34 (`/tmp/sdk`), Gradle 8.7 wrapper,
Linux container. No device and no emulator.

```
export JAVA_HOME=/tmp/jdk
export ANDROID_HOME=/tmp/sdk
./gradlew --no-daemon :app:testDebugUnitTest

BUILD SUCCESSFUL in 50s
```

| Suite | Tests | Failures | Skipped |
| --- | --- | --- | --- |
| **ExportArchiveTest** (new) | **12** | **0** | **0** |
| **MediaExportTest** (was 16) | **19** | **0** | **0** |
| Every other suite | 197 | 0 | 36 |
| **Total** | **228** | **0** | **36** |

What the new tests prove: an archive save keeps its own entries and is delivered byte for byte;
a bare package is wrapped in one ZIP entry with its exact bytes; the file name and folder are
`PES2017_ML_Export.zip` / `Download/PES2017` and `PES2018_ML_Export.zip` / `Download/PES2018`;
the size and SHA-256 come from the delivered bytes; a ZIP with a missing entry, changed content,
no ZIP header, no bytes or only empty entries is refused; a stored file that fails the ZIP check
is removed and reported as a failed stage; the bytes handed to the check are the bytes read back
from the provider; an interrupted export is found again by its exact name and published once it
verifies.

What was **not** observed: the app running on a device or emulator, the MediaStore write into a
real `Download/` folder, the share sheet, the Open action, and the console loading an exported
ZIP. The 36 skipped tests still need the private user saves, so no real PES 2017 or PES 2018
save was exported and re-imported in this run.

## 2026-12-13 — Become a Legend focus points (second run)

Environment: OpenJDK 17.0.21.1 (Temurin, `/tmp/jdk`), Android SDK 34 (`/tmp/sdk`), Gradle 8.7
wrapper, Linux container. No device and no emulator.

```
export JAVA_HOME=/tmp/jdk
export ANDROID_HOME=/tmp/sdk
./gradlew --no-daemon :app:testDebugUnitTest

BUILD SUCCESSFUL in 31s
```

| Suite | Tests | Failures | Skipped |
| --- | --- | --- | --- |
| **BalFocusTest** (new) | **11** | **0** | **0** |
| Every other suite from the table below, unchanged | 149 | 0 | 36 |
| **Total** | **160** | **0** | **36** |

`BalFocusTest` runs on the two real Become a Legend archives from the supplied `Focus+.zip`, now
stored at `app/src/test/resources/bal/focus-0.zip` and `focus-21.zip`:

| Test | Result |
| --- | --- |
| `both supplied saves are detected as PES 2018 Become a Legend` | PASS — type 11, marker 80, title "Become a Legend", payload 12,164,353 bytes |
| `the imported focus points read 0 and 21` | PASS — 0 and 21; area counters 21 and 0; pool byte 21 in both |
| `the focus field is one unsigned byte at the verified offset` | PASS — `0xA3E461`; within ±0x100 only the seven area counters and this byte differ |
| `a valid edit writes exactly one byte and reads back` | PASS — one changed offset, value 7 |
| `values above the verified maximum are refused` | PASS — 22 and 255 refused, 21 accepted, 16-byte buffer refused |
| `export and re-import keep the exact modified value` | PASS — 21 → 3 survives rebuild and re-import, size unchanged |
| `every other archive entry and payload byte survives the export` | PASS — only `0xA3E461` differs, `0x30` block equal, other entries byte-identical |
| `the automatic backup keeps the imported file and its value` | PASS — snapshot re-verifies by SHA-256 and still reads 0 |
| `revert returns to the imported value and undo keeps the applied one` | PASS — imported payload reads 0, re-export is byte-identical |
| `the widest budget value is never laid out where it would be truncated` | PASS — for 200..1400 dp the chosen layout always fits `999,999,900` |
| `the application display name is Pes save editor` | PASS — `values/strings.xml` holds one `app_name` with the new text |

What was **not** observed: the app on a screen, the focus-points card, the Undo button, and the
game loading an edited save. The layout test checks the width arithmetic, not pixels.

## 2026-12-13 — unit tests

Environment: OpenJDK 17.0.21 (Temurin build at `/tmp/tools/jdk-17.0.21.1+2`), Android SDK 34,
Gradle 8.7 wrapper, Linux container. No device and no emulator.

```
export JAVA_HOME=/tmp/tools/jdk-17.0.21.1+2
export ANDROID_HOME=/tmp/tools/android-sdk
./gradlew --no-daemon testDebugUnitTest

BUILD SUCCESSFUL in 2m 57s
```

| Suite | Tests | Failures | Skipped |
| --- | --- | --- | --- |
| ArchiveVerifyTest | 3 | 0 | 0 |
| **BudgetRoundTripTest** | **6** | **0** | **0** |
| CareerEditingTest | 11 | 0 | 0 |
| CareerFixtureTest | 2 | 0 | 2 |
| CareerFollowersTest | 2 | 0 | 1 |
| CareerSeparationTest | 3 | 0 | 3 |
| ExportJournalDurabilityTest | 7 | 0 | 0 |
| FixtureStructureTest | 13 | 0 | 13 |
| MediaExportTest | 16 | 0 | 0 |
| MlBudgetTest | 5 | 0 | 0 |
| NativeImportTest | 14 | 0 | 0 |
| PesLayoutTest | 4 | 0 | 0 |
| RealBackupFixtureTest | 3 | 0 | 3 |
| RealSaveEditorTest | 12 | 0 | 10 |
| SavePipelineTest | 9 | 0 | 0 |
| SessionCoordinatorTest | 7 | 0 | 0 |
| SessionRoundTripTest | 3 | 0 | 0 |
| SessionTransactionTest | 9 | 0 | 0 |
| StorageAndSnapshotTest | 7 | 0 | 0 |
| UpdateCheckerTest | 9 | 0 | 0 |
| UserSavesTest | 4 | 0 | 4 |
| **Total** | **149** | **0** | **36** |

`BudgetRoundTripTest` is new in this change. It runs on a **synthetic** save-shaped payload, not
on a user save:

| Test | Result |
| --- | --- |
| `exported budgets re-import with the exact modified values` | PASS — import → write → rebuild → re-import reads 88,123,400 / 150,000,000 |
| `editing one budget leaves the other word and every other byte alone` | PASS — changed bytes inside one word range only |
| `salary cap follows the shown salary and keeps the wage bill` | PASS — cap moves by the same amount as the shown salary |
| `unauthorized bytes and archive entries survive the export` | PASS — only budget bytes differ, other ZIP entries byte-identical, `0x30` block equal |
| `the imported payload and the stored snapshot stay unchanged` | PASS — stored archive re-verifies by SHA-256, and reopening it gives byte-identical payload and the old values |
| `a damaged budget block is refused instead of written` | PASS — `read` is null, `write` is false |

## Skipped tests and the exact missing files

36 tests skip because the private fixtures are absent. The paths the tests look for are
`fixtures/raw/…` (also `../fixtures/raw/…` and `../../fixtures/raw/…`):

| Missing file | Needed by | Tests skipped |
| --- | --- | --- |
| `fixtures/raw/pes2018.zip` | `RealSaveEditorTest`, `FixtureStructureTest`, `RealBackupFixtureTest`, `CareerFixtureTest`, `CareerSeparationTest`, `CareerFollowersTest` | 10 + 13 + 3 + 2 + 3 + 1 |
| `fixtures/raw/user/save1.zip` | `UserSavesTest` (transfer 67,600,200 / salary 31,560,600) | 4 |
| `fixtures/raw/user/save2.zip` | `UserSavesTest` (47,335,800 / 74,613,400) | (same 4) |
| `fixtures/raw/user/save3.zip` | `UserSavesTest` (47,335,800 / 72,613,400) | (same 4) |

Only `fixtures/README.md` exists under `fixtures/` on this tree. No real-save result is claimed
for this run.

## Not verified

| Item | Reason |
| --- | --- |
| The app on a device | No Android device or emulator exists in this environment |
| Import through the system file picker | Needs a device |
| Export to Downloads through MediaStore, its temp file and journal | Needs a device; the journal and export logic are unit-tested with a fake gateway |
| Reading and writing a real PES 2018 save | The private user saves are not present |
| Acceptance of an edited save by PES 2018 | Needs the game |
| The Original / Draft / Applied panels on screen | Not launched; checked by source review only |
| The SAVE CHANGES and REVERT actions | The screen was not launched; only the underlying save, session and snapshot calls are unit-tested |
