# The experiment driver

    spec 1.0.0

The experiment driver sits on top of the generators (`generators/*.md`)
and the engine (`engine.md`): for each configuration of a configuration file and each of `R`
seeds it generates the trace, runs the engine, and aggregates the per-run coverage into the mean,
the sample standard deviation and a 95 % confidence interval, written to versioned result
files. Reported simulation results come from the driver only.

The driver is **not** part of the verified engine (it is not in the theorem of `engine.md` §5)
and its statistics carry no proof. Its requirements are numbered `REQ-D-n`; its tests are
`TC-D-1`…`TC-D-8` (§13). The summary of the decided rules is in `architecture.md` §4 (DRV-1…DRV-6);
this chapter is the exact specification.

## 1. What the driver does

For configuration `c` (in configuration-file order) and run `i = 0 … R−1`:

```
seed_i  = startSeed(c) + seedStride·i                                     (REQ-D-4)
trace  = generator(config(c), seed_i)          → a kvtrace 1 file, read once, deleted
if rangeModel(c) ≠ disk:
    trace = reachLayer(trace, rangeModel(c), rangeParams(c), seed_i)      (range-models.md §5)
(N, D) = engine(trace, area(c), history(c), range settings)              (engine.md)
y_i    = N / D                                                    (binary64 division)
report  mean, sample SD, half-width, CI, min, max                          (REQ-D-6)
write one row per configuration to <prefix>.results.csv and one row per run to <prefix>.runs.csv
```

`N` and `D` are the engine's `percent_num` and `percent_den` (`engine.md` DEF-8) — the percentage
is `R = 100·Nsum/D = percent_num/percent_den`, so `y_i = percent_num / percent_den`; the factor 100
is already in `percent_num`.

## 2. Command line

**REQ-D-1 (options).** The driver MUST accept exactly these options, each at most once, in any
order:

| Option | Required | Meaning |
|---|---|---|
| `--config <path>` | yes | the configuration file (§3) |
| `--out <prefix>` | yes | writes `<prefix>.results.csv` and `<prefix>.runs.csv` (§8) |
| `--runs <R>` | yes | runs per configuration; an integer `R ≥ 2` (the CI needs `R − 1 ≥ 1`) |
| `--seed-stride <d>` | no; default `10` | the seed stride; an integer `d ≥ 1` |
| `--resume` | no | continue an interrupted run (§10) |
| `--jobs <n>` | no; default `1` | worker count, an integer `n ≥ 1`; output is independent of `n` (REQ-D-11) |

A missing required option, a duplicated option, an unknown option, a missing value, a value that
is not a canonical decimal integer, or an integer out of its range MUST be the driver error
`D01` (exit 2).

**REQ-D-2 (exit codes and error lines).** The driver MUST exit 0 when every configuration has
status `ok`; 1 when at least one configuration has status `error` (§10); 2 on a driver error
`D01`, `D02` or `D03`. A driver error MUST be reported as exactly one line on stderr

```
driver: D<nn>: <detail>
```

with `<detail>` free text, and MUST leave no new result file behind. Nothing else is written to
stdout (stdout is not part of the contract).

## 3. Configuration file

**REQ-D-3 (configuration file grammar).** The file is UTF-8 text, LF line ends. Blank lines and
lines whose first non-space character is `#` are ignored. Every other line is one configuration:
comma-separated, trimmed fields, **12, 13, 14 or 15 fields**:

```
carCount, areaX, areaY, duration, radius, mobility, minSpeed, maxSpeed, waitTime, seed, history, logFile
         [, modelParams [, rangeModel [, rangeParams]]]
```

Fields 1–13 are the generator configuration line of `trace-format.md` REQ-T-10 (the
`simulation_configs.csv` grammar; field 13 `modelParams` is the 13th column). Fields 14–15 are
the driver's:

| Field | Name | Values |
|---|---|---|
| 14 | `rangeModel` | `disk` (default, also when field 14 is absent), `QuasiUnitDisk`, `LogDistance`, `Fading`, `Industrial24` (`range-models.md` REQ-R-1) |
| 15 | `rangeParams` | empty for `disk`; otherwise the model's parameters in the `params` syntax of `trace-format.md` REQ-T-5 (`key=value` tokens separated by `;`, keys unique and in ASCII order), e.g. `annulusProbability=0.4;rInner=1;rOuter=2` |

The **configuration index** `configIndex` is the 0-based count of the non-blank, non-comment
lines, in file order.

Validation, before any run (a violation is `D02`, exit 2, nothing written):

