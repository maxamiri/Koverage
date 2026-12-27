# `bonnmotion` converter

    spec 1.0.0 · generator name `bonnmotion` · generator_version 3.0.1
    Python: tools/bonnmotion2trace.py

## 1. Intent

Converts a scenario produced by **BonnMotion 3.0.1** (Aschenbruck, Ernst, Gerhards-Padilla &
Schwamborn 2010, DOI 10.4108/ICST.SIMUTOOLS2010.8684) into a trace, so that the same mobility
model run in an independent, widely used tool can be replayed through the engine and compared
with Koverage's own generators. BonnMotion is used as
an **external reference only** (GPL-2.0-or-later; no code is copied): the converter reads the
documented file formats.

Formats (BonnMotion 3.0.1 `doc/README.pdf`, 18 Feb 2016): the **native** movements file (§7 p. 17):
"one line for each node … all the waypoints", a waypoint being "the simulation time in seconds …
the x and y coordinates"; a scenario is two files, `.params` (parameters) and `.movements.gz`
(§5); alternatives not converted directly: `CSVFile` (`i, t, x, y`, §7.1 p. 18), `IntervalFormat`
(§7.4 pp. 18–19), `TheONEFile` (`.one`, §7.7 p. 20 — handled by `one2trace.py`). GPX tracks go via
BonnMotion's `GPXImport` (§8.1 pp. 21–22).

## 2. Command line and parameters

```
tools/bonnmotion2trace.py --movements <file[.gz]> [--params <file>] [--duration <seconds>]
                           --area WxH --out <path> [--tag <name>]
```

| Argument | Meaning |
|---|---|
| `--movements` | native movements file, plain or gzip (detected by magic bytes); 2-D (triples `t x y`); a 3-D file (quadruples) is rejected, exit 2 |
| `--params` | optional `.params`: `key=value` lines; used for `x`, `y` (area check), `duration` (default for `--duration`) and `randomSeed` (becomes the trace `seed`) |
| `--duration` | `D = ⌊duration⌋` seconds; default from the params file; must satisfy `D ≤ duration` |
| `--area` | `WxH`; must equal `(x, y)` of the params file if both are present |
| `--tag` | optional name appended to `params` and used in the metadata |

Node index = line number `0, 1, …` (BonnMotion numbers nodes from 0).

The inverse writer (BMC-5, BMC-6) takes:

```
tools/trace2bm.py --trace <path> --out <path>
```

| Argument | Meaning |
|---|---|
| `--trace` | the `kvtrace 1` trace to read |
| `--out` | the native movements file to write |

It has no other option. An empty trace (`duration = 0` or `devices = 0`) has no waypoint to
write: exit 2 with a plain message (`trace2bm: <detail>`). A trace that fails REQ-T-15 is reported
with its `kvtrace: E<nn> line <n>: <detail>` line alone (REQ-T-23), exit 2.

## 3. Update rule (conversion)

- **BMC-1** Every node line gives waypoints `(t, x, y)` (metres). The converter produces a position
  at every integer second `t = 0, 1, …, D`.
- **BMC-2** Between two consecutive waypoints `(t1, x1, y1)`, `(t2, x2, y2)` the position at integer
  `t ∈ [t1, t2]` is the linear interpolation
  `x = x1 + (x2 − x1)·(t − t1)/(t2 − t1)` (and likewise `y`); the motion between waypoints is at
  constant velocity.
- **BMC-3** Before the first waypoint the first position is held; after the last waypoint the last
  position is held.
- **BMC-4** Each sample becomes one trace step: the sample at time `t` is row `t + 1`; the trace
  `duration` is `D + 1`. All arithmetic is in double; `to_cm` per axis at the end (REQ-T-9).
- **BMC-5 (round trip).** `trace2bm.py` writes a native waypoint file with one waypoint per sample
  (BMC-6); converting it back with `bonnmotion2trace.py` with the same `--params`, `--tag` and
  `--area` and with `--duration` equal to the last sample time MUST give a trace whose **data
  rows are identical** to the first trace and whose metadata is identical in every line **except**
  `params` and `config_sha256`, whose difference is exactly the provenance fields — here the
  single token `source_sha256`, which (§4) sits in `modelParams` only: `params` is the same in the
  two traces and only `config_sha256` may differ. When the first movements file is already in
  `trace2bm`'s canonical form (BMC-6) — as the CV1 fixture is — the two traces are byte-identical
  (TC-55).
