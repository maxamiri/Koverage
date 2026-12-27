# The differential harness (`spec/conformance.md` §4–§5)

Everything here is Python 3 standard library and text. The harness runs the Kotlin core — and a
second engine when one exists (`--rattle`) — on the agreement corpus and compares the two
output files byte for byte. **Nothing here changes `src/main`; no trace is edited by a run.**

| File | Role |
|---|---|
| `corpus.json` | the manifest: one record per case — `name`, `class`, `trace`, `trace_sha256`, `settings` (`area`, `range`, `radius_m`, `history`), `expect` (`ok` or `{exit, code}`) and, for generated cases, the generator `line` |
| `corpus.tsv` | the same manifest as one tab-separated line per case, for the Kotlin JUnit twin (`DifferentialCorpusTest`) |
| `corpus/` | the committed traces, classes A–C, E, F (class D is generated, not committed) |
| `golden/` | the golden files of `conformance.md` §2 (trace + six expected outputs) and `README.md` (how produced, sha256) |
| `expected/` | the committed expected outputs of every ok case of the committed corpus: `<name>.series.csv`, `<name>.summary.csv`, and `index.tsv` (name, two sha256, committed flag); class D has its hashes in `index.tsv` only |
| `make_corpus.py` | builds the corpus and the manifest (`--with-d` adds class D; `--check` rebuilds into a temp dir and compares every trace sha256) |
| `emit_expected.py` | the expected files of `B-radius-gt-min-wl` and class R from `brute.py`, the oracle; never overwrites an existing expected file |
| `run.py` | runs the engines on every case, compares, writes `results/<run>/report.json` + `report.txt` |
| `brute.py` | the definition-level oracle: walks every cell of the grid, sets of covered cells, no boxes, no `last[]` |
| `s15_timing.py` | wall time and peak RSS of both engines at thesis scale and a one-factor scaling series; `results/<out>/raw.tsv`, `summary.tsv`, `conditions.txt` |
| `shrink.py` | delta debugging of a failing case |
| `mutate.py` | the mutation check (H3): builds a mutated `RangeModel.kt` in a temp dir, runs the harness on class B, shrinks the first failing case |
| `rattle_stub.py` | a plumbing stub for `--rattle` before the Rattle twin exists: forwards to the Kotlin core; `--stub-flip` perturbs its series to show a difference is detected |
| `rattle-bin/` | the Rattle binary `kcorebin` copied out of `bazel-bin` (untracked, in `.gitignore`), the engine `--rattle` is pointed at; see "The Rattle binary" |
| `faulty_engine.py` | a deliberately faulty engine for the three negative checks (a perturbed output, a swapped file, a wrong exit code); a test fixture, never the connected engine |
| `harness_common.py` | paths, the Kotlin classpath, the command templates |
| `test_diffharness.py` | the harness's own tests: H2, H3 (stub path), H4, H5, the oracle vectors, the `notcovered` verdict, and the three negative checks with `kcorebin` connected |
| `results/` | the reports of the runs that were made |
| `repro/` | minimal failing traces, one directory per slug, with `settings.json`, `diff.json` and the triage `README.md` |

## Commands

