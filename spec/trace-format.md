# The trace formats `kvtrace 1` and `kvtrace 2`

    spec 1.0.0

A trace is the only thing that passes from a generator to the engine. This chapter defines its
bytes: normative for every writer and every parser. The
requirements are numbered `REQ-T-n`. There are two versions: `kvtrace 1` (§1–§7) and `kvtrace 2`
(§8), which adds one column, the sampled reach of a row.

## 1. File layout

**REQ-T-1 (encoding).** A trace file (`kvtrace 1` or `kvtrace 2`) MUST be UTF-8 containing only ASCII bytes (0x0A, 0x20,
0x21–0x7E), MUST use LF line endings (0x0A), MUST end with a final LF, and MUST NOT contain a CR
(0x0D), a byte-order mark, a blank line, a comment or a trailing space on any line.

**REQ-T-2 (first line).** Line 1 MUST be exactly `kvtrace 1` or exactly `kvtrace 2` (eleven
bytes either way, no version suffix); the line selects the version of the file and nothing else
in the file may select it. `kvtrace 2` differs from `kvtrace 1` only in the deltas of §8
(REQ-T-19…REQ-T-22).

**REQ-T-3 (block order).** The file MUST consist of, in this order: line 1; the metadata block
(one `key=value` per line); the column header line; the data block of `devices × duration` rows.
Nothing else.

```
kvtrace 1
<metadata: one key=value per line, ASCII-ascending key order>
t,id,x_cm,y_cm
<data: devices × duration rows>
```

## 2. Metadata block

**REQ-T-4 (metadata).** Each metadata line MUST be `key=value` with no space around `=`. Keys MUST
be unique and MUST appear in ASCII byte order. All nine required keys MUST be present; only the
three optional keys are allowed beside them (and, in `kvtrace 2`, the key `reach_model`, REQ-T-21);
any other key, a duplicate key, or keys out of order is an error (E03). The resulting canonical
key order is

```
area, config_sha256, devices, dt, duration, generator, generator_version, params,
[pool_sha256], [reach_model], [rng], seed, [source]
```

(`dt` precedes `duration` because `t` < `u`; the optional keys fall in the same ASCII order.
`reach_model` is required in `kvtrace 2` and MUST NOT appear in `kvtrace 1`.)

| Key | Req. | Grammar | Meaning |
|---|---|---|---|
| `area` | yes | `^[1-9][0-9]{0,7}x[1-9][0-9]{0,7}$`, each side ≤ 21 474 836 | simulation area `WxL`, **metres** |
| `config_sha256` | yes | `[0-9a-f]{64}` | SHA-256 (lower-case hex) of the canonical generator config (§5) |
| `devices` | yes | `0` or `[1-9][0-9]{0,8}` | `N`, number of devices; ids are `0…N−1` |
| `dt` | yes | `1` | seconds per step; only 1 |
| `duration` | yes | `0` or `[1-9][0-9]{0,8}` | `T`, number of steps = rows per device |
| `generator` | yes | `[A-Za-z0-9._-]{1,64}` | `RandomWaypoint`, `RandomDirection`, `Enterprise`, `GaussMarkov`, `Boundless`, `SmoothRandom`, `IKTM`, `bonnmotion`, `one`, `real`, `hand` |
| `generator_version` | yes | `[A-Za-z0-9._+-]{1,32}` | the generator's **own** version, independent of the code version: `2.1.0` (RandomWaypoint), `2.2.0` for the five Kotlin generators that call `sin`/`cos` (RandomDirection, Enterprise, Boundless, GaussMarkov, SmoothRandom; OI-12), `1.2` (IKTM), `3.0.1` (BonnMotion), `1.6.0` (the ONE), `1.0` (real) |
| `params` | yes | see REQ-T-5; may be empty | the generator's parameters, canonical string |
| `seed` | yes | optional `-`, then `0` or `[1-9][0-9]*`; or `none` | RNG seed in decimal; `none` when not applicable (converters, hand-made traces) |
| `pool_sha256` | no | `[0-9a-f]{64}` | SHA-256 of the input trace pool (IKTM) |
| `rng` | no | `[A-Za-z0-9._+-]{1,32}` | RNG identity: `xoshiro256starstar-1.0` for every generator of this spec (`prng.md` REQ-P-3) |
| `source` | no | `[A-Za-z0-9._:+/-]{1,64}` | provenance of a converter input, e.g. `bonnmotion-3.0.1`, `the-one-c973bfb`; for IKTM the Python version and the C library (libm) version of the worker image, e.g. `CPython-3.12.4+glibc-2.36` (`prng.md` REQ-P-9) |
| `reach_model` | `kvtrace 2` only | `[A-Za-z0-9._+-]{1,32}` | the sampled range model that produced `reach_cm`: `QuasiUnitDisk`, `LogDistance`, `Fading` or `Industrial24` (REQ-T-21) |

