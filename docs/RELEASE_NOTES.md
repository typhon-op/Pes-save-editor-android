# Release notes

## 0.1 (versionCode 9) — PES 2018 Master League budget editor

Android 10+ (API 29), one screen, offline, no accounts.

This build replaces the earlier 1.x career editor. That editor, its PES 2017 and Become a
Legend workspaces, its player and staff tables and its Followers panel are no longer part of
the app. The earlier release notes are obsolete and were removed from this file.

### What this build does

- Imports a PES 2018 Master League native-port backup ZIP, or a single `data.bin`.
- Reads the transfer budget (`0xA3E46C`) and the salary cap (`0xA3E47C`), both u32 BE × 100.
- Edits the transfer budget directly.
- Edits the salary budget through the cap: the game shows cap − wages, so the app asks for the
  salary shown now and the salary wanted, then writes the cap.
- Shows Original, Draft and Applied values for both budgets.
- Saves changes to a working copy first and commits a session, then exports to Downloads.
- Re-imports and byte-checks every export before it is written.
- Keeps an immutable hash-checked original, recovers an interrupted session, and reverts.
- Offers ten colour themes.

### Fixes in this change

- The documentation now describes only the shipped app: PES 2018 Master League, the two
  budgets, version 0.1 / versionCode 9 / minSdk 29, and the real test results.
- Dead backup restore code in `SaveStore` was removed. It had no caller; recovery uses the
  immutable snapshot store and the session store. Backup writing is unchanged.
- Six new budget tests cover export and re-import, exact values, editing one budget without the
  other, preservation of every unauthorized byte, and the imported payload and stored snapshot
  staying unchanged.
- Each budget card now shows Original, Draft and Applied values side by side.

### Tests

`./gradlew --no-daemon testDebugUnitTest` — **149 tests, 0 failures, 36 skipped.**
The 36 skipped tests need private user saves that are not in the repository.

### Not verified

- No Android device or emulator was available: the screen was not launched.
- No edited save was loaded by PES 2018.
- The real-save budget tests did not run: `fixtures/raw/pes2018.zip` and
  `fixtures/raw/user/save1.zip` … `save3.zip` are absent.
