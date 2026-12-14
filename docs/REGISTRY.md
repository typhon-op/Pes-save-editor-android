# Repository index

Scope: PES 2018 Xbox 360 Europe Master League budgets, Android 10+.

## Documentation

| File | Contents |
| --- | --- |
| [`README.md`](../README.md) | what the app does, budgets, safety, tests, limitations |
| [`docs/FEATURE_MATRIX.md`](FEATURE_MATRIX.md) | feature status |
| [`docs/VERIFICATION.md`](VERIFICATION.md) | executed test output and the missing fixtures |
| [`docs/SAVE_FORMAT.md`](SAVE_FORMAT.md) | header, budget block, salary arithmetic |
| [`docs/BUILD.md`](BUILD.md) | toolchain and build commands |
| [`docs/RELEASE_NOTES.md`](RELEASE_NOTES.md) | notes for build 0.1 (versionCode 9) |
| [`docs/ARTIFACTS.md`](ARTIFACTS.md) | the old unsigned APK in `release/` |
| [`fixtures/README.md`](../fixtures/README.md) | private save fixtures and how tests use them |

## Application source — `app/src/main/java/com/typhon/peseditor`

| Group | Files |
| --- | --- |
| root | `MainActivity` |
| `ui/` | `BudgetApp`, `BudgetState`, `Pes13State`, `Pes13Screen`, `EditorLayout`, `Components`, `Theme`, `ThemeStore`, `CurrencyStore`, `Pes13CurrencyStore`, `QuickFill`, `HeaderStatus`, `ValueLayout`, `UpdateChecker` |
| `save/` | `Currency`, `Pes13Currency`, `MlBudget`, `BackupImport`, `ExportCheck`, `NativeFormat`, `NativeWorkspace`, `SaveStore`, `SaveEngine`, `SnapshotStore`, `SessionStore`, `SessionCoordinator`, `FileSync`, `StoragePlan`, `StorageCleanup`, `Career*` (legacy, not used by the screen) |
| `export/` | `MediaExport`, `MediaStoreGateway`, `ExportJournal`, `ExportArchive` |
| `core/`, `pes/`, `crypto/`, `stfs/` | hashing, legacy table readers, crypto and container code |

## Tests — `app/src/test/java/com/typhon/peseditor`

Current suites: `ArchiveVerifyTest`, `BudgetRoundTripTest`, `CareerEditingTest`,
`CareerFixtureTest`, `CareerFollowersTest`, `CareerSeparationTest`, `ExportJournalDurabilityTest`,
`EditorLayoutTest`, `ExportArchiveTest`, `ExportFlowTest`, `FixtureStructureTest`,
`MediaExportTest`, `MlBudgetTest`,
`StorageCleanupTest`,
`NativeImportTest`, `PesLayoutTest`,
`RealBackupFixtureTest`, `RealSaveEditorTest`, `SavePipelineTest`, `SessionCoordinatorTest`,
`SessionRoundTripTest`, `SessionTransactionTest`, `StorageAndSnapshotTest`, `UpdateCheckerTest`,
`UserSavesTest`.

Run:

```
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon :app:testDebugUnitTest
```

228 tests run, 36 skip because the private saves are absent.

## Private inputs — not in Git

| Path | Needed for |
| --- | --- |
| `fixtures/raw/pes2018.zip` | the real-backup and career tests |
| `fixtures/raw/user/save1.zip` | the three real-save budget tests |
| `fixtures/raw/user/save2.zip` | same |
| `fixtures/raw/user/save3.zip` | same |

These are user save data. They are not committed and were not present when the current tests
ran.