1. the field count is 12–15 and no field contains a `,`;
2. `carCount`, `areaX`, `areaY`, `duration`, `waitTime`, `seed`, `history` are canonical decimal
   integers (an optional leading `-` is allowed for `seed` and `history` only); `radius` is a
   canonical decimal integer in `0…10^6` (the engine's `REQ-E-4`); `minSpeed`, `maxSpeed` are
   decimal numbers;
3. `mobility` is one of the generator names of `trace-format.md` REQ-T-4 (`RandomWaypoint`,
   `RandomDirection`, `Enterprise`, `GaussMarkov`, `Boundless`, `SmoothRandom`, `IKTM`); the
   converter names (`bonnmotion`, `one`, `real`) are not driver mobilities — the driver takes no
   input movement file: a converted trace is produced by its converter tool and run with the
   `core` CLI directly;
4. `logFile` (field 12) MUST be empty (the driver stores no position log);
5. `rangeModel` and `rangeParams` satisfy field 14/15 of the table above; `rangeParams` is
   empty when `rangeModel = disk`.

The parameter values of a sampled range model are not validated at configuration time: item 5
checks `rangeParams` only as a `params` string (`trace-format.md` REQ-T-5). A value that violates
`range-models.md` REQ-R-3 (e.g. `rOuter=0`) is rejected by the reach layer during the first run
and is recorded as a run error (REQ-D-12) — status `error`, exit 1 — not as `D02`.

The generator receives fields 1–13 only (padded with an empty 13th field when the line has 12):
its `config_sha256` (`trace-format.md` REQ-T-11) and `params` are those of the generator line.
The engine settings are: area `areaX x areaY`; history = field 11; for `disk`, radius = field 5
(`--radius-m`); for a sampled model, field 5 is validated but not used (the reach column is the
range; `range-models.md` §5). `duration` is the trace's `T` and `carCount` its `N`.

## 4. Seeds and streams

**REQ-D-4 (seeds).** `startSeed(c)` is the `seed` field (field 10) of the configuration line.
Run `i` (`0 ≤ i < R`) of configuration `c` uses

```
seed_i = startSeed(c) + seedStride·i          (integers; seed_i MUST be in −2^63 … 2^63 − 1)
```

(DRV-1). The driver itself consumes **no** random draw. `seed_i` is
expanded into the per-(run, device) streams by `prng.md` DEF-P-2: device `k` of the run draws
from `seed(seed_i, k)` and its reach from `seed(seed_i, 2^63 + k)` (REQ-P-1). If `seed_i` leaves
the 64-bit signed range the configuration is a `D02` error.

## 5. One run

**REQ-D-5 (one run).** A run MUST be, in this order: (1) generate the trace with the generator of
`mobility` for the generator line and `seed_i`; (2) if `rangeModel` is a sampled model, apply the
reach layer of `range-models.md` §5 (which rewrites the trace from `kvtrace 1` to `kvtrace 2`
and draws the reach values); (3) run the engine with `--trace`, `--area`, `--history`, `--out`,
and either `--range disk --radius-m field 5` or `--range reach`; (4) read `percent_num`,
`percent_den` and `trace_sha256` from `<out>.summary.csv`. A run with the `disk` model reads a
`kvtrace 1` trace; a run with a sampled model reads a `kvtrace 2` trace.

## 6. Statistics

**REQ-D-6 (mean, sample SD, confidence interval).** With `y_0 … y_{R−1}` the per-run values in
run-index order, all arithmetic in binary64 in exactly this order (the sums are accumulated left
to right, `i = 0, 1, …, R−1`):

```
y_i        = float(percent_num_i) / float(percent_den_i)        # one division, round to nearest
mean       = ( Σ_i y_i ) / R
sd         = sqrt( ( Σ_i (y_i − mean)·(y_i − mean) ) / (R − 1) )        # sample SD, denominator R−1
h          = 1.96 · sd / sqrt(R)
ci95Low    = mean − h
ci95High   = mean + h
min        = the smallest y_i            max = the largest y_i
```

`float(n)` is the conversion of the integer to binary64 (round to nearest). `1.96` is the
binary64 literal `1.96` (0x3FFF5C28F5C28F5C, the double nearest 1.96);
`sqrt` is the IEEE 754 square root. The constant and the formula are DRV-2 (`EstimatorTest`). `R ≥ 2` is required.

**REQ-D-7 (six-decimal formatting).** Every coverage number in the result files MUST be written
as the exact binary64 value rounded to six digits after the decimal point, round-half-to-even,
with exactly six digits and no exponent sign, no thousands separator, and a leading `0` before
the point (`12.500000`, `0.000000`, `100.000000`). Equal values MUST give the identical string.
The formatter is part of the driver, not a library `%.6f` unless it rounds half-to-even on the
exact value. Examples: `0.0078125` → `0.007812`; `0.0234375` → `0.023438`; `0.5` → `0.500000`;
`12.5` → `12.500000`; `1/3` → `0.333333`.

## 7. The plan and its hash

**REQ-D-8 (plan).** The **plan** is the text

```
koverage-driver-plan v1
runs=<R>
seedStride=<d>
configs_sha256=<hex>
```

with LF line ends, `<R>` and `<d>` canonical decimal integers, and `configs_sha256` the
lower-case hex SHA-256 of the configuration file bytes exactly as read. `plan_sha256` is the
lower-case hex SHA-256 of the plan text. The plan text depends only on the configuration file,
`--runs` and `--seed-stride`; it does not depend on `--jobs` or `--resume`.

## 8. Result files

**REQ-D-9 (results file).** `<prefix>.results.csv` MUST consist of line 1, line 2 and exactly one
row per configuration, in `configIndex` order:

```
# koverage-driver-results v1 spec=1.0.0 codeVersion=<CODE_VERSION> plan_sha256=<hex>
specVersion,codeVersion,configIndex,generator,generatorVersion,rng,rangeModel,rangeParams,carCount,areaWidth,areaHeight,duration,radius,history,minSpeed,maxSpeed,waitTime,modelParams,startSeed,seedStride,runCount,meanCoverage,sdCoverage,ci95HalfWidth,ci95Low,ci95High,minCoverage,maxCoverage,status,errorMessage
```

**REQ-D-10 (runs file).** `<prefix>.runs.csv` MUST consist of line 1, line 2 and, for each
configuration in `configIndex` order, its runs in `runIndex` order:

```
# koverage-driver-runs v1 spec=1.0.0 codeVersion=<CODE_VERSION> plan_sha256=<hex>
specVersion,codeVersion,configIndex,runIndex,seed,generator,generatorVersion,rng,rangeModel,traceSha256,percentNum,percentDen,coverage,status,errorMessage
```

Values: `specVersion` = `1.0.0` (this spec); `codeVersion` = the code version of the build
(`KoverageVersion.CODE_VERSION`); `generator` and `generatorVersion` = the trace metadata
`generator` and `generator_version`; `rng` = the trace metadata `rng` (empty if the trace has
none, e.g. a converter trace); `rangeModel`, `rangeParams` = fields 14–15 as configured
(`disk` and empty); the settings columns are the trimmed literal fields of the configuration
line (integers canonical; `minSpeed`, `maxSpeed`, `modelParams` literal); `startSeed` = field 10;
`seedStride`, `runCount` = the driver's options; `seed` = `seed_i`; `traceSha256` = the
`trace_sha256` of the engine summary (the SHA-256 of the trace the engine read); `percentNum`,
`percentDen` = the engine's integers unchanged; `coverage` = `percentNum/percentDen` in binary64
formatted by REQ-D-7; the seven aggregate columns = REQ-D-6 formatted by REQ-D-7; `status` =
`ok` or `error`; `errorMessage` = empty for `ok`.

Line endings are LF; the file ends with LF; there is no BOM, no trailing space and no other
line. No numeric field is ever empty on an `ok` row.

## 9. Order and parallelism

**REQ-D-11 (determinism and order).** The two files MUST be byte-identical for the same plan,
whatever `--jobs` is and whatever order the workers finish in: rows are written in `configIndex`
order and, within a configuration, in `runIndex` order (DRV-6). Two runs of the same plan MUST
produce byte-identical files.

## 10. Errors and resume

**REQ-D-12 (a failed run).** If a generator, the reach layer or the engine fails for a run
(non-zero exit, missing output, or an unreadable trace), the run MUST be recorded with status
`error` and `errorMessage` = the first line of the failing tool's stderr (commas and newlines
replaced by spaces, at most 200 characters); the remaining runs of that configuration are not
executed; its summary row is written with status `error`, the seven aggregate columns empty and
`errorMessage` filled. Fields that could not be obtained (`generatorVersion`, `rng`,
`traceSha256`) are empty on an error row. Other configurations are unaffected. The driver exits
1 if any configuration has status `error` (REQ-D-2).

