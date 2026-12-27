# Architecture

    spec 1.0.0

This chapter fixes the shape of the system: what the parts are, what crosses the boundary
between them, what is proved, and what is only validated.

## 1. The pipeline

```mermaid
flowchart LR
    subgraph G["Generators (unverified)"]
        direction TB
        kgen["<b>Kotlin</b><br/>RandomWaypoint, RandomDirection,<br/>Enterprise, GaussMarkov,<br/>Boundless, SmoothRandom"]
        pgen["<b>Python</b><br/>IKTM"]
        cv["<b>Converters</b><br/>bonnmotion, one, real"]
    end

    t1[("<b>kvtrace 1</b><br/>*.kvt bytes, SHA-256")]
    rl["<b>Reach layer</b> (unverified)<br/>sampled range model,<br/>prng.md, reach in cm"]
    t2[("<b>kvtrace 2</b><br/>+ reach_cm column")]

    subgraph E["Engine: two implementations"]
        direction TB
        kc["<b>Kotlin core</b><br/>--range disk, --range reach"]
        rc["<b>Rattle core</b> (proved)<br/>--range disk only"]
    end

    set["<b>Run settings</b><br/>--area WxL, --range,<br/>--radius-m r, --history K,<br/>--max-cells m"]
    out[("out.series.csv<br/>out.summary.csv<br/>exit code")]
    drv["<b>Experiment driver</b> (unverified)<br/>seeds, runs, mean, SD, 95 % CI"]

    G --> t1
    t1 --> E
    t1 --> rl --> t2 --> kc
    set --> E
    E --> out
    drv -. "generates, runs, aggregates" .-> G
    drv -.-> rl
    drv -.-> kc

    classDef proved fill:#2e7d32,stroke:#1b5e20,color:#fff
    classDef data fill:#fff,stroke:#2e6295,color:#000
    class rc proved
    class t1,t2,out data
```

Every generator draws from `prng.md` (xoshiro256**, one stream per (run, device)). Both cores
read a `kvtrace 1` trace and write the same two files; only the Kotlin core reads `kvtrace 2`,
and the Rattle core refuses it (exit 1). The experiment driver uses the Kotlin core.

| Piece | Written in | Input | Output | Status |
|---|---|---|---|---|
| Generator (one per mobility model, `generators/*.md`) | Kotlin (the model classes), Python (IKTM, converters) | a generator configuration line and a seed | one `kvtrace 1` file | **unverified**; validated statistically and against reference tools |
| Reach layer (`range-models.md` §5) | the generator/driver layer | a `kvtrace 1` file, a sampled range model and its parameters | one `kvtrace 2` file (one reach per row) | **unverified**; the engine reads the reach as an integer (DEF-13) |
| Trace `kvtrace 1`, `kvtrace 2` | — | — | bytes | the interface; defined by `trace-format.md` |
| Engine ("the core") | Kotlin (readable twin) and Rattle (proved twin) | trace bytes + run settings | `out.series.csv`, `out.summary.csv`, exit code | **verified** (Rattle, the fixed-radius `disk` model: PROP-1…PROP-15 and PROP-21 on `kvtrace 1`; the `reach` model of `kvtrace 2` is outside the proof); the Kotlin twin by tests and by the agreement corpus |
| Experiment driver | Kotlin (`ExperimentDriver.kt`) | a configuration file, a run count, a seed stride | versioned result files | **unverified**; specified in `experiment-driver.md` |

## 2. The rules at the boundary

- **The generator never reads a trace and the engine never calls a model or an RNG.** The engine
  has no clock and no random source. Its output is a function of (trace bytes, `--area`,
  `--range`, `--radius-m`, `--history`, `--max-cells`) alone (REQ-E-14, REQ-E-19, REQ-E-24).
- **All randomness and all floating point live in the generators, in the reach layer and in the
  experiment driver, all outside the engine.** The engine computes with integers only
  (`engine.md` §1, TB-5, TB-6); the reach of a sampled range model is an integer column of a `kvtrace 2` trace
  (`range-models.md` §5).
- **One generator RNG for every trace that gives a reported result:** `prng.md` (xoshiro256**,
  SplitMix64 seeding, one stream per (run, device)).
- **One trace per (generator configuration, seed), one run:** `devices × duration` rows in
  `(t, id)` order. A trace is a complete run over `duration` steps: row `t` is the state after the
  `t`-th move, `t = 1…T`, and there is no row at `t = 0` (REQ-T-7).
