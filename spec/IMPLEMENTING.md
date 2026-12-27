# Notes for implementers

    spec 1.0.0

Two implementations follow this spec: the Kotlin twin and the Rattle (.rt / AnTT) twin. This
chapter says where the code goes and how it is tested, and — for Rattle — what its own agent
guidance requires of the spec text. The Rattle notes were written **after** reading Rattle's
guidance (Step 0 of the task); the files read are named in each note.

## 1. Kotlin notes

**Where.** Package `io.github.maxamiri`, `kotlin/src/main/kotlin/io/github/maxamiri/`:

| File | Content |
|---|---|
| `KvTrace.kt` | `TraceMeta`; `KvTraceReader` (streaming parser, REQ-T-15, `kvtrace 1` and `kvtrace 2`); `KvTraceWriter` (both versions); `KvTrace.toCm`, `canonicalConfigText`, `configSha256`, `paramsString` |
| `Prng.kt` | `prng.md`: `xoshiro256StarStar` (state, `next`), `splitmix64`, `seed(seed64, streamId)`, `uniform01`, `bounded`, `normalPair`, `normal`, `exponential`, `logFixed`, `expFixed`, `exp10`; the test vectors TC-64…TC-67 as a unit test |
| `RangeModel.kt` | `interface RangeModel` (`box(xCm, yCm)`, `covers(xCm, yCm, i, j)` — DEF-10); `DiskRange(radiusM)`; `ReachRange` (DEF-13: per-row reach, `Q(R) = (R·R) div 10^4`, box half-width `R div 100`); `RangeModels.from(name, args)` (`disk`, `reach`) |
| `ReachLayer.kt` | `range-models.md` §5: `apply(inTrace, rangeModel, rangeParams, seed)` → a `kvtrace 2` writer; the samplers of §5.1 on the reach streams `seed(seed64, 2^63 + k)` |
| `CoverageCore.kt` | `class CoverageCore(area, range, history)` with `run(trace: Path, outPrefix: Path)`; the reference algorithm of `engine.md` §3 (disk and reach) |
| `TraceGen.kt` | `fun main(args)` (CLI `--line`, `--out`); `KvTraceGen.generate(line, out): TraceMeta` |
| `ExperimentDriver.kt` | `experiment-driver.md`: `fun main(args)` (`--config`, `--out`, `--runs`, `--seed-stride`, `--resume`, `--jobs`), `plan`, the statistics, the two result files |
| `Core.kt` | `fun main(args)` (CLI REQ-E-1, incl. `--max-cells`) |
| `SimulationConfig.kt` | `Point`, `Area`, `Car`, `SimulationConfig` — the model types and the generator line of the `simulation_configs.csv` grammar (REQ-T-10), `radius`, `history` and `logFile` validated and not generator inputs |

Generators are the existing model classes (`RandomWaypoint`, `RandomDirection`, `Enterprise`,
then `GaussMarkov`, `Boundless`, `SmoothRandom` per `generators/*.md`), driven by
`KvTraceGen`; `makeModel(cfg, rng)` builds the model of a line. The tree has one engine (`CoverageCore`) and no
other coverage class or simulator. Python tools are under `tools/` (`iktm_trace.py`,
`bonnmotion2trace.py`, `one2trace.py`, `real2trace.py`, `trace2bm.py`, `trace2one.py`,
`kvtrace_io.py`, `kvb2kvt.py`), with the shared converter helper `kvconvert.py` (the config line,
the midpoint decimal, the error reporting of the converter tools); the harness is under
`diffharness/`.

**How to test.**

```
cd kotlin && ./gradlew --no-daemon build        # ktlint + JUnit; the gate
./gradlew pythonToolsTest                                      # python3 -m unittest discover -s tools
./gradlew -q --no-daemon traceGen --args="--line '<csv line>' --out /tmp/x.kvt"
./gradlew -q --no-daemon core --args="--trace /tmp/x.kvt --area 5000x5000 --radius-m 50 --history -1 --out /tmp/x"
```

