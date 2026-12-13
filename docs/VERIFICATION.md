# Verification report

Everything below was produced by running the commands on this tree. Nothing here is a claim
about behaviour that was not observed.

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
