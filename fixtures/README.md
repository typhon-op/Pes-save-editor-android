# Save fixtures

## Become a Legend focus points (committed)

`app/src/test/resources/bal/focus-0.zip` and `focus-21.zip` are the two archives from the supplied
`Focus+.zip`, unmodified. They hold the same career (A. IWOBI, Arsenal FC, 8/8/2017) with 0 and 21
focus points. `BalFocusTest` always runs on them.

## PES 2017 saves (committed)

`app/src/test/resources/pes17/` holds the four archives from the supplied `P17.zip` and
`focus17.zip`, unmodified:

| File | Source | Holds |
| --- | --- | --- |
| `ml-s1.zip` | `P17.zip` → S1 | Master League, transfer 58,694,800 |
| `ml-s2.zip` | `P17.zip` → S2 | Master League, transfer 62,485,300 |
| `bal-f1.zip` | `focus17.zip` → F1 | Become a Legend, 21 points spent, 0 left |
| `bal-f2.zip` | `focus17.zip` → F2 | Become a Legend, 21 points left |

`Pes2017Test` runs on them. The PES 2017 salary cap is the word at `0x867980`; both Master League
saves read 117,725,600 there, and `Pes2017Test` writes and re-imports a salary edit on them.

## PES 2018 archive from another Android port build (committed)

`app/src/test/resources/pes18alttag/elmahwos-pes2018-saves.zip` is the supplied archive,
unmodified (SHA-256 `47885c59226b17b844a3553964677307e198236dce300f841f37f3c94749d6b7`).
It uses the `content/00000001/<package>/` layout with sibling `.title` files, and all four of
its `data.bin` files write size tag 10502 instead of 10000. `Pes2018AltTagArchiveTest` runs on it.

## Private save fixtures (not committed)

The real-save tests read user save data from `fixtures/raw/`. These files are private, are
excluded from Git, and are **not present in this checkout** — only this README is here.

## Files the tests look for

```
fixtures/raw/pes2018.zip            PES 2018 native-port backup ZIP
fixtures/raw/user/save1.zip         real save 1 of one career
fixtures/raw/user/save2.zip         real save 2
fixtures/raw/user/save3.zip         real save 3
fixtures/raw/konami/                PES 2013 Android-port KONAMI folder files (ML01.bin, ML02.bin, BL01.bin, BL02.bin, EDIT.bin, OPTION.bin, settings.dat)
```

The tests skip, rather than fail, when a file is absent. Without them, 51 tests skip:

| File | Suites |
| --- | --- |
| `pes2018.zip` | `RealSaveEditorTest` (10), `FixtureStructureTest` (13), `RealBackupFixtureTest` (3), `CareerFixtureTest` (2), `CareerSeparationTest` (3), `CareerFollowersTest` (1) |
| `user/save1.zip` … `save3.zip` | `UserSavesTest` (4) |
| `konami/` folder | `Pes13RealSaveTest` (5), `Pes13RealExportTest` (10) |

## What the budget tests expect

`UserSavesTest` checks the three words measured on the user's saves of one career:

| Save | Transfer budget | Salary shown in game |
| --- | --- | --- |
| `save1.zip` | 67,600,200 | 31,560,600 |
| `save2.zip` | 47,335,800 | 74,613,400 |
| `save3.zip` | 47,335,800 | 72,613,400 |

All three have the same salary cap word, 145,883,800. See
[`docs/SAVE_FORMAT.md`](../docs/SAVE_FORMAT.md).

## Running them

Place the files in `fixtures/raw/` and run:

```
./gradlew :app:testDebugUnitTest --tests 'com.typhon.peseditor.UserSavesTest'
```
