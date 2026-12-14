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

## Payload header

```
0x00  u32 LE  save type          10 = Master League, 11 = Become a Legend, 16 = system
0x04  u32 BE  header size        0x50
0x08  u32 BE  declared size
0x0C  u32 BE  size tag           10000
0x20  u32 LE  version marker     67, 80, 81 = PES 2018
0x30  32 B    opaque block, never rewritten by the editor
0x50  …       tables
```

The editor accepts markers 67, 80 and 81 only, and requires the header size, size tag and
declared size to be plausible before it trusts any table. A PES 2017 marker is refused.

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
0xA3E458  7 × u8  points spent in the seven training areas, 0..3 each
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

A block is trusted only when each area counter is 0..3, the pool byte is 21 and the focus byte is
0..21. The editor writes `0xA3E461` and nothing else. The accepted range is 0 to 21 (the pool seen
in both saves); no larger limit is offered because none was verified.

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

The block is trusted only when the two words before the transfer word and the five words between
the two money words (`0x86796C` – `0x86797C`) are zero, and the cap is inside 0 – 999,999,900.
All five real saves pass: L1, L2, L3 of one career and S1, S2 of another.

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

So PES 2017 uses the same arithmetic as PES 2018:

```
wages  = cap - salary the game shows now
newCap = wages + new salary you want
```

The editor writes `0x867980` only, and never writes the transfer word in the same step unless
that value changed too.

## PES 2017 Become a Legend focus points

```
0x9BCBDC  7 bytes  points spent per training area   3 3 3 3 3 3 3   |  0 0 0 0 0 0 0
0x9BCBE3  2 bytes  zero
0x9BCBE5  u8       focus points left to spend       0               |  21
0x9BCBE6  u8       focus points in the pool          21              |  21
```

Measured on the two supplied Neymar saves (F1, F2). Within ±0x100 of `0x9BCBE5` these eight
bytes are the only differences, and 7 × 3 = 21 points are spent in F1 while F2 holds the whole
pool. The pool byte reads 21 in both. The accepted range is 0 to 21, as in PES 2018.

## Edits and export

- The imported bytes are copied; only `0xA3E46C..+4` and `0xA3E47C..+4` (Master League) or
  `0xA3E461` (Become a Legend) may differ.
- Every other byte, including the `0x30` block, must stay identical; export is refused otherwise.
- The payload size may not change.
- The archive is rebuilt with every other ZIP entry byte-identical.
- The export is re-imported and both words are read back before the file is written to Downloads.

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
