# TYphon Save Editor

An Android editor for **PES 2017 and PES 2018 (Xbox 360, Europe)** and for the **PES 2013 Android
native port**. It reads a save made by the game's Android port, lets you change the fields that
were verified for the selected game, and writes the result to a new file or folder. A game
selector at the top of the screen chooses the editing context: PES 2017, PES 2018 or PES 2013.
One screen, offline, no accounts. The launcher shows the app as **Pes save editor**; the project
keeps its TYphon name.

```
Application     Pes save editor (com.typhon.peseditor)
Version         0.2 (versionCode 10)
Minimum Android Android 10 / API 29
Target          API 34
Language        Kotlin + Jetpack Compose, no native code
```

The status bar stays visible on every screen: the theme does not set `windowFullscreen`, the
window draws the system bar backgrounds, and the activity keeps the content between the system
bars with `WindowCompat.setDecorFitsSystemWindows(window, true)`.

## What the app does

| Action | How |
| --- | --- |
| Import | Pick a native-port backup ZIP or a single `data.bin`; for PES 2013 pick the KONAMI save folder with the folder picker |
| Read | Finds the Master League and Become a Legend packages of the selected game |
| Edit | Transfer budget, salary budget and Become a Legend focus points, each shown as Original, Draft and Applied |
| Save changes | Writes the two budget words into an in-memory working copy and commits a session |
| Export | Rebuilds the archive, checks it, and writes it to Downloads through MediaStore |
| Revert | Drops the working copy and returns to the values in the imported save |
| Theme | Ten colour themes, kept across starts |

Version markers 67, 80 and 81 are PES 2018; marker 25 is PES 2017. A save of the other game is
refused with a message that names the switch to use, so no offset is ever read with the wrong
game's meaning. System-data packages are not edited.

| Field | PES 2018 | PES 2017 |
| --- | --- | --- |
| Transfer budget | Verified | Verified |
| Salary budget | Verified (written as the salary cap) | Verified (written as the salary cap) |
| Become a Legend focus points | Verified | Verified |

## PES 2013 Android folder

PES 2013 on Android is the PC version and saves into a directory, not a ZIP:
`Documents/KONAMI/Pro Evolution Soccer 2013/save/` with `ML01.bin`, `BL01.bin`, `EDIT.bin`,
`OPTION.bin` and `settings.dat` beside it. **IMPORT FOLDER** reads the whole tree; **EXPORT
FOLDER** writes the whole tree again below a folder named after the imported one.

| Field | File | Offset | Type | Range |
| --- | --- | --- | --- | --- |
| 23 player abilities | `BL01.bin` | `0x3402` (+ every copy) | u8, bit 7 is a position flag | 1..99 |
| Player money, 1500 records | `ML01.bin` | `0x7207C4` + n × 72 | u64 LE, stored = value × 100 | 0..999,999,900 |
| Club value | `ML01.bin` | `0x1B7904` | i64 LE, stored units | 0..10^15 |

The first card of the folder workspace lists every imported file with its size and SHA-256, and
the export card shows the re-import check. Focus points, contracts, wages and growth type are
not offered: the supplied files do not prove their offsets.

[docs/PES2013.md](docs/PES2013.md) has the container format, the crypto and the evidence.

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

### PES 2017

| Field | Offset | Stored as |
| --- | --- | --- |
| Transfer budget | `0x867968` | u32 BE, value ÷ 100 |
| Salary cap | `0x867980` | u32 BE, value ÷ 100 |
| Focus points left | `0x9BCBE5` | u8, 0 to 21 |
| Focus points in the pool | `0x9BCBE6` | u8, 21 in both saves |

Evidence: two Master League saves (S1, S2) hold 586,948 and 624,853 at `0x867968`, which are
58,694,800 and 62,485,300, the two Transfer Budget values in the supplied screenshots. The word
rose by 3,790,500 after the reported sale of DANI ROMERA. Two Become a Legend saves (F1, F2) hold
0 and 21 focus points at `0x9BCBE5`, with 21 points spent in seven areas of three in F1 and none
in F2; the pool byte reads 21 in both.

The PES 2017 salary cap is `0x867980`, the same shape as PES 2018: the game shows the cap minus
the squad's wages, and it computes the wage bill at load. Five real saves of two careers show the
cap at 117,725,600 (S1, S2) and 7,076,000 / 7,244,600 (L1, L3). In L3 the board added 168,600 to
the Salary Budget, and that one word moved by exactly 1,686 units in the whole 11.6 MB payload.
Signing a youth player lowered the shown budget by his salary and moved no total, so no wage bill
is stored. The editor asks for the value the game shows now, exactly as for PES 2018. See
[docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md).

