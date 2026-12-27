# `one` converter — the ONE external-movement format

    spec 1.0.0 · generator name `one` · generator_version 1.6.0
    Python: tools/one2trace.py

## 1. Intent

Converts a trace in **the ONE** simulator's external-movement text format (Keränen, Ott &
Kärkkäinen 2009, DOI 10.4108/ICST.SIMUTOOLS2009.5674) into a trace, so that movement traces from
the DTN simulator — including BonnMotion's `TheONEFile` output — can be run through the engine
and compared with Koverage (a cross-validation against an independent simulator). The converter
reproduces the reader's behaviour (`ExternalMovementReader`, the ONE master `c973bfb`):
normalise by the header minimum values, constant 1-s interval, `#` lines are comments.

## 2. Command line and parameters

```
tools/one2trace.py --file <path> --out <path> [--area WxH]
```

| Argument | Meaning |
|---|---|
| `--file` | the ONE external-movement text file |
| `--area` | the area; default: `(maxX − minX, maxY − minY)` from the header |
| `--out` | the trace to write |

The inverse writer (ONEC-8, ONEC-9) takes:

```
tools/trace2one.py --trace <path> --out <path>
```

| Argument | Meaning |
|---|---|
| `--trace` | the `kvtrace 1` trace to read |
| `--out` | the external-movement file to write |

It has no other option. An empty trace (`duration = 0` or `devices = 0`) has no sample to write:
exit 2 with a plain message (`trace2one: <detail>`). A trace that fails REQ-T-15 is reported with
its `kvtrace: E<nn> line <n>: <detail>` line alone (REQ-T-23), exit 2.

## 3. Input format and update rule

```
<minTime maxTime minX maxX minY maxY [minZ maxZ]>          header line (z values, if present, ignored)
<time id xPos yPos [z]>                                    one line per sample
```

- **ONEC-1** Lines starting with `#` are comments and are ignored. The header is the first
  non-comment line. All lines are sorted by time.
- **ONEC-2** The converter, like the reader with `normalize = true`, subtracts `minTime`,
  `minX`, `minY` from the time and the coordinates.
- **ONEC-3** The sampling interval MUST be constant and exactly 1 s; otherwise exit 2 with
  `E_ONE_INTERVAL`.
- **ONEC-4** Ids MUST be integers; otherwise exit 2 with `E_ONE_ID`. Ids are mapped to dense
  `0…N−1` in ascending numeric order. No sample may be missing for an id.
- **ONEC-5** Sample `i` (0-based, time `minTime + i`) becomes trace row `t = i + 1`; the trace
  `duration` is the number of samples.