- **A trace is written by exactly one generator** (and, for a `kvtrace 2` trace, one reach
  layer). The engine reads `generator`, `params`, `seed`, `config_sha256`, `reach_model` only as
  metadata to validate: it never branches on them (REQ-E-18).
- **The run settings are separate from the trace.** Radius, history, the range model and the
  maximum grid size are engine inputs; the area is a required engine input that MUST equal the
  trace header's `area` (REQ-E-3). A trace can therefore be run at several radii, histories and
  limits without regeneration. A sampled range model is the exception: its reach
  is a column of the trace.
- **The engine is streaming.** It reads the trace once, in file order, and holds `last[0..W·L−1]`,
  `bucket[0..T]`, its counters and the output line being built (`engine.md` §3, REQ-E-17).
- **No floating point is ever formatted by the engine.** The percentage is the exact rational
  `percent_num/percent_den`; the decimal string is a function of the two integers, computed by the
  experiment driver (DEF-8, TB-6).

## 3. Two engine implementations and the agreement corpus

The engine is implemented twice; the generators are not — each generator exists once (a Kotlin
model class, or the Python IKTM script, `generators/*.md`), and the agreement claim of this
section is about the engine only.

| | Kotlin twin | Rattle twin |
|---|---|---|
| Role | readable, portable, the reference for tests | the proved implementation |
| Correctness argument | tests (the V&V vectors, the golden example, the corpus) | machine-checked proof of PROP-1…PROP-15 and PROP-21 against DEF-1…DEF-13 (the fixed-radius `disk` model on `kvtrace 1`; PROP-16…PROP-19 are `should`, PROP-20 is outside the proof) |
| Toolchain | JDK 21, Kotlin 2.1.20, `./gradlew build` | Rattle at a pinned commit, x86-64 Linux |
| Output | the two files of `engine.md` §2 | **byte-identical** files |

The argument is N-version programming (Avižienis 1985, DOI 10.1109/TSE.1985.231893): the Kotlin
twin guards against a hole in Rattle's checker, and the proof guards the Kotlin twin. The two
implementations share the spec, its author and the corpus, so their errors are not independent
(Knight & Leveson 1986, DOI 10.1109/TSE.1986.6312924); the mitigation is that the Rattle version is
independently proved and that the corpus contains traces **not** produced by the generators
(uniform random integers, boundary patterns, malformed files) so that a generator bug cannot mask
an engine bug. On every disagreement the triage protocol of `conformance.md` applies; a
disagreement is never closed by loosening the comparison.

**What is claimed** (exactly): for every `kvtrace 1` input and settings with `--range disk` that
pass the validated parser (DEF-12), the bytes the Rattle engine writes are the encoding of the
mathematical value of DEF-9 — the **fixed-radius model**, one radius `R` for the whole run given as
an input; and the two engines produce identical bytes on every trace of the
agreement corpus **that both engines implement** (the `reach` model of `kvtrace 2` is outside the
proof and is implemented in the Kotlin engine only: the Rattle build parses the trace, validates
the column and refuses the model with exit 1). The I/O shell around the proved core (`main`,
97 lines, `engine.md` §5 TB-7) is trusted, not proved. **What is not claimed:** see `engine.md`
§5 (trusted base) and the non-claims below.

## 4. The experiment driver

The experiments are run by a driver that sits on
top of the generators and the engine. The complete specification is `experiment-driver.md`
(`REQ-D-1…REQ-D-15`, tests TC-D-1…TC-D-8); this section states the decided rules in brief
(DRV-1…DRV-6).

```
for each configuration c in the configuration file:
    for i in 0 .. R-1:
        seed = startSeed(c) + seedStride * i                         (DRV-1)
        trace = generator(c, seed)  → kvtrace 1, temporary file, read once, deleted
        if rangeModel(c) ≠ disk:  trace = reachLayer(trace, rangeModel(c), rangeParams(c), seed)
        (percent_num, percent_den) = engine(trace, settings)         (engine.md DEF-8)
        y_i = percent_num / percent_den                              (binary64 division)
    report mean ȳ, sample SD s, half-width h = 1.96·s/√R, [ȳ-h, ȳ+h]   (DRV-2)
    write one row per configuration to the results file; one row per run to the runs file (DRV-3)
```