## Become a Legend focus points

The focus points the game shows as left to spend are one unsigned byte in the Become a Legend
`data.bin`. Measured on the two real saves supplied for this change (the same career, A. IWOBI at
Arsenal FC, 8/8/2017):

| Offset | Type | Meaning | Save with 0 points | Save with 21 points |
| --- | --- | --- | --- | --- |
| `0xA3E458` + 0..6 | 7 × u8 | points spent in each training area | 3 3 3 3 3 3 3 | 0 0 0 0 0 0 0 |
| `0xA3E461` | u8 | focus points left to spend | 0 | 21 |
| `0xA3E462` | u8 | focus points in the pool | 21 | 21 |

The offset is relative to the extracted payload, not to the ZIP. Over the whole ±0x100 window
around `0xA3E461` these counters and this byte are the only differences between the two saves, and
7 × 3 = 21 matches the spent total. The editor writes `0xA3E461` only; the seven area counters, the
pool byte and every other byte are left as they are. The accepted range is 0 to 21, the pool seen
in both saves; a larger value is refused rather than guessed.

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
- The export goes to Downloads through MediaStore with a pending row, a journal record and a
  recovery pass at the next start.
- **Export SAVE** builds the edited save, verifies it, puts it in a ZIP and writes
  `PES2017_ML_Export.zip` to `Download/PES2017/` or `PES2018_ML_Export.zip` to
  `Download/PES2018/`. The ZIP is opened and extracted again from the bytes that were stored
  before any success is shown. The screen then shows the name, the folder, the size and the
  SHA-256, with **Share** and **Open**. The screen was not viewed on a device.
- The **Stored files** card shows the private space in use. **Free up space** removes old
  original copies and orphan session files. The active save and the newest original are always
  kept, so an export can still be re-checked. Unit tests cover the cleanup planner and the file
  removal; the screen card was not viewed on a device.

## Tests

`./gradlew :app:testDebugUnitTest` — **228 tests, 0 failures, 36 skipped** on this tree.

- `BalFocusTest` (11, new) — the two real Become a Legend saves in
  `app/src/test/resources/bal/`: detection, focus points read as 0 and 21, one-byte write, export
  and re-import, every other byte preserved, snapshot intact, revert, out-of-range refusal, the
  widest budget value fits its cell, and the app name.
- `BudgetRoundTripTest` (6) — synthetic save-shaped payload: export → re-import → exact
  values, one budget edited without the other, salary cap from the shown salary, every
  unauthorized byte and archive entry preserved, imported payload and stored snapshot unchanged,
  damaged block refused.
- `MlBudgetTest` (5) — offsets, scaling, the cap arithmetic and every refusal path.
- `ExportArchiveTest` (12, new) — the ZIP the user receives: the per-game name and folder, an
  archive save delivered unchanged, a bare package wrapped with its exact bytes, size and
  SHA-256, and refusal of a missing entry, changed content, a non-ZIP or an empty file.
- `StorageCleanupTest` (9) — the cleanup plan keeps the active and the newest original,
  removes older copies, never touches a name that is not a hash, ignores a repeated id, and
  the session prune removes only orphan generations and temporary files.
- `SessionTransactionTest` (9), `SessionCoordinatorTest` (7), `ExportJournalDurabilityTest` (7),
  `MediaExportTest` (19), `UpdateCheckerTest` (9), `StorageAndSnapshotTest` (7) — durability,
  serialisation, export journal, the stored-archive check and update integrity.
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
  but the screen was not launched. The value cards, the focus points card and the new name were
  not seen running; they are checked by source review, by the layout arithmetic and by the
  resource test only.
- **No in-game test.** No edited save has been loaded by PES 2018, so in-game acceptance is not
  claimed. The `0x30` block is preserved, but whether the game validates it is unknown. For the
  focus points this also means that the game may recompute the byte from the seven training-area
  counters; that was not observed.
- **The Master League real-save tests did not run.** The three user saves and the backup archive
  are not in this environment. The budget offsets are verified by the earlier analysis and by unit
  tests, not by this test run. The two Become a Legend saves *are* in the repository and their
  tests do run.
- **A Become a Legend edit is memory-only.** The session record that survives a process death is
  written for Master League saves only, so a half-finished focus-points edit is lost if Android
  kills the app. The automatic snapshot of the imported file is still written.
- **The currency is unknown.** The save holds no reliable currency field, so values are shown as
  plain numbers.
- **The release APK in `release/` predates the current source.** It was not rebuilt (not
  authorised). See [docs/ARTIFACTS.md](docs/ARTIFACTS.md).