- **ONEC-6** Positions are in metres (the ONE's coordinates) and are converted with `to_cm`.
- **ONEC-7** A `.one` file written by BonnMotion's `TheONEFile` (header `0.0 <duration> 0.0 <x>
  0.0 <y>`, then `t i x y` for `t = 0, 1, …, duration − 1`) is accepted by the same script without
  change: `minTime = 0`, `minX = minY = 0`, 1-s interval, integer ids.
- **ONEC-8 (round trip).** `trace2one.py` writes the canonical external-movement text (ONEC-9);
  `one2trace.py` of it with the same `--area` MUST give a trace whose **data rows are identical**
  to the first trace and whose metadata is identical in every line **except** `params` and
  `config_sha256`, whose difference is exactly the provenance fields — here the single token
  `source_sha256`, which (§4) sits in `modelParams` only: `params` is the same in the two traces
  and only `config_sha256` may differ. When the first input file is already in `trace2one`'s
  canonical form (ONEC-9) — as the CV3 fixture is — the two traces are byte-identical (TC-57).
- **ONEC-9 (canonical external-movement text of `trace2one.py`).** Header `0 <T−1> 0 <W> 0 <H>`;
  then one line per sample in trace order (`t` ascending, `id` ascending), `<t−1> <id> <x> <y>`;
  single spaces, LF after every line. A position is written at the midpoint of its quantisation
  interval, `(x_cm + 0.5)/100` m, as `%.3f`, so that `to_cm` of the written decimal is exactly
  `x_cm`; at the far edge of the area (`x_cm = 100·W`, likewise `y_cm = 100·L`) the quantised value
  itself, `W`, is written instead (the rule of BMC-6).
- **ONEC-10 (`source_sha256`).** The `source_sha256` token of `modelParams` (§4) is the lower-case
  hex SHA-256 of the bytes of the input file.
- **ONEC-11 (the header's `maxTime` is not used).** The number of samples `S` of an id is the
  number of its sample lines, and the sample times MUST be `minTime + i` for `i = 0…S−1` (ONEC-3);
  the header's `maxTime` is not checked. The two accepted shapes therefore differ in that `S` need
  not equal `maxTime − minTime` (or `maxTime`): `one_5nodes_60s.txt` has header `0 60 0 500 0 500`
  and samples `0…60` (`S = 61`), a BonnMotion `.one` has header `0.0 60.0 0.0 500.0 0.0 500.0` and
  samples `0…59` (`S = 60`, ONEC-7); both are accepted without `--area` because the header area is
  500×500 in each.

## 4. Output trace

Metadata: `generator = one`, `generator_version = 1.6.0`, `source = the-one-c973bfb`,
`params = format=external-movement;interval_s=1`, `seed = none`, and `config_sha256` = the SHA-256
(REQ-T-11) of the canonical config text of the 13-field generator line

```
carCount=<N>,areaX=<W>,areaY=<H>,duration=<S>,radius=0,mobility=one,
minSpeed=0,maxSpeed=0,waitTime=0,seed=none,history=-1,logFile=,
modelParams=format=external-movement;interval_s=1;source_sha256=<sha256>
```

(`N` ids, `W×H` the area of `--area` or of the header, `S` the number of samples = trace duration;
`radius = 0`, `history = −1`, `logFile` empty). The `source_sha256` token of `modelParams` is the
hash of ONEC-10, so `config_sha256` pins the input file. `params` is the string given above: the
merge of REQ-T-5 is not applied to a converter trace (REQ-T-5).

## 5. Validation tests

The converter fixtures are in `kotlin/src/test/resources/converters/`, with `README.md` and `SHA256SUMS`;
they are **synthetic**, written for the tests, not the ONE's or BonnMotion's output.

| Test | Setup | Expected |
|---|---|---|
| TC-57 | fixture `one_5nodes_60s.txt` (header `0 60 0 500 0 500`, 5 ids, 61 samples, synthetic): `one2trace` → `trace2one` → `one2trace` | the data rows are identical; every metadata line is identical except `params` and `config_sha256`, whose difference is exactly the provenance fields (ONEC-8) — for this canonical fixture `source_sha256` is the same and the two traces are byte-identical; `T = 61` |
| TC-58 | fixture `bm_rwp5_60.one` (synthetic: header `0.0 60.0 0.0 500.0 0.0 500.0`, 5 ids, 60 samples `t = 0…59`, the same paths as the movements fixture): `one2trace` with the header's area | `T = 60`; row `t` ↔ source time `t − 1`; `|x_cm − 100·x| < 1`; anchor = `⌊x⌋` |
| — | a file with a 2-s interval | exit 2, `E_ONE_INTERVAL` |
| — | a file with a non-integer id | exit 2, `E_ONE_ID` |
| — | any other malformed input of §3 (a missing sample, a duplicate sample, a header not of 6 or 8 numbers, a line not of 4 or 5 fields, a position outside the area, a non-integer header area without `--area`) | exit 2, a plain message `one2trace: <detail>`, no E-code |

## 6. Expected properties

- Deterministic conversion; no randomness; no statistical claim.
- 1-s sampling; positions within the area of the header (or `--area`).
