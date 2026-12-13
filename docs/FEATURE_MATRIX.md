# Feature matrix

Scope: **PES 2018, Xbox 360 Europe, Master League only**, on Android 10+.

Legend: **Verified** = an automated JVM test exercises it; **Implemented** = wired end to end but
not covered by a device test; **Unavailable** = not decoded or out of scope, so it is not offered.

## Format and import

| Feature | Status |
| --- | --- |
| Native-port backup ZIP (ZIP of `saves/<package>/data.bin`) | Verified |
| A single `data.bin` chosen directly | Verified |
| PES 2018 version markers 67, 80, 81 | Verified |
| PES 2017 refused with a reason | Verified |
| Structure probe before any table is trusted | Verified |
| PES 2018 Master League package selected automatically | Verified |
| Become a Legend and system-data packages | Recognised, not editable |
| Damaged, empty or unrelated archive reported with a reason | Verified |

## Budgets

| Feature | Status |
| --- | --- |
| Read transfer budget at `0xA3E46C` (u32 BE × 100) | Verified by unit test; real saves not present in this run |
| Read salary cap at `0xA3E47C` (u32 BE × 100) | Same |
| Edit transfer budget, range 0 – 999,999,900 | Verified |
| Edit salary budget as cap − wages | Verified |
| One budget edited without the other word | Verified |
| Unused guard words and zero words checked before a write | Verified |
| Out-of-range or impossible value refused, never clamped | Verified |
| Damaged block refused instead of written | Verified |
| Original, Draft and Applied value shown on each card | Implemented; not viewed on a device |

## Export and recovery

| Feature | Status |
| --- | --- |
| Rebuild the archive with every other entry byte-identical | Verified |
| Export re-imported and both words read back before writing | Verified |
| Byte check outside the two budget words | Verified |
| Save size must not change | Verified |
| `0x30` integrity block preserved | Verified |
| Write to Downloads through MediaStore with a temp file and journal | Implemented; needs a device |
| Recovery of an interrupted export at the next start | Implemented; needs a device |
| Session committed before in-memory state changes | Verified |
| Session restore after process death | Implemented; restore path covered by `StorageAndSnapshotTest` and `SessionTransactionTest` |
| Revert to the imported values | Implemented; the screen action is not unit-tested, but the imported payload and snapshot it returns to are |
| Immutable original snapshot, hash-checked on every use | Verified |
| Stale or cancelled action changes nothing | Verified |

## Interface

| Feature | Status |
| --- | --- |
| One screen, cards stack in portrait and sit side by side in landscape | Implemented; not viewed on a device |
| Ten colour themes, choice kept | Implemented |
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
| Currency symbol or exchange rate | The save holds no reliable currency field |
| Salary budget written directly | It is not stored; only the cap is |
| Signing or re-signing a console package | Out of scope |
