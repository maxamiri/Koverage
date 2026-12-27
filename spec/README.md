# Koverage simulation engine and trace generators — specification

    spec 1.0.0  (2026-12-27; the first public version)

This folder is the **normative specification** of the Koverage simulation engine (the trace-reading
core) and of every trace generator. The Kotlin implementation and the Rattle implementation of the
core are both written against this text, and the generators are written against the generator
chapters.

## Where the rules come from

The specification was written from two sources: the code of the SmartIoT 2025 simulator (branch
`SmartIoT2025`) and the published papers of the mobility models. Each generator file names its
paper in §1. Where version 1.0.0 behaves differently from the SmartIoT 2025 code, the generator
file describes the earlier behaviour ("the SmartIoT2025 version: …"). Where a rule departs from
its paper or settles a detail the paper leaves open, the file says so and gives the page.

## What the spec covers

| Part | File | Content |
|---|---|---|
| Why, and what is verified | `architecture.md` | generators → `kvtrace` trace → engine → results; the reach layer; the experiment driver; which part is proved and which is only validated statistically |
| The pseudo-random number generator | `prng.md` | xoshiro256**, SplitMix64 seeding, per-(run, device) streams, u64 → double, bounded integers, normal pairs, `logFixed`/`expFixed` (fdlibm ports) with test vectors, the `sin`/`cos` rule (§5), licence |
| The interchange format | `trace-format.md` | `kvtrace 1` and `kvtrace 2` (§8: the `reach_cm` column): layout, metadata, rows, quantisation, canonical config, strict parser, error codes `E01`–`E13` |
| The engine | `engine.md` | (1) mathematical layer DEF-1…DEF-13; (2) interface layer REQ-E-1…REQ-E-28 (CLI, exit and error codes, exact output bytes, ties, input bounds and limits); (3) reference algorithm; (4) properties PROP-1…PROP-21; (5) trusted base TB-1…TB-10 |
| Range models | `range-models.md` | the five range models as link predicates for the engine; the reach layer (§5) for the sampled models and the exact sampler expressions and vectors |
| Generators | `generators/*.md` | one file per generator: intent, parameters, exact update rule, stream and draw order, output trace, validation tests, expected statistics |
| Conformance | `conformance.md` | what it means to conform; the golden example and the `kvtrace 2` example with their exact numbers; the test-case table TC-1…TC-87; the corpus; the parser's error corpus (§3.5); the reference lines of the generators with the SHA-256 of their traces (§7) |
| The experiment driver | `experiment-driver.md` | REQ-D-1…REQ-D-15: configuration file, seeds and streams, one run, statistics, exact result-file formats, errors and resume, plan hash, tests TC-D-1…TC-D-8; Kotlin (`ExperimentDriver.kt`) |
| How to implement | `IMPLEMENTING.md` | where the Kotlin code lives and how it is tested; Rattle notes (from Rattle's own agent guidance); AnTT transcription notes |
| History | `CHANGELOG.md` | the versions of this specification |

## Reading order

1. `architecture.md` — what the pieces are and what each one is claimed to be.
2. `prng.md` — the generator and the draws every trace is made from.
3. `trace-format.md` — the bytes that cross the boundary between generators and engine.
4. `engine.md` — read §1 (mathematical layer) and §2 (interface layer) together; §3 is the
   algorithm an implementer codes, §4 the properties the Rattle proof must establish and the
   Kotlin tests must check, §5 the trusted base.
5. `range-models.md` — the five models and the reach layer (§5).
6. The one generator file you need (`generators/`).
7. `conformance.md` — the tests you must pass, then `IMPLEMENTING.md`.
8. `experiment-driver.md` — the driver that produces the reported results.

## Normative words

The key words **MUST**, **MUST NOT**, **SHOULD**, **SHOULD NOT** and **MAY** are to be interpreted
as in RFC 2119. `MUST` marks a requirement a conforming implementation has to meet; `SHOULD`
marks a requirement whose breach is allowed only with a written reason in the implementation's
conformance report; `MAY` marks an option. Everything that is not marked is explanatory.

Every normative statement carries an identifier:

| Prefix | Where | Meaning |
|---|---|---|
| `DEF-n` | `engine.md` §1 | a mathematical definition (no obligation by itself; the obligations cite it) |
| `REQ-T-n` | `trace-format.md` | a requirement on a `kvtrace 1`/`kvtrace 2` file and on its parser |
| `REQ-P-n` | `prng.md` | a requirement on the PRNG, its streams and the draws |
| `REQ-E-n` | `engine.md` §2 | a requirement on the engine's interface and outputs |
| `REQ-R-n` | `range-models.md` | a requirement on a range model and on the reach layer |
| `REQ-D-n` | `experiment-driver.md` | a requirement on the experiment driver |
| `PROP-n` | `engine.md` §4 | a property to prove (Rattle) and to test (Kotlin) |
| `RWP-n`, `RD-n`, `EM-n`, `GM-n`, `BS-n`, `SR-n`, `IKTM-n`, `BMC-n`, `ONEC-n`, `REC-n` | `generators/*.md` | a rule of one generator or converter |
| `TC-n` | `conformance.md` | a test case with its inputs and expected values |
| `TC-D-n` | `experiment-driver.md` | a driver test case |
| `TB-n` | `engine.md` §5 | an item of the trusted base |

## The rule that makes the spec the source of truth

1. **This spec is normative.** Code that disagrees with it is a bug in the code. A test that
   disagrees with it is a bug in the test. A disagreement is never closed by changing an expected
   value, loosening a comparison or deleting a case without a written and reviewed
   reason (`conformance.md` C-7).
2. **A change to the spec is a version bump.** Any change to a `DEF`, `REQ`, `PROP`, generator
   rule or test vector bumps the spec version (major for a change that alters output bytes or
   accepted inputs, minor for a clarification that does not) and records the change in
   `CHANGELOG.md` with its reason and the identifiers it touches.
3. **A version bump updates both engine implementations.** The Kotlin engine and the Rattle engine
   are updated in the same change, and the agreement corpus is re-run. No result is reported until
   the agreement corpus passes at the current spec version.
4. **The versions that produced a result are recorded with the result** (`architecture.md` DRV-5).

## Layout

```
spec/
  README.md            this file
  architecture.md
  prng.md
  trace-format.md
  engine.md
  range-models.md
  generators/
    random-waypoint.md
    random-direction.md
    enterprise-markov.md
    gauss-markov.md
    boundless.md
    smooth-random.md
    iktm.md
    bonnmotion-converter.md
    one-converter.md
    recorded-trajectories.md
  conformance.md
  experiment-driver.md
  IMPLEMENTING.md
  CHANGELOG.md
```

## Status of the code

Everything in this specification is implemented in Koverage 1.0.0.

**The scope of the proof.** The machine-checked proof is for the **fixed-radius model** (`--range
disk` on a `kvtrace 1` trace: one radius `R` for the whole run, given as an input) and for the pure
`run()` of the Rattle CLI; the I/O shell of `main` (97 lines) is trusted (`engine.md` §5 TB-7). The
`reach` model of a `kvtrace 2` trace (PROP-20) is **outside the proof**: it is implemented and tested
in the Kotlin engine only, and the Rattle build refuses it (exit 1). The agreement claim is "on every
trace in the corpus that both engines implement". The Kotlin core's grid envelope is
`W·L ≤ 2^31 − 1` (`IMPLEMENTING.md` §1, `conformance.md` §1); the Rattle engine's is the mathematical
envelope `V` of `engine.md` REQ-E-16.

## Design decisions

- **Random numbers.** Every generator uses a published PRNG, xoshiro256** with SplitMix64 seeding,
  and one stream per (run, device) (`prng.md`).
- **Reproducible traces.** A generator's trace is bit-reproducible on any machine: the Kotlin
  generators call `StrictMath.sin` and `StrictMath.cos` (`prng.md` §5). The Python IKTM generator is
  reproducible for one Python and libm version, which its `source` field records.
- **One implementation of each generator.** Only the engine exists twice, in Kotlin and in Rattle, so
  the comparison of the two concerns the engine.
- **No floating point in the engine.** A sampled range model is drawn outside the engine, rounded to
  whole centimetres and stored in the `reach_cm` column of a `kvtrace 2` trace (`range-models.md` §5).
- **Limits.** The engine refuses an input outside its envelope (`E25`) and a grid above `--max-cells`
  (`E26`).
- **`generator_version`** is the version of the generator, independent of the code version
  (`trace-format.md` REQ-T-4).
