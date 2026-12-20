# PES 2018 career save format (native port)

This describes only what the editor uses. Measurements come from the PES 2018 Android native
port's `data.bin`, as analysed for this project. Offsets that are not used are not described.

## Container

A backup made by the port's *Back up saves* feature is a ZIP:

```
saves/profiles.txt
saves/<PACKAGE>/.xcontent     308-byte XCONTENT_DATA record
saves/<PACKAGE>/data.inf      title and description text
saves/<PACKAGE>/data.png      thumbnail
saves/<PACKAGE>/data.bin      the save payload
```

Packages seen: `ML00000000` (Master League), `BL00000000` (Become a Legend) and
`SYSTEM00000000` (settings). A single `data.bin` can also be opened directly.

Another PES 2018 Android port build writes the same package folders under
`content/00000001/<PACKAGE>/` and adds a sibling `<PACKAGE>.title` file (UTF-16BE display
name). That layout is supported: it was already used by the `Two saves .zip` → `Pes 2018.zip`
archive, and `SaveImporter` recognises every payload by its header, never by its path.

## Payload header

```
0x00  u32 LE  save type          10 = Master League, 11 = Become a Legend, 16 = system
0x04  u32 BE  header size        0x50
0x08  u32 BE  declared size
0x0C  u32 BE  size tag           10000 (supported port) or 10502 (second PES 2018 port)
0x20  u32 LE  version marker     67, 80, 81 = PES 2018
0x30  32 B    opaque block, never rewritten by the editor
0x50  …       tables
```

The editor accepts markers 67, 80 and 81 only, and requires the header size, size tag and
declared size to be plausible before it trusts any table. A PES 2017 marker is refused.

The supplied `elmahwos-pes2018-saves.zip` archive (layout `content/00000001/<PACKAGE>/`,
package titles in Portuguese, no `profiles.txt` or `.xcontent`) comes from another PES 2018
Android port build. All four of its `data.bin` files write size tag **10502** (`0x2906`)
instead of 10000; every other header field matches: header size `0x50`, Master League
declared size `0xF52320`, version markers 80 (Master League) and 67 (SYSTEM). Its
`ML00000000/data.bin` holds 566 team records at `0x50`, 601 staff records at `0xC0890`, and
the budget block below with equal guard words 94/94: transfer 570,946 (57,094,600) and cap
1,264,107 (126,410,700). The editor therefore accepts size tags 10000 and 10502 only; any
other value is still rejected. `Pes2018AltTagArchiveTest` covers this archive.

## Budget block

Master League money sits in one block. Both words are unsigned 32-bit big-endian and count
hundreds:

```
0xA3E464  u32 BE  guard word A    equals guard word B, in 1..4000
0xA3E468  u32 BE  guard word B
0xA3E46C  u32 BE  transfer budget / 100
0xA3E470  u32 BE  zero
0xA3E474  u32 BE  zero
0xA3E478  u32 BE  zero
0xA3E47C  u32 BE  salary cap / 100
0xA3E480  u32 BE  zero
0xA3E484  u32 BE  zero
0xA3E488  u32 BE  zero
```

A block is trusted only when the guard words are equal and in range, every listed zero word is
zero, and both values are within 0 – 9,999,999 stored units (that is 999,999,900 displayed).
Otherwise the editor reports that the budget block was not recognised and writes nothing.

Observed on three real saves of one career:

| Save | Transfer word × 100 | Cap word × 100 | Salary the game shows |
| --- | --- | --- | --- |
| save1 | 67,600,200 | 145,883,800 | 31,560,600 |
| save2 | 47,335,800 | 145,883,800 | 74,613,400 |
| save3 | 47,335,800 | 145,883,800 | 72,613,400 |

Observed on the two careers of the additional `Two saves .zip` → `Pes 2018.zip` archive
(`content/00000001/ML00000000` and `ML00000001`):

| Career | Guard words at `0xA3E464` / `0xA3E468` | Transfer word × 100 | Cap word × 100 |
| --- | --- | --- | --- |
| `ML00000000` (first) | 94 / 94 | 199,461,900 | 276,584,000 |
| `ML00000001` (second) | 94 / 94 | 55,085,400 | 124,473,200 |

