# TYphon Save Editor

An Android editor for the **Master League budgets of PES 2018 (Xbox 360, Europe)**. It reads a
save made by the PES 2018 Android native port, lets you change the transfer budget and the
salary budget, and writes a new file to Downloads. One screen, offline, no accounts.

```
Application     TYphon Save Editor (com.typhon.peseditor)
Version         0.1 (versionCode 9)
Minimum Android Android 10 / API 29
Target          API 34
Language        Kotlin + Jetpack Compose, no native code
```

## What the app does

| Action | How |
| --- | --- |
| Import | Pick a native-port backup ZIP or a single `data.bin` with the system file picker |
| Read | Finds the PES 2018 Master League package and reads both budget words |
| Edit | Transfer budget and salary budget, each shown as Original, Draft and Applied |
| Save changes | Writes the two budget words into an in-memory working copy and commits a session |
| Export | Rebuilds the archive, checks it, and writes it to Downloads through MediaStore |
| Revert | Drops the working copy and returns to the values in the imported save |
| Theme | Ten colour themes, kept across starts |

Only PES 2018 Master League saves are accepted. Version markers 67, 80 and 81 are PES 2018. A
PES 2017 save is refused with the reason. Become a Legend and system-data packages are not
edited.

## Budgets

Both values are unsigned 32-bit big-endian words in the Master League `data.bin`. The save
counts hundreds, so the displayed value is the stored word × 100.

| Field | Offset | Stored as |
| --- | --- | --- |
| Transfer budget | `0xA3E46C` | u32 BE, value ÷ 100 |
| Salary cap | `0xA3E47C` | u32 BE, value ÷ 100 |

The game does not store the Salary Budget as one number. It shows the **salary cap minus the
squad's wages**. The editor therefore asks for the salary the game shows now and the salary you
want, then writes the cap that makes the new value appear:

```
wages  = cap - salary the game shows now
newCap = wages + new salary you want
```

The app refuses a value above the current cap, a value above 999,999,900, or a salary it cannot
derive. Nothing is clamped. The word at `0xA3E47C` is only written after a change; a transfer
edit leaves it byte-identical, and the reverse.

The block is trusted only when its guard words match and its unused words are zero. A save that
does not match is read as "not recognised", and the editor refuses to write it.

Evidence for these offsets: three real saves of one career show the transfer word as
67,600,200 / 47,335,800 / 47,335,800, exactly the values the game displays, and the same cap
word 145,883,800 while the game shows three different salaries.

## Safety

- The imported bytes are stored once in `originals/<sha256>.bin`, verified by size and SHA-256 on
  every use, and never rewritten.
- Edits are made on a copy. The imported payload and the stored original are not touched.
- The session directory (`session/CURRENT`, `session/CURRENT.previous`,
  `session/generations/<n>/working.bin`) records the active session. Import, save, revert and
  export are serialised; a newer action makes an old one stale and it changes nothing.
- An export is rebuilt, re-imported and compared before it is written: both budget words must
  read back exactly, no byte outside the two words may differ, and the save size may not change.
  The 32-byte block at `0x30` is preserved untouched.
- The export goes to Downloads through MediaStore with a temp file, a journal record and a
  recovery pass at the next start.

## Tests

`./gradlew :app:testDebugUnitTest` — **149 tests, 0 failures, 36 skipped** on this tree.

- `BudgetRoundTripTest` (6, new) — synthetic save-shaped payload: export → re-import → exact
  values, one budget edited without the other, salary cap from the shown salary, every
  unauthorized byte and archive entry preserved, imported payload and stored snapshot unchanged,
  damaged block refused.
- `MlBudgetTest` (5) — offsets, scaling, the cap arithmetic and every refusal path.
- `SessionTransactionTest` (9), `SessionCoordinatorTest` (7), `ExportJournalDurabilityTest` (7),
  `MediaExportTest` (16), `UpdateCheckerTest` (9), `StorageAndSnapshotTest` (7) — durability,
  serialisation, export journal and update integrity.
- `NativeImportTest` (14), `ArchiveVerifyTest` (3), `SavePipelineTest` (9),
  `SessionRoundTripTest` (3), `PesLayoutTest` (4), `CareerEditingTest` (11) — import router,
  container, crypto and legacy table tests.

The 36 skipped tests need private user saves that are not in this repository:
`fixtures/raw/pes2018.zip` and `fixtures/raw/user/save1.zip` … `save3.zip`. Those tests include
the real-save budget checks and stay skipped. See [docs/VERIFICATION.md](docs/VERIFICATION.md).

## Build

```
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk       # platform 34, build-tools 34.0.0
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

[Build notes](docs/BUILD.md), [verification output](docs/VERIFICATION.md),
[save format](docs/SAVE_FORMAT.md), [feature matrix](docs/FEATURE_MATRIX.md),
[release notes](docs/RELEASE_NOTES.md).

## Limitations

- **No Android device or emulator was available here.** The app compiles and the unit tests pass,
  but the screen was not launched. The new Original / Draft / Applied panels were not seen
  running; they are checked by source review only.
- **No in-game test.** No edited save has been loaded by PES 2018, so in-game acceptance is not
  claimed. The `0x30` block is preserved, but whether the game validates it is unknown.
- **The real-save tests did not run.** The three user saves and the backup archive are not in
  this environment. The budget offsets are verified by the earlier analysis and by unit tests,
  not by this test run.
- **The currency is unknown.** The save holds no reliable currency field, so values are shown as
  plain numbers.
- **The release APK in `release/` predates the current source.** It was not rebuilt (not
  authorised). See [docs/ARTIFACTS.md](docs/ARTIFACTS.md).