**REQ-D-13 (resume).** The driver writes `<prefix>.results.csv.part` and
`<prefix>.runs.csv.part` and renames them to the final names only when every configuration is
complete. Without `--resume`, the driver MUST refuse to start (`D03`, exit 2) if either final
file or either `.part` file exists. With `--resume`:

- if both final files exist (`D03`, exit 2): the plan is already complete;
- if neither `.part` file exists: the driver starts from configuration 0;
- otherwise both `.part` files MUST have line 1 with the current `plan_sha256`, the summary
  file MUST have rows `configIndex` `0 … c−1` and no others with the header of REQ-D-9, and the
  runs file MUST have, for each of those `c` configurations, a complete block (`runIndex`
  `0 … R−1`, except that a configuration with status `error` ends with exactly one error row);
  the driver then continues at configuration `c`. A violation is `D03` (exit 2) and the files
  are left untouched.

## 11. Files

**REQ-D-14 (files written).** The driver writes only `<prefix>.results.csv`,
`<prefix>.runs.csv` and, while running, their `.part` names. A run's trace is a temporary file
(anywhere outside the output directory; DRV-4): it is read once and deleted, and no trace is
left behind. The driver MUST NOT modify the configuration file.

**REQ-D-15 (version fields).** Every result row MUST name the spec version (`1.0.0`), the code
version (`KoverageVersion.CODE_VERSION`), the generator and its generator version, the RNG identity,
the engine settings (area, radius, history, range model and parameters), the trace SHA-256 (per run)
and the seeds (DRV-5). A result row that lacks any of these is not reported.