```
# build the corpus (13 s), check it reproduces (10 s)
python3 diffharness/make_corpus.py
python3 diffharness/make_corpus.py --check

# write the expected outputs from the Kotlin core (checks brute.py on every small case)
python3 diffharness/run.py --emit-expected

# a run: Kotlin against the committed expected files (rattle not available)
python3 diffharness/run.py --out diffharness/results/latest --jobs 4

# a run with a second engine (here the stub)
python3 diffharness/run.py --out diffharness/results/with-stub --jobs 4 \
  --rattle "python3 diffharness/rattle_stub.py --trace {trace} --area {area} \
            --range {range} {radius_opt} --history {history}{max_cells_opt} --out {out}"

# the Rattle binary: the committed corpus, classes A-G, Kotlin and Rattle against
# the expected files; the six reach cases kcorebin does not implement are declared not covered
python3 diffharness/run.py --out diffharness/results/latest --jobs 4 \
  --class A --class A2 --class A3 --class B --class C --class E --class F --class G --class R \
  --rattle-not-covered F-example --rattle-not-covered F-golden-reach100 \
  --rattle-not-covered F-reach-150 --rattle-not-covered F-reach-0 \
  --rattle-not-covered F-example-k1 --rattle-not-covered F-example-k2 \
  --rattle "diffharness/rattle-bin/kcorebin --trace {trace} --area {area} \
            --range {range} {radius_opt} --history {history}{max_cells_opt} --out {out}"

# class D (large, generated, not committed): with --timing, a time limit per case
python3 diffharness/make_corpus.py --with-d
python3 diffharness/run.py --out diffharness/results/class-d --class D \
  --timing --timeout 600 --jobs 4 \
  --rattle "diffharness/rattle-bin/kcorebin --trace {trace} --area {area} \
            --range {range} {radius_opt} --history {history}{max_cells_opt} --out {out}"

# the mutation check (H3)
python3 diffharness/mutate.py

# expected files of `B-radius-gt-min-wl` and class R from brute.py, the oracle (never from the core)
python3 diffharness/emit_expected.py --class R --name B-radius-gt-min-wl

# wall time and peak RSS at thesis scale (5 runs each) and the scaling series
python3 diffharness/s15_timing.py --out diffharness/results/timing \
  --rattle diffharness/rattle-bin/kcorebin

# the harness's own tests (H2, H3 stub path, H4, H5)
python3 -m unittest discover -s diffharness -p 'test_*.py'

# Gradle
kotlin/gradlew -p kotlin --no-daemon build          # includes DifferentialCorpusTest (the fast subset)
kotlin/gradlew -p kotlin --no-daemon diffHarness    # the full committed corpus, Kotlin against expected
kotlin/gradlew -p kotlin --no-daemon diffHarnessTest  # the harness's own Python tests
```

`--kotlin` and `--rattle` are command templates; the placeholders are `{trace} {area} {range}
{radius_m} {history} {out}` and in addition `{radius_opt}` (`--radius-m <r>` for the disk
model, empty for the reach model), `{max_cells_opt}`, `{java}`, `{classpath}`, `{root}`. Without
`--kotlin` the template is `java -cp <build classes>:<kotlin-stdlib-2.1.20.jar>
io.github.maxamiri.CoreKt --trace {trace} --area {area} --range {range} {radius_opt} --history
{history}{max_cells_opt} --out {out}` — the built core of `./gradlew build`, with the standard
library found in the Gradle cache (`KOVERAGE_KOTLIN_STDLIB` overrides its path).

Exit code: 0 when every case agrees (or is skipped: an optional case whose input is not in the
repository, e.g. the 20 000-trace IKTM pool, or class D when it is not built); 1 otherwise — a
case that `differ`s, errors, is over the time limit (`overlimit`) or is declared not covered
(`notcovered`, `--rattle-not-covered`). `--rattle-not-covered <CLASS|NAME>` (repeatable) names a
class or case the connected engine does not implement: the case is still run and its `rattle`
record kept (its exit code and error line), its verdict is `notcovered`, and it is neither
agreement nor disagreement. `--timing` adds `wall_s` and `peak_rss_kb` to each engine record and
writes `timing.tsv`; it makes `report.json` differ between runs, so it is not for the H2 check.

## What the harness compares

- A case that succeeds: the two files `<prefix>.series.csv` and `<prefix>.summary.csv` must be
  **byte-identical** to the committed expected files (their SHA-256 is compared first, and on a
  difference the first differing series row is recorded: the smallest `t` whose
  `covered_cells` or `history_cells` differs, both values and the difference).