Tests: `KvTraceTest`, `CoverageCoreTest`, `CoreGoldenTest`, `PrngTest`, `ReachLayerTest`,
`ExperimentDriverTest`, `GeneratorEquivalenceTest`, `ReproduceV2Test`, `DifferentialCorpusTest`;
resources `kotlin/src/test/resources/corpus/`, `kotlin/src/test/resources/formats/`,
`kotlin/src/test/resources/converters/` (the converter fixtures of the CV1–CV6 tests, with their
`README.md` and `SHA256SUMS`); the golden files in
`diffharness/golden/`. `PrngTest` holds TC-64…TC-67 (bit-exact vectors); `ReachLayerTest` holds
TC-69, TC-70, TC-72; `ExperimentDriverTest` holds TC-D-1…TC-D-8.

**PRNG notes (`prng.md`).** Use `Long` as the 64-bit unsigned word: `+`, `-`, `*` wrap silently,
`ushr` is the logical shift (Kotlin `shr`/`>>` sign-propagates: wrong for DEF-P-1); `rotl(x, k)`
is `x.rotateLeft(k)` or `(x shl k) or (x ushr (64 - k))`. Large constants: write the bit pattern
(`0xBF58476D1CE4E5B9uL.toLong()`). For `bounded`, take the high half with `ushr 32`, keep the
product `m = x32 * n` as a `Long` bit pattern (`and 0xFFFFFFFFL` for `l` and `ushr 32` for the
result; `m` may be negative as a signed `Long`); no `Math.multiplyHigh` is needed. `logFixed`,
`expFixed`: extract words with `java.lang.Double.doubleToRawLongBits`, rebuild with
`Double.fromBits`; `hi(x) = (bits ushr 32).toInt()` (signed `Int`), `lo(x) = bits.toInt()`;
32-bit shifts of a signed `Int` are the arithmetic shift the spec asks for. Do **not** call
`Math.log`, `Math.exp`, `Math.pow`, `Math.pow(10.0, …)` in `Prng.kt` or in the range samplers;
`Math.sqrt` is allowed (correctly rounded). In a generator's update rule `sin` and `cos` are
`java.lang.StrictMath.sin` and `java.lang.StrictMath.cos` — not `Math.sin`, `Math.cos`,
`kotlin.math.sin` or `kotlin.math.cos` (REQ-P-7; the two differ in the last bit on about 3 % of
the arguments on JDK 21). A Kotlin `Prng.kt` MAY implement `logFixed`, `expFixed` and `exp10` as
`StrictMath.log`, `StrictMath.exp` and `StrictMath.exp(x·LN10)` (REQ-P-8); the unit test MUST
still reproduce every vector of TC-66 and TC-67 bit for bit. The Python IKTM generator uses
`math.sin`/`math.cos` and implements `logFixed`/`expFixed` from `prng.md` (REQ-P-9); its `source`
names the Python and C-library versions, e.g. `CPython-3.12.4+glibc-2.36`. JDK 17+ IEEE
strictness needs no `strictfp`.

**Types and invariants.** `last : IntArray(W·L)` (times `≤ T < 2^31`), `bucket : LongArray(T+1)`,
counts in `Long`, the cell index `i·L + j` in `Long`; **no `Double` on the path from trace to
result** (`percentNum`/`percentDen`). The parser and the settings checks of
`trace-format.md` and `engine.md` are the
precondition. Write the two output files to `.part` names and rename on success (REQ-E-8).

