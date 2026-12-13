# PES 2018 Master League save format (native port)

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

## Edits and export

- The imported bytes are copied; only `0xA3E46C..+4` and `0xA3E47C..+4` may differ.
- Every other byte, including the `0x30` block, must stay identical; export is refused otherwise.
- The payload size may not change.
- The archive is rebuilt with every other ZIP entry byte-identical.
- The export is re-imported and both words are read back before the file is written to Downloads.

## Not used

Team names, staff records, player tables, the compressed tail, PES 2017 saves and Become a
Legend data are not read or written by this editor. The currency is not stored in the save.