- **BMC-6 (canonical movements text of `trace2bm.py`).** One line per node (id `0…N−1`), each
  line the triples `t x y` for `t = 0…T−1` (sample `t` is row `t + 1`), single spaces, LF after
  each line. A position is written at the midpoint of its quantisation interval, `(x_cm + 0.5)/100`
  m, as `%.3f`, so that `to_cm` of the written decimal is exactly `x_cm`; at the far edge of the
  area (`x_cm = 100·W`, likewise `y_cm = 100·L`) the midpoint would lie outside the area (and
  beyond the domain of `to_cm` at the maximum side), and the quantised value itself,
  `x_cm/100 = W`, is written instead (`to_cm(W) = 100·W`).
- **BMC-7 (`source_sha256`).** The `source_sha256` token of `modelParams` (§4) is the lower-case
  hex SHA-256 of the movements **content**: the movements text, the decompressed bytes when the
  file is gzip (gzip is a container only, as for traces in REQ-T-13). A `.movements.gz` file and
  the plain file with the same text therefore have the same `source_sha256`.

## 4. Output trace

Metadata: `generator = bonnmotion`, `generator_version = 3.0.1`, `source = bonnmotion-3.0.1`,
`params = format=native;interval_s=1;model=<mobility name from the params file if present, else
unknown>` (plus `tag=<--tag>` if given), `seed` = the params `randomSeed` if present else `none`,
and `config_sha256` = the SHA-256 (REQ-T-11) of the canonical config text of the 13-field generator
line

```
carCount=<N>,areaX=<W>,areaY=<H>,duration=<D+1>,radius=0,mobility=bonnmotion,
minSpeed=<params minSpeed, else 0>,maxSpeed=<params maxSpeed, else 0>,
waitTime=<params waitTime, else 0>,seed=<seed>,history=-1,logFile=,
modelParams=format=native;interval_s=1;model=<…>;source_sha256=<sha256>
```

(`N` nodes, `W×H` the area, `D+1` the trace duration; `radius = 0`, `history = −1`, `logFile`
empty; `seed` as above). The `source_sha256` token of `modelParams` is the hash of BMC-7, so the
canonical config text — and with it `config_sha256` — pins the movements content. `params` is the
string given above: the merge of REQ-T-5 is not applied to a converter trace (REQ-T-5), and
`source_sha256` reaches the trace bytes only through `config_sha256`.

## 5. Validation tests

The converter fixtures are in `kotlin/src/test/resources/converters/`, with `README.md` (provenance and
the fixture table) and `SHA256SUMS` (checked by the tests). They are **synthetic**, written for
the tests in the formats of §1, not BonnMotion output.

| Test | Setup | Expected |
|---|---|---|
| TC-55 | fixture `bm_rwp5_60.movements.gz` (5 nodes, 60 s, RandomWaypoint, seed 42, 500×500; synthetic; SHA-256 in `SHA256SUMS`): `bonnmotion2trace --params bm_rwp5_60.params --duration 60 --area 500x500` → `trace2bm` → `bonnmotion2trace` (same options) | the data rows are identical; every metadata line is identical except `params` and `config_sha256`, whose difference is exactly the provenance fields (BMC-5) — for this canonical fixture `source_sha256` is the same and the two traces are byte-identical |
| TC-56 | one node, waypoints `(0,0,0)`, `(10,100,0)`, `(20,100,50)`, area 100×100, duration 20 | row t = 6 (sample 5) = `(5000, 0)`; t = 16 = `(10000, 2500)`; t = 21 = `(10000, 5000)` (exact cm) |
| — | a 3-D movements file | exit 2 |
| — | any other malformed input (§2, §3: a movements line not of triples, a waypoint time not increasing, a sample outside the area, a non-integer `randomSeed`, no duration available, a params area different from `--area`, an invalid `--tag`) | exit 2, a plain message `bonnmotion2trace: <detail>`, no E-code |

## 6. Expected properties

- Sampling interval exactly 1 s; positions bounded by the area given.
- The CV1 fixture is a synthetic movements file in BonnMotion's documented native format (§1), not
  BonnMotion output; no RandomWaypoint statistic is claimed for it. A later optional check
  against a real movements file produced by BonnMotion 3.0.1 may be added; it would not change the
  converter. The test needs no BonnMotion installation at run time; the SHA-256 of every fixture is
  in `kotlin/src/test/resources/converters/SHA256SUMS`.
- No statistical claim: the converter is deterministic given its input.