## 12. Conformance

A conforming driver MUST satisfy every `REQ-D-n` and pass `TC-D-1`…`TC-D-8`. A driver is not an
engine: its statistics are not part of the proof (`engine.md` §5). The driver is Kotlin, in the
Koverage repository — `ExperimentDriver.kt`, one build, reusing `KvTrace` (`IMPLEMENTING.md` §1).

## 13. Tests

All values exact unless stated. `y` values are in percent.

| ID | What | Setup | Expected |
|---|---|---|---|
| TC-D-1 | seed rule and defaults | a configuration with `seed=42`; `--runs 3 --seed-stride 10`; again without `--seed-stride` | the runs file has `seed` 42, 52, 62 (both times); `--runs 1` or `--seed-stride 0` → `D01`, exit 2, nothing written |
| TC-D-2 | worked plan, `disk` | configuration file = the single line `1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,` + LF; `--runs 2 --seed-stride 1` | `configs_sha256=e03cf5697986f845066048d3f0b4e981603330f445f8f7fc9227fbc7b7a1feab`; `plan_sha256=04d260d494c7ddc02abca8c3e04bcc02005762a357ceec2238c9574fb1366c71`; runs: seed 7 → trace `fee7baa91471fd0cdbaa4e464624fbc581517cce8259935f70e808428b7c3d1b`, `percentNum=1300`, `percentDen=100`, `coverage=13.000000`; seed 8 → trace `9c286c0e90a1f53afb33a4c9fe0132886aaa6623cc295874f2fa2f62ea6c855c`, `percentNum=1200`, `percentDen=100`, `coverage=12.000000`; results: `meanCoverage=12.500000`, `sdCoverage=0.707107`, `ci95HalfWidth=0.980000`, `ci95Low=11.520000`, `ci95High=13.480000`, `minCoverage=12.000000`, `maxCoverage=13.000000`, `status=ok`, `errorMessage` empty; `generator=RandomWaypoint`, `generatorVersion=2.1.0`, `rng=xoshiro256starstar-1.0` |
| TC-D-3 | six-decimal formatting | REQ-D-7 examples | `0.0078125`→`0.007812`; `0.0234375`→`0.023438`; `0.5`→`0.500000`; `12.5`→`12.500000`; `1/3`→`0.333333`; the strings of TC-D-2 and TC-D-5 |
| TC-D-4 | sampled range model through the driver | configuration file = `1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,,,QuasiUnitDisk,annulusProbability=0.4;rInner=1;rOuter=2` + LF (15 fields: `modelParams` empty); `--runs 2 --seed-stride 1` | seed 7: `reach_cm=100` (u=0.4748196322646505 ≥ 0.4 → `rInner`), trace `a0a8a329183154e6514795a71c4c15606c41b09093830a9ec48ec58f9be4943c`, `percentNum=500`, `percentDen=100`; seed 8: `reach_cm=200` (u=0.010238822944025894 < 0.4 → `rOuter`), trace `9df7e81477706569db4c971793c59d5c113e4503c82ba740ee611a23890a918a`, `percentNum=1200`, `percentDen=100`; `meanCoverage=8.500000`, `sdCoverage=4.949747`, `ci95HalfWidth=6.860000`, `ci95Low=1.640000`, `ci95High=15.360000`, `minCoverage=5.000000`, `maxCoverage=12.000000`; `rangeModel=QuasiUnitDisk`, `rangeParams=annulusProbability=0.4;rInner=1;rOuter=2` |
| TC-D-5 | resume | a plan of two configurations; after configuration 0 a `.part` pair exists (simulated by stopping the driver when the results file holds row 0); `--resume` | the final files are byte-identical to an uninterrupted run; the runs already written are not executed again (same seeds, same rows); a `.part` pair whose line 1 has another `plan_sha256` → `D03`, exit 2, both files unchanged |
| TC-D-6 | a failed configuration | configuration file: one line that the generator rejects (e.g. `...,RandomWaypoint,5,15,0,42,-1,,bogus=1`) and one valid line | the bad configuration: summary row `status=error`, the seven aggregate columns empty, `errorMessage` non-empty, no per-run rows except the error row; the valid configuration `status=ok`; exit code 1 |
| TC-D-7 | options and configuration errors | missing `--out`; unknown option; `--runs 0`; a line with 11 fields; a non-integer `radius`; non-empty `logFile`; `rangeModel=foo`; `rangeParams` set with `disk` | `D01` for the option cases, `D02` for the line cases; exit 2; no result file written |
| TC-D-8 | determinism | TC-D-2 run with `--jobs 1` and with `--jobs 4`; then the same plan twice | byte-identical files in all cases |