**REQ-T-5 (`params` grammar).** `params` MUST be either empty or `token(";"token)*`, where
`token = key "=" value`, keys and values are non-empty and drawn from printable ASCII except `;`
and `=`, spaces are not allowed, keys match `[A-Za-z][A-Za-z0-9_]*` and are unique, and the tokens
are in ASCII byte order of key. For a **generator** trace (a generator configured by a line of
REQ-T-10) `params` is the merge of the three CSV fields `minSpeed`, `maxSpeed`, `waitTime` and the
tokens of the generator line's 13th column (`modelParams`), sorted by key and joined with `;`,
with no trailing `;`. A key that occurs twice after the merge is an error (E05). Values are the
literal field or token text, never a reformatted number.
Example: `maxSpeed=15;minSpeed=5;waitTime=0`.

The merge is not applied when `generator` is `hand`: a hand-made trace (the pseudo-line of
REQ-T-11, `mobility=hand`) has `params` empty whatever its three CSV fields hold, and the
`params` column of the REQ-T-11 table (the empty string) is the value of that line.

The merge is not applied to a **converter** trace either (`generator` = `bonnmotion`, `one` or
`real`): a converter has no CSV generator line — its canonical config line is constructed
(REQ-T-11) — and its `params` is the string its chapter's §4 fixes, not the merge of the
constructed `modelParams` column. (For `bonnmotion` and `one` that string is the column without
`source_sha256`; for `real` it is the column itself.) Those strings satisfy the grammar of this
requirement: unique keys, ASCII key order.

**REQ-T-6 (column header).** The line after the metadata block MUST be exactly `t,id,x_cm,y_cm`
for `kvtrace 1`, and exactly `t,id,x_cm,y_cm,reach_cm` for `kvtrace 2` (REQ-T-20).

## 3. Data block

**REQ-T-7 (rows).** After the column header there MUST be exactly `N·T` rows. Each row MUST be
four canonical decimal integers (`0` or `[1-9][0-9]*`: no sign, no leading zero, no space)
separated by `,` (five in `kvtrace 2`: the fifth is `reach_cm`, REQ-T-20). Rows MUST be ordered by `t` ascending and, within a time, by `id` ascending.
There MUST NOT be a row at `t = 0`: a trace records the states after the moves, so row `t`
(`t = 1…T`) is the state after the `t`-th move. For each `t = 1…T` the rows MUST be exactly
`id = 0…N−1`, each once. Ranges: `0 ≤ x_cm ≤ 100·W` and `0 ≤ y_cm ≤ 100·L`; the far edges `100·W`
and `100·L` are legal. `t` is the step number in seconds (`dt = 1`).

**REQ-T-8 (empty traces).** If `devices = 0` or `duration = 0`, the data block is empty (the
column header is the last line) and REQ-T-7's row checks are satisfied vacuously. Such a trace is
valid and yields zero coverage (see `engine.md` DEF-8).

**REQ-T-9 (quantisation; generator side).** A generator MUST convert a binary64 position `x` in
metres (`0 ≤ x ≤ 21 474 836`) to integer centimetres by

```
toCm(x) = 100·⌊x⌋ + min(99, ⌊100·(x − ⌊x⌋)⌋)          computed in IEEE 754 double, then exact integers
```

