# Feature matrix

Scope: **PES 2017 and PES 2018, Xbox 360 Europe, Master League and Become a Legend focus
points**, on Android 10+.

Legend: **Verified** = an automated JVM test exercises it; **Implemented** = wired end to end but
not covered by a device test; **Unavailable** = not decoded or out of scope, so it is not offered.

## Format and import

| Feature | Status |
| --- | --- |
| Native-port backup ZIP (ZIP of `saves/<package>/data.bin`) | Verified |
| A single `data.bin` chosen directly | Verified |
| PES 2018 version markers 67, 80, 81 | Verified |
| PES 2017 version marker 25 | Verified |
| A save of the other game is refused with a message | Verified |
| Game switch at the top of the screen, state dropped on switch | Implemented; the screen was not run |
| Structure probe before any table is trusted | Verified |
| PES 2018 Master League package selected automatically | Verified |
| Become a Legend package selected when there is no Master League package | Verified |
| System-data packages | Recognised, not editable |
| Damaged, empty or unrelated archive reported with a reason | Verified |

## Budgets

| Feature | Status |
| --- | --- |
| Read transfer budget at `0xA3E46C` (u32 BE × 100) | Verified by unit test; real saves not present in this run |
| Read salary cap at `0xA3E47C` (u32 BE × 100) | Same |
| Edit transfer budget, range 0 – 999,999,900 | Verified |
| Edit salary budget as cap − wages | Verified on the three committed PES 2018 saves; manual inputs enabled |
| One budget edited without the other word | Verified |
| Unused guard words and zero words checked before a write | Verified |
| Out-of-range or impossible value refused, never clamped | Verified |
| Damaged block refused instead of written | Verified |
| Original, Draft and Applied value shown on each card | Implemented; not viewed on a device |
| Widest value `999,999,900` never truncated: three columns, or one row per value when the card is narrow | Layout arithmetic verified; not viewed on a device |
| Heading reads `PES 2018 · FOOTBALL LIFE` | Source only |
| Launcher name `Pes save editor` | Verified by a resource test |

## Become a Legend focus points

| Feature | Status |
| --- | --- |
| Read `0xA3E461` (u8) as 0 and 21 from the two supplied saves | Verified |
| Edit the focus points, range 0 – 21 | Verified |
| One byte written; seven area counters and pool byte untouched | Verified |
| Value above 21 refused, never clamped | Verified |
| Export and re-import read the exact modified value | Verified |
| Undo draft and revert payload | Payload path verified; the two screen actions are state resets and were not clicked |
| Automatic snapshot before the edit | Verified |
| Process-death recovery of a focus-points edit | Verified on the JVM: record fields, working copy, hashes and value check (`BalSessionTest`) |
| Undo and revert after a restore | Verified on the JVM at the record and value level; the screen buttons were not clicked |

## PES 2017

| Feature | Status |
| --- | --- |
| Transfer budget `0x867968` reads 58,694,800 and 62,485,300 | Verified on the two supplied saves |
| One word written; every other byte and archive entry kept | Verified |
| Export and re-import read the exact value | Verified |
| Focus points `0x9BCBE5`, per-area 0 – 6, allocated totals up to 42, write range 0 – 21 | Verified by `Pes2017Test`; unused > 21 read and preserved |
| One byte written; area counters and pool untouched | Verified |
| Session, backup and revert of a 2017 edit | Verified on the JVM (`Pes2017Test`) |
| Salary cap `0x867980` reads 117,725,600 from both supplied saves | Verified on the two supplied saves |
| Edit salary budget as cap − wages, range 0 – 999,999,900 | Backend verified on the two supplied saves; manual UI inputs locked because the PES 2017 shown-salary formula is not verified in committed fixtures |
| One word written; the transfer word and every other byte kept | Verified |
| Salary edit survives export and re-import | Verified |
| Damaged block refused instead of written | Verified |

## Export and recovery

| Feature | Status |
| --- | --- |
| Rebuild the archive with every other entry byte-identical | Verified |
| Export re-imported and both words read back before writing | Verified |
| Byte check outside the two budget words | Verified |
| Save size must not change | Verified |
| `0x30` integrity block preserved | Verified |
| The delivered file is a ZIP: `PES2017_ML_Export.zip` or `PES2018_ML_Export.zip` | Verified by `ExportArchiveTest` |
| The ZIP goes to `Download/PES2017/` or `Download/PES2018/` | Name and folder verified by `ExportArchiveTest`; the MediaStore write needs a device |
| The ZIP is opened and extracted again, and the edited entries compared, before writing | Verified by `ExportArchiveTest` and `MediaExportTest` |
| The stored file is read back and checked again before it is published | Verified by `MediaExportTest` |
| Staged progress: building, verifying, creating the ZIP, saving to Downloads | Implemented; the screen was not viewed |
| Success card with name, folder, size, SHA-256, Share and Open | Implemented; the screen was not viewed |
| Write to Downloads through MediaStore with a pending row and journal | Implemented; needs a device |
| Recovery of an interrupted export at the next start | Implemented; needs a device |
| Session committed before in-memory state changes | Verified |
| Session restore after process death | Implemented; restore path covered by `StorageAndSnapshotTest`, `SessionTransactionTest` and `BalSessionTest` |
| Revert to the imported values | Implemented; the screen action is not unit-tested, but the imported payload and snapshot it returns to are |
| Immutable original snapshot, hash-checked on every use | Verified |
| Stored files size shown, old originals removable | Planner and file removal verified; screen card not viewed |
| Stale or cancelled action changes nothing | Verified |

## Interface

| Feature | Status |
| --- | --- |
| One screen, cards stack in portrait and sit side by side in landscape | Implemented; not viewed on a device |
| Three football themes (Pitch Emerald default, Champions Night, Derby Crimson), choice kept per game | Implemented; not viewed on a device |
| Night-match backdrop: floodlight glow, vignette, pitch markings at about 5% opacity | Implemented; not viewed on a device |
| Compact matchday header with game badge and a save-state badge | Implemented |
| Quick-fill chips (+10M, +100M, MAX) change the draft only | Implemented; rules tested on the JVM |
| Technical notes accordion, collapsed by default | Implemented; not viewed on a device |
| Import replaces an edited save only after a confirmation | Implemented |
| Error dialog with the import reason | Implemented |
| GitHub update check, APK link only with a verified SHA-256 and size | Verified (checker logic) |
| Progress overlay while busy | Implemented |

## Deliberately not supported

| Item | Why |
| --- | --- |
| PES 2017 saves | Different version markers; refused by the probe |
| Become a Legend, career players, staff, clubs | Removed from the app; not part of this scope |
| Player attributes, contracts, statistics | No verified byte range; not offered |
| Automatic currency detection or a live exchange rate | The save holds no currency field; the user picks one of five fixed factors per game (PES 2017/2018) or one of four for PES 2013 |
| Salary budget written directly | It is not stored; only the cap is |
| Signing or re-signing a console package | Out of scope |