- A case that must fail: the same exit code and the same error code on stderr (`E07`, `E20`,
  …; the text after the code is not compared; `engine.md` REQ-E-7: "`<detail>` is free text and
  is not compared between implementations").
- With `--rattle`: also engine against engine, on the same bytes. `--rattle` absent: the
  message `rattle not available` and the comparison with the committed expected files only.
- `brute.py` is run on every ok case with W·L ≤ 800 and T ≤ 40; `oracle` in the record says
  `agree` or `differ` (skipped with `--no-oracle`).

`report.json` holds, per case, `{case, class, trace, trace_sha256, settings, expected, kotlin,
rattle, verdict, first_diff, oracle}` with `kotlin` / `rattle` = `{exit, series_sha256,
summary_sha256, error}` (plus `wall_s`, `peak_rss_kb` with `--timing`), and `verdict` = `agree |
differ | notcovered | overlimit | error | skip`. The file also has `cases`, `agree`, `differ`,
`notcovered`, `overlimit`, `error`, `skip` and `by_class` (the same seven counts per class).
`report.txt` ends with the class table. It contains no timestamp and no temp path, so two runs
of the same command give the same file (H2).

## The Rattle binary

`kcorebin` is the Rattle engine of `rattle/kcore/cli`: the pure core is proved
(`kcore/specs`, `kcore/proofs`, `kcore/src`), the I/O shell is in the trusted base
(`kcore/cli/src/main.rt` `errWrite` 345–361 and `main` 499–578, 97 lines).
Build it with:

```
cd rattle && bazel build //kcore/cli:kcorebin //kcore/cli:kcorebin.dev
# Build completed successfully, 70 total actions (367.8 s, cold cache)
```

- SHA-256 of `bazel-bin/kcore/cli/kcorebin` = `e9d1c5b51482669c6d98e6fdbc38b1600c8cc0d582221d50aef6be395022b217`.
- No `.axioms` file is produced (`find -L bazel-bin -name '*.axioms'` → 0 files);
  `strings bazel-bin/kcore/cli/kcorebin.theorem | grep -c 'axioms \[\]'` → 31, and no
  `axioms [<something>]`; `bazel run //kcore/cli:kcorebin.dev` → "kcorebin passes its trial."
- `bazel-bin` is a symlink into the output base: the binary is **copied** to
  `diffharness/rattle-bin/kcorebin` (201 152 bytes; untracked, `diffharness/rattle-bin/`
  is in `.gitignore`; same SHA-256), and `--rattle` is pointed at that copy.
- `./gradlew build` needs no Bazel: the tests that use the binary (`RattleNegativeChecks` in
  `test_diffharness.py`) skip when the file is absent; `KOVERAGE_KCOREBIN` overrides the path.

What the build implements and what it does not:

- **covered**: `kvtrace 1` with the `disk` model and both history modes (`union` for K ≤ 0,
  `window_mean` for K ≥ 1) — classes A, A′, A″, B, C, D, E and G; and the `kvtrace 2` parser with
  its codes E01–E13 and the settings checks E20–E27 (case `F-reach-e13`: exit 2, E13, line 13).
- **not covered**: the `reach` range model. A `kvtrace 2` run that parses and passes the settings
  checks exits 1 with `core: the reach model is not implemented in this build` (`main.rt` 304–305,
  426, 473–475, 533–536). The six class F cases that compute with `reach_cm` — `F-example`,
  `F-golden-reach100`, `F-reach-150`, `F-reach-0`, `F-example-k1`, `F-example-k2` — are declared
  `--rattle-not-covered`; they are run and recorded, with verdict `notcovered`, and are neither
  agreement nor disagreement.

The error line's `<detail>` is free text (engine.md REQ-E-7): the two engines' lines agree in the
prefix, the code (and the line number for parse errors) and differ in the detail (the Kotlin core
names the defect, `kcorebin` prints `malformed trace` / `invalid run settings`).

## The corpus (`spec/conformance.md` §4)

| Class | Cases | What |
|---|---:|---|
| A | 54 | the six Kotlin generators × 2 configurations (`ref` = the chapter's reference line; `alt` = a second configuration of this corpus) × seeds 42, 1001, 1002, plus a small variant (N=1, T=1, 200×200) per generator and seed |
| A′ | 9 | IKTM: the 10-trace fixture (N ∈ {1, 5} × 3 seeds); 3 cases on the 20 000-trace pool are declared but optional (the pool is not in the repository) |
| A″ | 6 | BonnMotion fixture, the ONE fixture, the `.one` fixture, the BonnMotion interpolation fixture, a GeoLife-like CSV, a recorded Koverage position log |
| B | 25 | hand-made edge traces: empty inputs, straight line (r = 0, 1, 50), 49 boundary devices, coincident devices, swapped ids, strips 5×1 and 1×5000, radius 0/1/W, far edge, far corner, one cell per step with K = 2 and 5, four further edge traces, and `B-radius-gt-min-wl` (r = 20 > min(W, L) on the 10 × 10 anchor pair) |
| C | 15 | settings sweep on `A-rwp-ref-s42`: K ∈ {−1000, −1, 0, 1, 2, 3, 599, 600}, K = 601 (E22), r ∈ {0, 1, 5, 50, 200}, area mismatch (E20) |
| D | 4 | maximum sizes, generated with `--with-d`, not committed |
| E | 18 | malformed files: 18 files of `kotlin/src/test/resources/formats/errors/` (codes E01–E12 and the named extras), expected code from `errors.tsv` |
| F | 7 | `kvtrace 2` and reach: the §2.1 example, the golden trace as `kvtrace 2` with reach 100, reach 150, reach 0, K = 1 and K = 2, a malformed reach column (E13) |
| G | 3 | the golden trace of §2 with K = −1, 1, 2 (expected files in `golden/`) |
| R | 50 | uniform random integers drawn in the harness: `random.Random(seed)` with seeds 20260101…20260150, recorded as `seed` in `corpus.json` and in the trace metadata; W, L, n, T, r and K vary, the edge values included (W, L, n, T = 1; r = 0 and r > min(W, L); K ≤ 0, K = 1, K = T) |

The second configuration of class A, `alt`, is a
configuration of this corpus (N = 3, 2000×1000, T = 120, r = 25, speeds 2–8, waitTime 3, the
reference `modelParams` or a variant of them within the chapter's constraints).

All inputs are synthetic: the generators, the IKTM fixture pool, the converter fixtures of
`kotlin/src/test/resources/converters/`, and hand-made traces. No recorded vehicle data is read and
no real or confidential data is used.

The `config_sha256` of the hand traces is the hash of the pseudo-line `<N>,<W>,<L>,<T>,0,hand,
0,0,0,none,-1,` (the golden trace's own convention, `conformance.md` §2). A class R trace has the
same pseudo-line with its seed in the seed field: `<N>,<W>,<L>,<T>,0,hand,0,0,0,<seed>,-1,`.

`B-radius-gt-min-wl` is the case `r > min(W, L)` (it reuses the `b-anchor-pair.kvt`
trace with r = 20 and covers all 100 cells at both times). Class R is 50 traces of
uniform random integers from a generator of this harness (`make_corpus.py`, `random_case(seed)`),
not from any mobility model; the seeds are in `corpus.json` (`"seed"` of each case) and in the
trace metadata `seed=`. Both stay inside the oracle's limits (W·L ≤ 800, T ≤ 40), so their
expected files are `brute.py`'s own output, written by `emit_expected.py` — not the core's
(`run.py --emit-expected` would write them from the core). `python3 diffharness/make_corpus.py
--check` rebuilds all 50 traces from the seeds and compares every hash. The full run
gives `cases=191 agree=182 differ=0 notcovered=6 overlimit=0 error=0 skip=3`.

## Triage of a disagreement (`spec/conformance.md` §5)

1. `run.py` marks the case `differ` and records the first differing row and both file hashes.
2. `shrink.py --trace <case trace> --settings '<json>' --kotlin "<cmd>" --rattle "<cmd>"
   --out diffharness/repro/<slug>` reduces K, r, the area, T, N and the rows while the two
   engines still differ; it writes `trace.kvt`, `settings.json` and `diff.json`.
3. The classification (a)–(e) is written into `repro/<slug>/README.md`. `repro/mutant-disk-
   covers-lt/` is the record of the mutation check: case (b), one implementation differs from
   the definition (the witnesses are the unmutated core and `brute.py`).
4. A disagreement is never closed by loosening the comparison, dropping a case or changing an
   expected value without a written reason that has been reviewed; after any change the
   corpus is re-run and the report committed under `results/`.

## Notes

- Three of the nine A′ cases need the 20 000-trace IKTM pool, which is not in the repository; they
  are declared in the manifest and skipped.
- Class D is not committed; its hashes are in `expected/index.tsv`, and `corpus.json` records its
  trace hashes once `--with-d` has been run.
- A run exits 1 if any case is `notcovered` or `overlimit`; neither counts as agreement.