and the engine's **anchor** of a stored position is `(x_cm div 100, y_cm div 100)` with integer
division (floor, since `x_cm ≥ 0`). The anchor of a quantised position is exactly `⌊x⌋`
(`engine.md` lemma L-1), so the cell mapping reproduces the anchor `position.x.toInt()`.
The two-step form (not `⌊100x⌋`) and the clamp to 99 are required because `100·(x − ⌊x⌋)` can round
up to exactly 100.0. Test vectors: `toCm(0.0)=0`, `toCm(0.999)=99`, `toCm(1.0)=100`,
`toCm(9.999)=999`, `toCm(12.345678)=1234`, `toCm(4999.999999)=499999`; `toCm(1.5)=150`,
`toCm(2.0)=200`, `toCm(W)=100·W`. The domain `0 ≤ x ≤ 21 474 836` is a precondition of `toCm`:
it is defined only there, a generator MUST keep every call inside it, and the Kotlin
`KvTrace.toCm` throws `IllegalArgumentException` outside it.

## 4. Canonical generator config, `config_sha256` and `params`

**REQ-T-10 (config line).** A generator is configured by **one line of the
`simulation_configs.csv` grammar**: 12 or 13 comma-separated fields (fields trimmed). Columns:
`carCount, areaX, areaY, duration, radius, mobility, minSpeed, maxSpeed, waitTime, seed, history,
logFile [, modelParams]`. In a generator line, `radius`, `history` and `logFile` are validated
(by the `SimulationConfig` rules) but not used: they belong to the engine run.

**REQ-T-11 (canonical config text).** The input of `config_sha256` MUST be the UTF-8 bytes of
these eleven lines, each ending `\n`, keys in ASCII order, values the literal trimmed CSV fields:

```
koverage-generator-config v1
areaX=<area.x>
areaY=<area.y>
carCount=<carCount>
duration=<duration>
maxSpeed=<maxSpeed>
minSpeed=<minSpeed>
mobility=<mobility>
modelParams=<column 13, or empty>
seed=<seed>
waitTime=<waitTime>
```

`config_sha256` = lower-case hex SHA-256 of those bytes. A hand-made trace uses the pseudo-line
`carCount,areaX,areaY,duration,radius,mobility,minSpeed,maxSpeed,waitTime,seed,history,` with
`mobility=hand` and `seed=none` (the golden trace of `conformance.md` §2 is the example).

Test vectors (recomputed):

| Line | `config_sha256` | `params` |
|---|---|---|
| `1,10,10,2,0,hand,0,0,0,none,-1,` | `427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b` | `` (empty) |
| `5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,` | `eef5f10b76c47af4d6bd540ddfc0ab505649132a2075c352374278635f284431` | `maxSpeed=15;minSpeed=5;waitTime=0` |
| `6,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,` | `fcc7b0f3868804229682c4aa88baae0799148f7eae4a13a15168987d4a8ef1d5` | `maxSpeed=15;minSpeed=5;waitTime=0` |
| `5,5000,5000,600,50,GaussMarkov,5,15,0,42,-1,,alpha=0.75;meanSpeed=10;velocityStdDev=2` | `2423948af21ea504632c9b4588207d5483074a6124d3985708a2110de9e6c6e8` | `alpha=0.75;maxSpeed=15;meanSpeed=10;minSpeed=5;velocityStdDev=2;waitTime=0` |
| `5,5000,5000,600,50,SmoothRandom,5,15,0,42,-1,,prefSpeeds=5:0.25\|10:0.25\|15:0.25;maxAccel=1;minAccel=-1;speedChangeRate=0.016666666666666666;directionChangeRate=0.016666666666666666;curveTimeMin=2;curveTimeMax=10` | `8ec176c6b73a7b090315e8cce6506d5a3b45651f766b4b1beacb1e9f7d5abbcd` | `curveTimeMax=10;curveTimeMin=2;directionChangeRate=0.016666666666666666;maxAccel=1;maxSpeed=15;minAccel=-1;minSpeed=5;prefSpeeds=5:0.25\|10:0.25\|15:0.25;speedChangeRate=0.016666666666666666;waitTime=0` |

**REQ-T-12 (metadata is bytes).** Every metadata value is part of the trace bytes: a change of
`generator_version` or of any metadata value changes the trace's SHA-256. The committed traces
record the metadata and the hash they were generated with and MUST be regenerated whenever a
metadata value changes.

## 5. Variants

