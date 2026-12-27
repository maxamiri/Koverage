# `real` generator — recorded trajectories

    spec 1.0.0 · generator name `real` · generator_version 1.0
    Python: tools/real2trace.py

## 1. Intent

Turns a **recorded** trajectory (a real GPS track, or a position log of the SmartIoT2025
simulator) into a trace, so that real movement can be replayed through the engine: the reference
against which synthetic mobility is compared.
No dataset is distributed with the repository and none is assumed; datasets such as GeoLife
(Zheng, Zhang, Xie & Ma 2009, DOI 10.1145/1526709.1526816) are an example of real recorded GPS
trajectories. GPX tracks are not read directly: they go through BonnMotion's `GPXImport`
(README §8.1 pp. 21–22, WGS84 lon/lat to a planar CRS with `-p`) and then `bonnmotion2trace.py`;
the projection and origin are recorded in the experiment record, **not** in the trace.

## 2. Command line and parameters

```
tools/real2trace.py --format <csv|koverage-log> --file <path> [--no-header]
                    --area WxH --out <path> [--tag <name>]
```

| Argument | Meaning |
|---|---|
| `--format` | `koverage-log`: the position log `id,t,x,y` (header line `id,t,x,y`, rows for `t = 1…T`, positions in metres as printed doubles); `csv`: header `id,t,x_m,y_m` |
| `--no-header` | for `csv`: the first line is data |
| `--area` | `WxH` (required) |
| `--tag` | optional provenance name, written to `source` |

## 3. Update rule

- **REC-1 (`koverage-log`).** Row `(id, t)` becomes trace row `(t, id)`; ids MUST be `0…N−1`;
  anchors and quantisation are those of the log (`100·x − x_cm ∈ [0, 1)`).
- **REC-2 (`csv`).** `t` is integer seconds at 1-second spacing; positions are metres in a local
  Cartesian frame (no projection is applied); the set of ids MUST be `0…N−1` after re-indexing in
  ascending order; every id MUST have a row at every time — a gap is an error (`E_REAL_GAP`, no
  interpolation); the first time is normalised to row 1 (row `t` = time `t_first + t − 1`).
- **REC-3.** A missing row, a non-1-s gap, a negative coordinate or a duplicate `(id, t)` is
  rejected: exit 2, no trace written, with the code of the condition on stderr in the line
  `real2trace: CODE: <detail>`:
  - `E_REAL_GAP` — an id has no row at a time, or the times are not consecutive integers (a gap
    of more than 1 s);
  - `E_REAL_DUP` — a duplicate `(id, t)`;
  - `E_REAL_COORD` — a negative or a non-finite coordinate;
  - `E_REAL_ID` — `koverage-log` only: the ids are not exactly `0…N−1`.

  No interpolation is ever done. The checks are made in this order: per row in file order (field
  count; integer id and `t`; `E_REAL_COORD`; `E_REAL_DUP`), then `E_REAL_ID`, then "`koverage-log`
  rows start at `t = 1`", then the 1-s spacing of the times (`E_REAL_GAP`), then the completeness
  (`E_REAL_GAP`), then positions inside `--area`. Other malformed inputs — a header not of
  `id,t,x_m,y_m` (`csv`) or not of `id,t,x,y` (`koverage-log`), a non-integer id or `t`, a
  `koverage-log` that does not start at `t = 1`, a position outside `--area`,
  `--no-header` with `koverage-log` — are exit 2 with a plain message `real2trace: <detail>` and
  no code.
- **REC-4.** Positions are metres → `to_cm` (REQ-T-9).
- **REC-5 (`params` key order).** `params` is `file_sha256=<sha>;format=<fmt>` — the keys in ASCII
  order (`file_sha256` before `format`), as REQ-T-5 requires; `format` is `csv` or `koverage-log`
  and `<sha>` is the lower-case hex SHA-256 of the bytes of the input file.
- **REC-6 (the two forms, TC-59).** The same data converted as `csv` and as `koverage-log` gives
  two traces whose **data rows are identical** and whose metadata lines are identical **except**
  `params` and `config_sha256`, whose difference is exactly the provenance fields: `params`
  carries `file_sha256` and `format`, and `config_sha256` pins them through `modelParams` (§4).
  All other metadata lines (`generator`, `generator_version`, `seed`, `area`, `devices`, `dt`,
  `duration`, and `source` when `--tag` is the same) are equal; the two traces are never
  byte-identical.

## 4. Output trace

Metadata: `generator = real`, `generator_version = 1.0`, `source = <tag>` (`source` is optional
and omitted when `--tag` is not given; REQ-T-4), `params = file_sha256=<sha>;format=<fmt>` (REC-5),
`seed = none`, and `config_sha256` = the SHA-256 (REQ-T-11) of the canonical config text of the
13-field generator line

```
carCount=<N>,areaX=<W>,areaY=<H>,duration=<T>,radius=0,mobility=real,
minSpeed=0,maxSpeed=0,waitTime=0,seed=none,history=-1,logFile=,
modelParams=file_sha256=<sha>;format=<fmt>
```

(`N` devices, `W×H` the area of `--area`, `T` the trace duration; `radius = 0`, `history = −1`,
`logFile` empty). The `modelParams` column is the same string as `params`, so `config_sha256` pins
the input file's SHA-256 and its form. `params` is the string given above: the merge of REQ-T-5 is
not applied to a converter trace (REQ-T-5); the keys are in ASCII order (REC-5).

## 5. Validation tests

The converter fixtures are in `kotlin/src/test/resources/converters/`, with `README.md` and `SHA256SUMS`;
they are **synthetic**, written for the tests.

| Test | Setup | Expected |
|---|---|---|
| TC-59 | the same 3-device, 5-step data as `csv` (`real_cv5.csv`, `id,t,x_m,y_m`) and as a `koverage-log` (`real_cv5.log`, `id,t,x,y`, t = 1…5), area 400×400 | the data rows are identical; every metadata line is identical except `params` and `config_sha256`, whose difference is exactly the provenance fields `file_sha256` and `format` (REC-6) |
| TC-60 | a missing row; a non-1-s gap; a negative coordinate; an id not in `0…N−1`; a duplicate `(id, t)` | exit 2, no trace written, and `E_REAL_GAP`; `E_REAL_GAP`; `E_REAL_COORD`; `E_REAL_ID`; `E_REAL_DUP` on stderr (REC-3) |
| — | any other malformed input of REC-3 (a header mismatch, a non-integer `t` or `id`, a `koverage-log` not starting at `t = 1`, a position outside `--area`, `--no-header` with `koverage-log`) | exit 2, a plain message `real2trace: <detail>`, no E-code |

## 6. Expected properties

- Deterministic conversion; no randomness; no statistical claim.
- 1-s sampling only; the frame and the origin belong to the experiment record.