- **DRV-1 (seeds).** Run `i` of a configuration uses `seed = startSeed + seedStride·i`, with
  `startSeed` the seed of the configuration line and `seedStride` a driver argument (`experiment-driver.md` REQ-D-4). `seedStride ≥ 1`, `R ≥ 2`.
- **DRV-2 (statistics).** With `y_0…y_{R−1}` the per-run values (percentage points, `y_i =
  percent_num/percent_den`): `mean = (1/R)·Σ y_i`; `sd = sqrt( Σ (y_i − mean)² / (R−1) )` (sample
  SD, denominator `R−1`); `h = 1.96·sd/√R`; `ci95Low = mean − h`, `ci95High = mean + h`; also
  `min`, `max`. The constant `1.96` is the normal quantile used by the validation tests and `EstimatorTest`. The mean and SD are computed in binary64 in the stated order and are **not**
  part of the proof.
- **DRV-3 (result files).** The results file has one row per configuration and the runs file one
  row per run; the exact formats are `experiment-driver.md` REQ-D-9 and REQ-D-10. The driver MUST write, per result
  row, at least: the configuration (including the generator parameters and the range model and
  its parameters), `startSeed`, `seedStride`, `runCount`, the engine settings (`area`, `range`,
  `radius_m`, `history`), and the status (`ok`/`error`).
- **DRV-4 (traces are not kept).** A run's trace is a temporary file, read once and deleted
  (storing every run's trace would be tens of gigabytes). A trace is archived only if
  it is selected for the corpus (`conformance.md` §4).
- **DRV-5 (versioning).** A result row MUST name the versions that produced it: the engine code
  version (`KoverageVersion.CODE_VERSION`), the spec version, the generator name and version,
  the trace's `config_sha256` and its `trace_sha256`, and the RNG identity. A result whose row
  cannot name all of these is not reported.
- **DRV-6 (order).** Results are written in configuration order regardless of the order in which
  parallel workers finish
  (one output slot per configuration, no shared counter).

The driver is NOT part of the verified engine, and its statistics carry no proof. Reported results
come from the driver only, so its output must be reproducible from the recorded configuration, seeds
and versions alone.

## 5. What is verified and what is validated

| Statement | Kind of evidence | Where |
|---|---|---|
| For every well-formed `kvtrace 1` trace and `--range disk` settings, the Rattle engine's output bytes equal `emit(abs(·))` — the fixed-radius model | **machine-checked proof** (PROP-1…PROP-10, PROP-21), with the invariants PROP-11…PROP-15 | `engine.md` §4 |
| The `reach` model of a `kvtrace 2` trace (`kvtrace 2` column, `--range reach`) | **not proved**: outside the proof; implemented and tested in the Kotlin engine (TC-70, TC-72); the Rattle build parses `kvtrace 2`, validates the column and refuses the model (exit 1) | `engine.md` §4 PROP-20, §5; `range-models.md` §5 |
| The Kotlin engine agrees with the Rattle engine on every trace of the agreement corpus that both engines implement | **differential test**, byte equality (182 of the 191 cases agree; 6 use the `reach` model and are not covered; 3 have no trace) | `conformance.md` §4 |
| The Kotlin engine counts the covered cells correctly on generated traces of full size | **test** against an independent count (`CoverageOracleTest`) | `conformance.md` §3 |
| The disk model reproduces the V&V lattice metric exactly | **test** against analytical vectors and the definition-level oracle | `conformance.md` §3, TC-5…TC-14 |
| A generator produces the mobility model it claims | **statistical validation** (χ², moments, autocorrelation, boundary checks) and **round trips** with BonnMotion / the ONE | `generators/*.md`; `conformance.md` |
| The generators' probabilistic properties (uniformity, stationary law, swept area) | optional proofs, `should` (PROP-16…PROP-19); today only simulations | `engine.md` §4 |
| The specification itself says what it is meant to say | argument and a second reader, not a proof | `engine.md` §5 TB-3 |

What is **not** claimed: anything about time, memory or side channels; that a program terminates
when its `main` does IO (only the pure functions are total); that bytes on disk equal the bytes
whose writing the IO contract records (the contract is about system calls); that a trace is a
faithful simulation of any mobility model; that the Kotlin twin is correct; that the generators
are correct; the `reach` model of `kvtrace 2` (outside the proof: implemented and tested in
the Kotlin engine only); anything about platforms other than x86-64 Linux for the proved engine.