**REQ-T-13 (gzip).** A `.kvt.gz` file is an RFC 1952 gzip of a canonical `.kvt`. It is a storage
form only: **the engine reads uncompressed traces only**; the caller decompresses first
(`gzip -dc x.kvt.gz > x.kvt`). `trace_sha256` in the outputs is always the SHA-256 of the
uncompressed canonical text.

**REQ-T-14 (binary archival form `kvb1`; `kvtrace 1` only).** The optional binary form of a
`kvtrace 1` text is little-endian: magic
`KVB1`; a `u32` length `M`; the `M` metadata bytes (the metadata lines of §2, then the column
header and LF); then exactly `N·T` records of 8 bytes, each two two's-complement `i32`
(`x_cm`, `y_cm`), in the row order of REQ-T-7 (record index `(t−1)·N + id`). The engine of version
1.0.0 MUST NOT read `kvb1`; a converter (`tools/kvb2kvt.py`) converts both ways and the text form
is the interchange form.

**REQ-T-23 (`kvb1` errors are outside the parser).** No engine reads `kvb1` (REQ-T-14), so a
malformed `kvb1` — a bad magic, a truncated metadata block, a payload length other than
`8·N·T` — is not a `kvtrace` parse error and has no code in the table of REQ-T-15. A converter
MUST report it as a line of its own, not as `kvtrace: E<nn> line <n>: <detail>`; the converter
`tools/kvb2kvt.py` prints `kvb2kvt: <detail>` with exit code 2, and prints a `kvtrace:` line only
when the text it reconstructs fails REQ-T-15 (a negative record is E07 there, an out-of-area
coordinate E11).

## 6. Strict parser rules and error codes

**REQ-T-15 (parser determinism).** Parsing MUST be deterministic: checks are made in file order,
line by line, and the first error wins. After the metadata block the semantic checks are made in
the order listed below. Every parse error MUST be reported as one stderr line

```
kvtrace: E<nn> line <n>: <detail>
```

and exit code 2. (Errors of the run settings, `E20`–`E27`, have the form `core: E<nn>: <detail>`;
`engine.md` REQ-E-7.) Both engine implementations MUST implement the same conditions with the
same precedence. `<n>` is the 1-based line number of the offending line (for end-of-file
conditions, the last line + 1); `<detail>` is free text and is not compared. When more than one
condition holds for a line or for the file, the order of REQ-T-24 decides which code is reported.

| Code | Condition |
|---|---|
| E01 | the file is not valid UTF-8/ASCII, contains a CR (0x0D) or a BOM, or does not end with LF |
| E02 | line 1 is not exactly `kvtrace 1` or `kvtrace 2` |
| E03 | a metadata line has no `=`, a key not in the allowed set, a duplicate key, or keys are not in ASCII-ascending order |
| E04 | a required metadata key is missing before the column header |
| E05 | a metadata value violates its grammar (§2): bad `area`, `devices`, `duration`, `dt ≠ 1`, bad hex, bad `params` syntax or unsorted `params` keys, bad `generator`/`generator_version`/`source`/`rng` characters, bad `seed` |
| E06 | the column header is not exactly `t,id,x_cm,y_cm` (`kvtrace 1`) or `t,id,x_cm,y_cm,reach_cm` (`kvtrace 2`) |
| E07 | a data row is not four (`kvtrace 1`) or five (`kvtrace 2`) comma-separated canonical decimal integers |
| E08 | `t` is not in `1…duration`, or rows are not in ascending `(t, id)` order (a repeated `(t, id)` is this error) |
| E09 | a time `t ∈ 1…duration` is missing rows, or an `id` is missing in a time |
| E10 | `id ≥ devices` (with E09: the ids of a time must be exactly `0…N−1`) |
| E11 | `x_cm > 100·W` or `y_cm > 100·L` |
| E12 | more than `devices × duration` data rows: data continues after the expected last row (fewer rows is E09, REQ-T-24 item 6) |
| E13 | in a `kvtrace 2` row, `reach_cm > 10^8` |

**REQ-T-16 (metadata is opaque to the engine).** The engine MUST read the metadata only to
validate it and to check `--area` against `area` (REQ-E-3): `config_sha256`, `generator`,
`generator_version`, `params`, `seed`, `pool_sha256`, `reach_model`, `rng`, `source` are validated
grammatically and then ignored. The engine MUST NOT branch on them.