## 14. Worked example (TC-D-2), exact bytes

Configuration file (39 bytes, ending in LF): `1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,` + LF.
Command: `--config cfg.csv --out out --runs 2 --seed-stride 1`.

Trace of run 0 (seed 7, 276 bytes, `fee7baa9…`): devices 1, duration 1, area 10x10; initial
position `x = 10·u1`, `y = 10·u2` from `seed(7, 0)` (u1 = 0.7005764821796896, u2 =
0.2787512294737843) → `x_cm = 700`, `y_cm = 278`; the first move draws the target and the speed
(3 draws: u3, u4, u5) and does not move (speeds 0):

```
kvtrace 1
area=10x10
config_sha256=533435489a6199978d03f6df0b6b4bb80f4a2c86ddc41c301f734fea3f35e217
devices=1
dt=1
duration=1
generator=RandomWaypoint
generator_version=2.1.0
params=maxSpeed=0;minSpeed=0;waitTime=0
rng=xoshiro256starstar-1.0
seed=7
t,id,x_cm,y_cm
1,0,700,278
```

Run 1 (seed 8): `x_cm = 821`, `y_cm = 604`, trace `9c286c0e…`. Engine (radius 2, history −1):
anchor `(7,2)` → 13 cells; anchor `(8,6)` → 12 cells; series `1,13,13` and `1,12,12`. The
results file:

```
# koverage-driver-results v1 spec=1.0.0 codeVersion=1.0.0 plan_sha256=04d260d494c7ddc02abca8c3e04bcc02005762a357ceec2238c9574fb1366c71
specVersion,codeVersion,configIndex,generator,generatorVersion,rng,rangeModel,rangeParams,carCount,areaWidth,areaHeight,duration,radius,history,minSpeed,maxSpeed,waitTime,modelParams,startSeed,seedStride,runCount,meanCoverage,sdCoverage,ci95HalfWidth,ci95Low,ci95High,minCoverage,maxCoverage,status,errorMessage
1.0.0,1.0.0,0,RandomWaypoint,2.1.0,xoshiro256starstar-1.0,disk,,1,10,10,1,2,-1,0,0,0,,7,1,2,12.500000,0.707107,0.980000,11.520000,13.480000,12.000000,13.000000,ok,
```

(`codeVersion=1.0.0` is the value of `KoverageVersion.CODE_VERSION` in the repository at this
version of the spec; the driver writes the value of its build,
so these two example files follow the code version.) The runs file:

```
# koverage-driver-runs v1 spec=1.0.0 codeVersion=1.0.0 plan_sha256=04d260d494c7ddc02abca8c3e04bcc02005762a357ceec2238c9574fb1366c71
specVersion,codeVersion,configIndex,runIndex,seed,generator,generatorVersion,rng,rangeModel,traceSha256,percentNum,percentDen,coverage,status,errorMessage
1.0.0,1.0.0,0,0,7,RandomWaypoint,2.1.0,xoshiro256starstar-1.0,disk,fee7baa91471fd0cdbaa4e464624fbc581517cce8259935f70e808428b7c3d1b,1300,100,13.000000,ok,
1.0.0,1.0.0,0,1,8,RandomWaypoint,2.1.0,xoshiro256starstar-1.0,disk,9c286c0e90a1f53afb33a4c9fe0132886aaa6623cc295874f2fa2f62ea6c855c,1200,100,12.000000,ok,
```