**Implementation envelope of the Kotlin core.** An `IntArray` holds at most `2^31 − 1` cells, so
the Kotlin reference accepts `W·L ≤ 2 147 483 647` only, while `engine.md` REQ-E-16 allows
`W·L ≤ 2^49 − 1`: the mathematical envelope `V` is unchanged, the Kotlin envelope is `V` with
`W·L ≤ 2^31 − 1` (`conformance.md` §1, "Implementation envelope"). `CoverageCore.kt` checks
it in `Engine.init` with `require(totalCells <= Int.MAX_VALUE)` and throws
`IllegalArgumentException` (`the grid <W>x<L> = <W·L> cells exceeds the IntArray limit`); there is
no E-code for it — the codes E20–E27 of REQ-E-7 do not cover it — and with the default
`--max-cells 100000000` (REQ-E-24) a grid that large cannot reach the core. The `--max-cells`
check is the CLI's (REQ-E-24). The CLI (`Core.kt`) catches the exception, prints that one
line on stderr and exits 2 without an E-code; a failure of the environment (trace missing or
unreadable, output not writable) is outside the contract (REQ-E-6) and the CLI exits 1 with one
line `core: <ExceptionName>: <reason>` (`engine.md` §2.1, "Implementation envelope";
`conformance.md` §1). The Rattle engine's envelope is `V` itself, stated there (`Vec<u64>` arrays,
`--max-cells`, a trace over `10^18` bytes refused with exit 1).



## 2. Rattle notes

Rattle's own agent guidance was read before this spec was written:
`toolchain/rattle/AGENTS.md`; `skills/rattle/SKILL.md`; `skills/antt/SKILL.md`;
`rattle/docs/GUIDE.md`; and by heading only `rattle/docs/THREAT_MODEL.md`;
`skills/rattle/references/large.md`; `skills/rattle/references/lemmas.md` (the Floats section);
`rattle/tests/programs/cat` (its `src/main.rt` and `specs/Lib.antt`, claims about I/O).

What that guidance means for this spec:

1. **Values in clauses are ℕ / ℤ / List, not reals or floats.** A clause sees `u8…u64`/`usize` as
   `ℕ` (subtraction stopping at 0), `i32` as `ℤ`, a `Vec`/`[T; N]` as `List T`, a `&str` as the
   list of its bytes (`skills/rattle/SKILL.md`, "How clauses see values"; `rattle/docs/GUIDE.md`,
   "Contracts": "clauses work with mathematical values"). Hence `engine.md` §1 is written in ℕ
   with truncating subtraction, ℤ only where it says so, and `List` — never in ℝ or in doubles.
   `DEF-1` (cells as a `List`), `DEF-3` (`diff`, so no signed subtraction), `DEF-4`, `DEF-6` are
   list/natural definitions for this reason.