The grammar of a metadata value is the character grammar of §2 alone: `generator`,
`generator_version`, `rng` and `source` are not compared with the example names in the Meaning
column of §2, the one value list the parser checks being `reach_model` (REQ-T-21).

**REQ-T-17 (determinism boundary).** The trace is the definition of the engine's input: the engine
MUST be a function of the trace bytes and the run settings alone (REQ-E-19). A generator's trace
is a function of its configuration line and seed alone: a Kotlin generator produces the same
trace on any machine (its `sin`/`cos` are `StrictMath`, `prng.md` REQ-P-7), and the Python IKTM
generator produces the same trace within the pinned worker image that its `source` names
(REQ-P-9; `conformance.md` C-8). Agreement between two implementations of one generator is not
claimed: each generator exists once. The `rng` metadata names the stream.

**REQ-T-24 (order of the checks; precedence).** The checks MUST be made in one pass, in file
order, in the order below; the first check that fails gives the reported code and line. A check
on an earlier line is made before any check on a later line, and for one line an earlier item
below is made before a later item. `N` and `T` are `devices` and `duration`; `rows` is the number
of rows accepted so far.

1. **Bytes (REQ-T-1) — E01.** The bytes of a line are checked as the line is read: a CR, a byte
   outside 0x0A, 0x20, 0x21–0x7E (a tab, a NUL, a BOM, non-ASCII text) → E01 on the line of the
   first offending byte. The empty file is E01 on line 1, and a last line without LF is E01 on
   that line. Because this check is part of reading, a byte error on line 1 wins over E02, and a
   byte error on a later line loses to any error on an earlier line.
2. **Line 1 — E02.** A line 1 that is not exactly `kvtrace 1` or `kvtrace 2` → E02 on line 1 (a
   blank line 1 is this error).
3. **Metadata lines, in order.** A line without `=` is E03 when it has no `,`; when it has a `,`
   it is not a metadata line and is the column-header position of item 4 (a metadata line of
   REQ-T-4 always has `=`). A line with `=`: a key not allowed in this version (including
   `reach_model` in `kvtrace 1`, REQ-T-21) → E03; a duplicate key → E03; a key that is not
   greater, in ASCII byte order, than the previous key → E03; a value that violates its grammar
   (§2, REQ-T-5) → E05.
4. **Column-header position — E04 before E06.** At the first line that is not a metadata line: a
   required key missing → E04 on that line; otherwise the line is not exactly the header of
   REQ-T-6 → E06 on that line. When the file ends in the metadata block, the position is the last
   line + 1: a required key missing → E04 there, otherwise E06 there.
5. **Data rows, in order.** For each line after the column header, in file order: (a) not 4
   (`kvtrace 1`) or 5 (`kvtrace 2`) comma-separated canonical decimals (REQ-T-7) → E07;
   (b) `rows ≥ N·T` — the row is the `N·T + 1`-th or a later one, data after the expected last
   row, including any row when `N = 0` or `T = 0` → E12; (c) `t` outside `1…T` → E08; (d) `(t, id)`
   not strictly greater than the previous row's in the order `t` then `id` (a repeated `(t, id)`
   included) → E08; (e) `id ≥ N` → E10; (f) `(t, id)` not the next pair `(rows div N + 1,
   rows mod N)` of the sequence `(1, 0), (1, 1), …, (T, N−1)` → E09 (item (f) is reached only
   with `N > 0`, since (b) fires first when `N = 0`); (g) `x_cm > 100·W` or `y_cm > 100·L` → E11;
   (h) in `kvtrace 2`, `reach_cm > 10^8` → E13.
6. **End of file in the data block — E09.** Fewer than `N·T` rows → E09 at the last line + 1.

Two consequences are normative: E10 is made before E09 (item 5(e) before 5(f)), so an `id ≥ N`
is E10 even when the id it stands for is also missing; and E12 is made before E08, E11 and E13
(item 5(b)), so a surplus row is E12 even when its `t` or its coordinates are also wrong. A
trace that ends with fewer than `N·T` rows is E09 (item 6): the E12 row of REQ-T-15 covers surplus rows only.