Both careers pass the existing PES 2018 trust rule. The words before the guard words are not
required to be zero, so the PES 2017 zero-prefix bug does not exist here. The six gap words are
zero in both careers, and the guard words are not zero: they are equal and in 1..4000.

The transfer word equals the in-game Transfer Budget. The cap word stays the same while the
shown salary changes, which is the evidence that the game computes the Salary Budget as
**cap minus the squad's wages**.

## Salary arithmetic

```
wages  = cap - salary shown now
newCap = wages + salary wanted
```

The app asks for both displayed salaries, computes `newCap`, and writes it. It refuses a
"shown now" value above the cap and any result outside 0 – 999,999,900. Wages are not stored as
one number, so nothing else is written.

## Become a Legend focus block

Focus points sit at `0xA3E461` in the Become a Legend `data.bin`. The word order does not apply:
the field is one unsigned byte.

```
0xA3E458  7 × u8  points spent in the seven training areas, 0..6 each
0xA3E45F  2 × u8  zero
0xA3E461  u8      focus points left to spend, 0..21
0xA3E462  u8      focus points in the pool, 21 in both verified saves
```

Measured on the two supplied saves of one career (A. IWOBI, Arsenal FC, 8/8/2017):

| Save | Area counters | Points left `0xA3E461` | Pool `0xA3E462` |
| --- | --- | --- | --- |
| `focus-0.zip` | 3 3 3 3 3 3 3 | 0 | 21 |
| `focus-21.zip` | 0 0 0 0 0 0 0 | 21 | 21 |

Two independent facts support the reading: 7 × 3 = 21 points spent in the first save, and the byte
at `0xA3E461` is exactly the value the user reported for each save (0 and 21). Within ±0x100 of the
offset no other byte differs, and the 1.4 MB that follows the block is identical in both files.
The offset is relative to the extracted `data.bin`, not to the ZIP.