2. **Every `+`, `-`, `*`, `[i]`, `div`/`%` and `as` is a proof goal.** "Rattle doesn't check for
   overflows or out of bounds indices at run time. Instead, each of these operators creates a
   proof obligation" (`GUIDE.md`, "Operators need proofs"). Therefore the spec states the bounds
   that make every one of them provable: `WF` (`DEF-12`), the envelope `V` (`REQ-E-16`) and the
   inequality tree `L-7`; and the loop bounds of the reference algorithm are exactly the clipped
   box, so every index is in bounds (`PROP-11`, `L-5`). The Rattle implementation should compute
   index arithmetic in `u64`/`usize` (under `#![targets("x86_64-linux")]` a `usize` is 64-bit;
   without that first line each goal must also hold for a 32-bit `usize`, `SKILL.md`, "A whole
   crate"), and take the validated ranges as its `requires`.
3. **I/O is `#[unconfined]`, so the spec separates a pure function from the I/O shell.**
   `skills/rattle/SKILL.md`: "`println!` needs `#[unconfined]`, and then `main` can promise
   nothing. Put the contract on a function that it calls, or copy `cat`". `rattle/tests/programs/
   cat/src/main.rt` is the pattern: `#[never_panics] fn main() -> u8` with
   `ensures io { specs.Exits result (specs.all_calls io.log) }`, where `specs/Lib.antt` defines
   what is claimed about the system calls (`is_copying`, `Lags`, `Copying`, `Behind`, `IsDone`,
   `Exits`). Hence `engine.md`: the verified statement is about a **pure** `parse`/`compute`/
   `emit` (`PROP-1`…`PROP-9`), and about the shell only what `TB-7` states — "a contract about IO
   describes a program's system calls rather than what ends up on disk" (`THREAT_MODEL.md`); the
   pure functions are `#[total]`, `main` is `#[never_panics]` with an `io` contract, and nothing
   is claimed about bytes on disk. `PROP-10` is the composition. **As the tree stands (closed):** `main` and `errWrite` of `kcore/cli/src/main.rt` (97 lines) are **trusted, not
   proved** — the I/O shell is in the trusted base (TB-7); the pure `run()` (argument parsing,
   parse, checks, core, emit) is proved, and no claim rests on `Exits`, `IsProduced` or
   `IsRefused`.
4. **Specs that recur on lists prove most easily.** `SKILL.md`, "Invariants": "Over a slice or a
   `Vec`, `now.x-iterator` is the list of what `for x in` has left. Such loops are the easiest to
   prove, with a spec that recurs on the list." Hence `DEF-1` defines `cells` and `row` by
   structural recursion, `DEF-6` is a bounded quantification over the time list, and the
   reference algorithm is a `for` over the rows of a time in id order (a recursion on the row
   list). For the history counts the last-visit form (`DEF-7`) is the recursive state the proof
   needs (`L-2`).
5. **`for` loops over slices and ranges, not iterator chains or closures.** "Iterator chains,
   closures that capture `&mut`, `dyn`, `Cell` and match guards are hard to prove things about.
   Use `for` loops, generics, `&mut` and plain arms" (`SKILL.md`, "Rust habits that fail"). The
   reference algorithm is written with counted `for` loops over index ranges (no iterators, no
   closures, no `collect`); the Kotlin implementation may use whatever it likes.
6. **Panics abort, so errors are values, not panics.** "There is no unwinding, so a panic kills
   the process with `SIGILL`" (`GUIDE.md`, "Panics abort"). Hence `parse` returns a result value
   (`Ok` records or `Err` code — `PROP-8`, `PROP-9`), the settings checks return the `E20`–`E24`
   code, and the spec forbids panics on every input in `WF` and requires the error path to exit
   2 (4 for `E23`) with one line. Nothing in the engine uses `unsafe` or foreign code.
7. **x86-64 Linux only.** The claim is about `#![targets("x86_64-linux")]` and the x86-64/Linux
   model (`TB-2`). No other target is claimed.
8. **Definitions are shut; write the spec library with `abbrev pub`.** "A definition does not
   compute for its users … `abbrev f : …` unfolds everywhere. Use it for what a type must compute
   with" and "Write `abbrev pub`, also for recursive definitions, so that clauses can name it and
   tactics see inside" (`skills/antt/SKILL.md`, "Definitions are shut"; `skills/rattle/SKILL.md`,
   "`specs/Lib.antt`"). So `DEF-1`…`DEF-12` are meant to be `abbrev pub` definitions that clauses
   can name; the long properties go to `lemmas/` as AnTT lemmas that cite no goal.
9. **No floating point in the engine at all — which also sidesteps Rattle's float rules.** In a
   clause an `f64` is a `Float`, compared with `le x y ≡ true`, computed with `add binary64 x y`;
   "the default tactic knows no float laws, and `grind` runs out of steps if it unfolds an
   operation" (`skills/rattle/references/lemmas.md`, "Floats"). `engine.md` `REQ-E-14`/`PROP-15`
   put every float outside the engine, so no float law is needed in the proof.
10. **Trust and the shape of the claim.** `THREAT_MODEL.md`: specs cannot depend on `proofs/`,
    proofs cannot add axioms or holes, "a contract can say less than it appears to", e.g. `Some
    LIMIT` in a clause's pattern binds a variable (`SKILL.md`: "A name in a clause's pattern binds
    a variable, so `Some LIMIT ↦ ..` matches anything. Write `result ≡ Some types.LIMIT`"). So the
    spec writes every constant explicitly (`W·L`, `10^6`, the golden values) and never relies on
    a pattern-bound name; the AnTT `specs/` library is reviewed line by line as `TB-3`; and
    `rattle/docs/THREAT_MODEL.md`'s guarantees (no UB, the `main` contract, termination if
    `total`) are exactly `PROP-9`/`PROP-10`.