**REQ-T-25 (blank line).** REQ-T-1 forbids a blank line; it has no code of its own, and is
charged to the check its position meets (REQ-T-24): a blank line 1 is E02 (item 2), a blank line
in the metadata block has no `=` and no `,` and is E03 (item 3), and a blank line after the
column header is a row of one empty field and is E07 (item 5(a)).

**REQ-T-26 (numbers of more than 18 digits).** A data field of more than 18 digits is a canonical
decimal of REQ-T-7 (digits only, no leading zero) and MUST NOT be E07; for the range checks its
value is taken as `2^63 − 1`. No field of a trace can reach that (`t ≤ T ≤ 999 999 999`,
`id < N ≤ 999 999 999`, `x_cm ≤ 100·W ≤ 2 147 483 600`, `y_cm ≤ 100·L ≤ 2 147 483 600`,
`reach_cm ≤ 10^8`), so the code is the range error of the field: E08 for `t`, E10 for `id`, E11
for `x_cm` or `y_cm`, E13 for `reach_cm`, in the order of REQ-T-24 (an earlier check of item 5,
E07, E12, E08, E10 or E09, still decides first).

## 7. Size

**REQ-T-18 (size arithmetic; informative).** Rows `R = N·T`; a text row is `digits(t) + 1 +
digits(id) + 1 + digits(x_cm) + 1 + digits(y_cm) + 1` bytes; the header is about 180–260 bytes
(the golden trace: 218 bytes in all — 194 bytes of header, of which 169 metadata, and 24 of data);
a `kvb1` record is 8 bytes. Body text: 21 bytes per row at `N ≤ 100`, 23 bytes at `N = 4000`.
`N = 20, T = 600`: 12 000 rows, 252 kB text, 96 kB binary. `N = 4000, T = 300`: 1 200 000 rows,
27.6 MB text. A `kvtrace 2` row adds one field, `1 + digits(reach_cm)` bytes (at most 11).
Consequence: the experiment runs do not store traces (DRV-4).

## 8. `kvtrace 2`

**REQ-T-19 (when `kvtrace 2` applies; the deltas).** A file whose line 1 is `kvtrace 2` is a
`kvtrace 2` file; every requirement of §1–§6 applies to it except the deltas of this section.
The version is written by the reach layer of a sampled range model (`range-models.md` §5), the
only layer that produces a per-row reach; a `kvtrace 2` trace is read by the engine only with
`--range reach` (`engine.md` REQ-E-26, REQ-E-27).

**REQ-T-20 (columns of `kvtrace 2`).** The column header MUST be exactly
`t,id,x_cm,y_cm,reach_cm`. Each data row MUST be five canonical decimal integers separated by
`,`: the first four as in REQ-T-7 and the fifth, `reach_cm`, in whole centimetres with
`0 ≤ reach_cm ≤ 10^8` (`10^8` cm = 1 000 km); a value above `10^8` is E13, a malformed field is
E07. Rows are ordered as in REQ-T-7 (`t` ascending, `id` ascending, exactly `devices × duration`
rows, no row at `t = 0`); the empty cases of REQ-T-8 are unchanged.

**REQ-T-21 (`reach_model`).** In a `kvtrace 2` file the metadata MUST contain the key
`reach_model` with value one of `QuasiUnitDisk`, `LogDistance`, `Fading`, `Industrial24` (the
sampled range models of `range-models.md` §2; any other value is E05). A `kvtrace 1` file MUST
NOT contain the key (E03). In the canonical key order of REQ-T-4 it follows `params` (and
`pool_sha256` when present) and precedes `rng` and `seed`.

**REQ-T-22 (meaning of the column).** `reach_cm` of the row `(t, id)` is the sampled reach
`R(t, id)` of `range-models.md` DEF-R-8 in whole centimetres: the row covers the cell `(i, j)`
iff `d2((i, j), anchor(x_cm, y_cm)) ≤ (reach_cm·reach_cm) div 10^4` (`engine.md` DEF-13). The
value is a draw of the model named in `reach_model`, made outside the engine by the reach layer
(`range-models.md` §5), which quantises the reach to centimetres. The engine reads the column as
an integer and draws nothing; `REQ-E-14` and PROP-15 are unchanged.