A block is trusted only when each area counter is 0..6, the two bytes before the focus byte are
zero, the pool byte is at least the points already spent, and focus + spent fits one unsigned byte.
The per-area limit is 6 (the game's `BAL_TRAINING` range), so allocated totals up to 42
(7 × 6) are read, edited and exported; 21, 22, 40, 41 and 42 are covered by tests. The editor
writes only `0xA3E461`, from 0 to 21. A stored unused value above 21 is read and preserved, but a
write above 21 is refused. The pool byte `0xA3E462` is raised only when the points left plus the
points already spent no longer fit. The block therefore always satisfies
`focus + spent = pool` when written. No area counter is written.

The 32-byte block at `0x30` differs between the two saves. It is not the SHA-256, SHA-1 or MD5 of
the payload for any range tried here, so it is left exactly as imported, like the Master League
editor does.

## PES 2017 Master League

```
0x867968  u32 BE  transfer budget / 100
0x867980  u32 BE  salary cap / 100
```

Measured on the two supplied saves of one career (S1, S2): the transfer word holds 586,948 and
624,853, which are 58,694,800 and 62,485,300, the Transfer Budget shown in the two screenshots.
The sale of DANI ROMERA added 3,790,500 to it. The cap word holds 1,177,256 (117,725,600) in
both saves, which is the salary allowance behind the shown Salary Budget.

The block is trusted only when the five words between the two money words (`0x86796C` –
`0x86797C`) are zero, the transfer word is inside 1 – 9,999,999 and the cap is inside 0 –
9,999,999 (both counted in hundreds, so 0 – 999,999,900 shown). The words before the transfer
word are **not** checked: they belong to the preceding record. In the supplied first career
(`saves/ML00000000/data.bin`) the word at `0x867960` is `0x0004F7F2`, while the second career
(`saves/ML00000001/data.bin`) has zero there. The old rule required both words before the
transfer word to be zero and therefore rejected the first and third career saves, which hid
their Transfer Budget and Salary Budget.

### How the cap was proven

The third save of the second career (L3) comes straight from L2: `L3/saves/ML00000000.bak` is
byte-identical to L2's live `data.bin`. The board gave a special bonus, and the game reported
Transfer Budget +71,300 and Salary Budget +168,600 while no player joined or left. In the whole
11.6 MB payload exactly one word moved by 713 units (0x867968, the transfer word) and exactly one
word moved by 1,686 units (0x867980). The two amounts are those bonuses divided by 100.

| Save | Cap word × 100 | Salary Budget shown | Implied wage bill |
| --- | --- | --- | --- |
| L1 | 7,076,000 | 461,000 | 6,615,000 |
| L2 | 7,076,000 | 329,000 | 6,747,000 |
| L3 | 7,244,600 | 497,600 | 6,747,000 |
| S1 | 117,725,600 | 10,788,800 | 106,936,800 |
| S2 | 117,725,600 | 11,369,300 | 106,356,300 |

In L3 the implied wage bill is exactly the "Annual Salary" line of the game's club account
screen. The wage bill moves with the squad and is never stored: signing UZALHIN in L2 lowered the
shown budget by his salary of 132,000 and changed only his contract record (`0x963BB0`, u32 BE,
salary ÷ 100, at contract record +0x2C). No word anywhere moved by 132,000 or by 1,320.

The PES 2017 cap word `0x867980` uses the same shown-salary formula as PES 2018:
`Current Salary Budget = Salary Cap − Annual Salary` (player wages). The two main Arsenal saves in
the supplied ZIP confirm the cap words 241,806,000 and 244,075,600 with Arsenal player wages of
66,236,500. The backup save metadata names FC Barcelona (club 108); its cap is 7,076,000 and its
player wages are 6,477,000, which gives a positive shown budget of 599,000. Manual salary editing
is enabled for normal positive-budget PES 2017 saves and works for any managed club; negative
current budgets are refused and never clamped to zero. The editor asks for the current
in-game Salary Budget, writes only the cap word, and keeps the wage bill unchanged.

## PES 2017 Become a Legend focus points

```
0x9BCBDC  7 bytes  points spent per training area   0..6 each (0..42 total)
0x9BCBE3  2 bytes  zero
0x9BCBE5  u8       focus points left to spend       0               |  21
0x9BCBE6  u8       focus points in the pool          21              |  21
```

Measured on the two supplied Neymar saves (F1, F2). Within ±0x100 of `0x9BCBE5` these eight
bytes are the only differences, and 7 × 3 = 21 points are spent in F1 while F2 holds the whole
pool. The pool byte reads 21 in both. The same verified rules apply as in PES 2018: per-area maximum 6,
allocated totals up to 42 read and preserve, unused points written only from 0 to 21, a stored
unused value above 21 read and preserved, and a write above 21 refused.

## Currency

PES 2013 is a separate game with separate rules (EUR/USD/GBP 1.0x, JPY 100.0x); see
[`PES2013.md`](PES2013.md). The rest of this section is PES 2017 and PES 2018 only.

The save stores no currency field, in either game. The editor keeps the raw word, the "save
units" (`word × 100`, the Euro reference) and the displayed value separate, and applies a fixed
factor to the display only. Every factor is a ratio of whole numbers, so no floating point is
used:

```
displayed = euroReference × numerator / denominator     (must be exact)
units     = displayed × denominator / numerator        (must be exact, never rounded)
word      = units / 100                                 (only a whole word can be written)
```

| Currency | Symbol | Factor | Evidence |
| --- | --- | --- | --- |
| Euro | € | 1.0x | PES 2017 saves show exactly the word × 100: 58,694,800 and 62,485,300. |
| US Dollar | $ | 1.0x | Fixed factor from the specification; not yet seen in a game display. |
| British Pound | £ | 0.7x | The supplied PES 2018 save holds 8,000,000 at `0xA3E46C` (800,000,000 units) and the game showed 560,000,000, which is 800,000,000 × 0.7 exactly. |
| Brazilian Real | R$ | 4.0x | Fixed factor from the specification; not yet seen in a game display. |
| Japanese Yen | ¥ | 130.0x | Fixed factor from the specification; not yet seen in a game display. |
| Unknown | | 1 | Shown as "Unknown currency"; nothing is claimed or converted. |

The factor is the game's own display rule, not a live exchange rate. The same factor applies to
the transfer budget, the salary cap, the salary budget and the implied wage bill. The stored
words never change when the currency changes; only an edit changes them.

### How the currency is chosen

Each real PES 2017 and PES 2018 payload was searched for the five codes, the symbols and the
names "Euro", "Pound", "Dollar" and "Yen", in ASCII and in UTF-16. The only matches are a
player named SEIGNEUR, the competition "UEFA Europa League" and random bytes. The game takes
the currency from the console's settings, and the save does not record it. So the editor does
not claim a detection:

- **No stored choice:** Euro is shown, marked "default · the save gives no currency evidence".
- **A user choice:** stored per game (`currency_code_pes2017`, `currency_code_pes2018`) and
  marked "selected by you". It survives an app restart and never changes the other game.
- **A detected currency:** only if a save ever proves one; it is labelled "detected in the
  save" and is not stored, so it cannot later be reported as a user choice.

A value the save cannot hold exactly is refused, never rounded: the currency must convert it to
a whole number of save units, and that number must be a whole word (a multiple of 100). For GBP,
for example, 700 pounds are 1,000 units and can be written; 7 pounds are 10 units and cannot.

### Display check on the supplied save

The supplied PES 2018 save shows why the old display was 800,000,000: the editor multiplied the
word by 100 and stopped there. With GBP selected it reads 560,000,000, and an edit that asks for
560,000,000 writes 8,000,000 back to `0xA3E46C`, byte for byte the value the save held. In PES
2017, the same pound factor shows 58,694,800 as 41,086,360 and reads it back to the same word.

### Salary budget with a currency

`cap`, the salary the game shows and the new salary are all converted to save units before the
wage arithmetic runs, and the result is converted back for display:

```
currentUnits = units(currentShown)
newUnits     = units(newShown)
newCapUnits  = (cap − currentUnits) + newUnits
```

A value the game cannot show exactly (for GBP, anything that is not a multiple of 7) is
refused, never rounded.

## Edits and export

- The imported bytes are copied; only `0xA3E46C..+4` and `0xA3E47C..+4` (Master League) or
  `0xA3E461` and, when the pool must grow, `0xA3E462` (Become a Legend) may differ.
- Every other byte, including the `0x30` block, must stay identical; export is refused otherwise.
- The payload size may not change.
- The archive is rebuilt with every other ZIP entry byte-identical.
- The export is re-imported and both words are read back before the file is offered.
- The user picks the destination folder with Android's Storage Access Framework. Nothing is
  written to a fixed Downloads folder.
- If the chosen folder already holds the same file name, the app asks: **Overwrite** or
  **Rename**. A rename adds a counter before the extension (`PES2018_ML_Export_1.zip`), never
  after it, so `.zip` stays last and the console still accepts the file.
- The written file is read back and hashed, and its ZIP entries are compared with the rebuilt
  save before the export is reported. The success text is exactly "ZIP file ready".

## Stored session

The editor keeps the active edit in its private storage, so it survives a process death:

```
session/CURRENT                            commit record, schema 3
session/CURRENT.previous                   the previous committed record
session/generations/<n>/working.bin        Master League working copy
session/generations/<n>/focus-working.bin  Become a Legend working copy
```

One record describes both packages: the imported source hash and size, the Master League path,
transfer and salary cap, the Become a Legend path, the imported focus points, the applied focus
points, and the SHA-256 of each working copy. A new record is written and read back before
`CURRENT` names it, and `CURRENT` is replaced by an atomic rename. A record with a missing,
wrong-size or wrong-hash working copy is not used. On restore the Become a Legend copy must also
read back the exact applied focus points at `0xA3E461`; otherwise the imported value is shown and
nothing is applied. Schema 2 records (Master League only) still load. The immutable original
snapshot is never rewritten, so revert and undo work after a restore.

## Not used

Team names, staff records, player tables, the compressed tail, PES 2017 saves and every other
Become a Legend field are not read or written by this editor. The currency is not stored in the
save.