11. **Write the plain version first; put the mathematics in AnTT lemmas.**
    `skills/rattle/references/large.md`: settle the claim first, write the plain version that
    follows the spec function by function, and "put the mathematics in AnTT lemmas that cite no
    goal, so that answers are a line or two". `engine.md` §3 is that plain version; `L-1`…`L-8`
    are the lemmas to state first.

### An illustrative AnTT fragment (not type-checked)

This fragment shows the intended shape of `specs/Lib.antt` for `DEF-1`…`DEF-3`; it follows the
imports block of `SKILL.md` and is **illustrative only** — it has not been checked, because the
Rattle compiler is not built in this container (building takes hours).

```antt
-- imports as in skills/rattle/SKILL.md (Prim.Native.Nat, RattleGenerated.Prelude, std.List.Path …)

abbrev pub diff : ℕ → ℕ → ℕ
diff a b = cond (leb b a) (a - b) (b - a)

abbrev pub inG : (W L : ℕ) → ℕ × ℕ → Type 0
inG W L c = (c.0 < W) × (c.1 < L)

abbrev pub inDisk : (r : ℕ) → ℕ × ℕ → ℕ × ℕ → Type 0
inDisk r a c = diff c.0 a.0 * diff c.0 a.0 + diff c.1 a.1 * diff c.1 a.1 ≤ r * r

abbrev pub row : (W : ℕ) → (l : ℕ) → List (ℕ × ℕ)
row zero _ = []
row (suc w) l = row w l ++ [ (w, l) ]

abbrev pub cells : (W : ℕ) → (L : ℕ) → List (ℕ × ℕ)
cells W zero = []
cells W (suc l) = cells W l ++ row W l
```

12. **The reach column does not change the float story.** `kvtrace 2` adds one integer column
    (`reach_cm`, ≤ 10^8); the engine's `reach` predicate is DEF-13, an integer comparison
    `d2 ≤ (R·R) div 10^4` with `R·R ≤ 10^16 < 2^54` (L-9). The E25, E26 and E27 checks are integer
    comparisons too, made `requires`/error returns. The reach is drawn outside the proof
    (`range-models.md` §5); the driver and the reach layer are unverified code. **The `reach` model
    itself is outside the proof:** the proved engine implements the fixed-radius
    model (`--range disk` on `kvtrace 1`) only; the Rattle build parses `kvtrace 2` and validates
    the column and then refuses the model (`Refusal::Reach`, exit 1), and the `reach` model is
    implemented and tested in the Kotlin engine only (PROP-20).

## 3. AnTT transcription checklist (from `engine.md` §1)

| This spec | AnTT | Note |
|---|---|---|
| `inG`, `G` | `abbrev pub inG` returning `Type 0`; a set is its predicate | no set type is needed |
| `diff` | `ℕ` subtraction guarded by `leb` (`cond`) | truncating `-` of ℕ is not the absolute difference |
| `inDisk` | `ℕ` multiplication and `≤` | every square fits (`L-7`), so the goals are arithmetic |
| `cells`, `row` | structural recursion on `L` and `W` | prove with `length` lemmas in `lemmas/` |
| `anchor` | `(x div 100, y div 100)` — `◌/◌` with the literal 100 | `div` needs the divisor non-zero: it is a literal |
| `S`, `U`, `Wset` | predicates, bounded `∃` over `k < N` / `lo(t) ≤ s ≤ t` | the bounds are the WF bounds |
| `last` | recursion on `t` | the form `L-2` is about |
| `u`, `w` | `length (filter P (cells W L))` | `native.List` `filter`/`length` |
| `abs(·)` | a record of lists and numbers | `emit` is `DEF-11`, a separate pure function |
| `WF` | a record of `Type 0` fields (or a `Σ`) | the `requires` of every function |

Kotlin tests check the same properties (the `Checked by` column of `PROP-1`…`PROP-19`), so the
proof and the twin are held to the same numbered statements.
