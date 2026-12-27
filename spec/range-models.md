# Range models

    spec 1.0.0

A **range model** decides which cells a device at a position covers. The engine's contract
(`engine.md` DEF-10) takes a range model as an integer predicate. This chapter defines the five
models, which of them can be an integer predicate (and so are inside the engine
contract), which need randomness, and how that randomness is placed **outside** the engine and
carried in the trace (§5, the reach layer).

A range model is selected with the engine's `--range` option.

## 1. Three readings of "covered"

For a link success probability `p_s(d) ∈ [0, 1]` at lattice distance `d` metres (`d` is the
Euclidean distance between the device's anchor and the cell's lattice point, so
`d = √d2` with `d2` of `engine.md` DEF-3):

- **(A) Expected-coverage field** — deterministic. A cell at time `t` has coverage probability
  `q_t(i,j) = 1 − Π_k (1 − p_s(d_ij(c_k(t))))`; the metric is the mean of `q`. Not chosen
  (it must visit the whole support of `p_s`).
- **(B) Probability threshold `p_min`** — deterministic. A cell is covered iff
  `p_s(d) ≥ p_min` for some device; because `p_s` is non-increasing this is a disk of radius
  `r_{p_min} = sup{ d : p_s(d) ≥ p_min }`. This is exactly the engine's contract with the disk
  radius replaced by `r_{p_min}`.
- **(C) Sampled reach per (device, step)** — random. For every (device, time step) draw a reach
  `R_{k,t} ≥ 0` with `P(R_{k,t} ≥ d) = p_s(d)`; the cell is covered iff `d ≤ R_{k,t}`.

**DEF-R-1 (link probability and sampled reach).** A range model is a pair: a non-increasing
function `p_s : [0, ∞) → [0, 1]` with `p_s(0) = 1`, and, for reading (C), a sampler of `R` with
`P(R ≥ d) = p_s(d)`. The engine implements the disk (DEF-R-2) and, through the reach column of a
`kvtrace 2` trace, reading (C) as the integer predicate `reach` (DEF-R-8, `engine.md` DEF-13);
reading (A) and the bisection of reading (B) are defined here and are not in the engine.

## 2. The five models

### DEF-R-2 — `Disk` (deterministic; the engine's model)

```
p_s(d) = 1 if d ≤ r, else 0          r = the engine's --radius-m, an integer
```

Parameters: none of its own (the radius is `--radius-m`, `engine.md` REQ-E-4). `isDeterministic =
true`; no random draw. As an engine predicate this is `engine.md` DEF-3 exactly:
`box = (ax − r, ax + r, ay − r, ay + r)`, `covers = inDisk(r, (ax, ay), ·)`. `r = 0` is the single
cell `(ax, ay)` when it is in `G`.

### DEF-R-3 — `QuasiUnitDisk` (deterministic iff the annulus is degenerate)

```
p_s(d) = 1 if d ≤ rInner;  annulusProbability if rInner < d ≤ rOuter;  0 if d > rOuter
```

Parameters: `rOuter` (required, `> 0`), `rInner` (default `rOuter / 2`, `0 ≤ rInner ≤ rOuter`),
`annulusProbability` (default 0.5, `0 ≤ p ≤ 1`). `isDeterministic` is true iff
`annulusProbability ∈ {0, 1}` or `rInner = rOuter`; then the model is a disk of radius
`rOuter` (p = 1) or `rInner` (p = 0), in whole metres only if those radii are integers.
Otherwise the model **needs randomness**: one uniform draw per (device, step), `u = uniform01`
of the device's reach stream (`prng.md` DEF-P-3, §5); the reach is `rOuter` if
`u < annulusProbability`, else `rInner`. Background: the d-QUDG of Kuhn et al. 2004
(DOI 10.1145/1022630.1022634, §2 Definition 2.1) leaves the annulus undetermined; this model
gives the annulus edge the probability `annulusProbability`.

### DEF-R-4 — `LogDistance` (log-distance path loss with log-normal shadowing; needs randomness unless σ = 0)

```
PL̄(d)  = plAt1mDb + 10·pathLossExponent·log10(d / d0)                 (dB)
γ      = txPowerDbm − sensitivityDbm
p_s(d) = Q((PL̄(d) − γ) / shadowingSigmaDb),   Q(x) = 0.5·erfc(x/√2)
r50    = d0 · 10^((γ − plAt1mDb) / (10·pathLossExponent))
```

Parameters: `plAt1mDb`, `pathLossExponent` (`> 0`), `shadowingSigmaDb` (`≥ 0`), `txPowerDbm`
(default 0.0), `sensitivityDbm` (default −96.0), `d0` (default 1.0, `> 0`). `linkProbability(0) = 1`.
`r50 = d0 · expFixed(((γ − plAt1mDb) / (10·n)) · LN10)` with `γ = txPowerDbm − sensitivityDbm`
(binary64, in this order; `n = pathLossExponent`). `shadowingSigmaDb = 0` gives the hard disk of
radius `r50` (deterministic). Otherwise the model **needs randomness**: one standard normal `z`
per (device, step) drawn by `prng.md` DEF-P-6 (`normal`: one `normalPair` call, ≥ 2 `uniform01`
draws), and `R = r50 · exp10((0.0 − σ·z) / (10·n))` with `exp10(x) = expFixed(x·LN10)`
(`prng.md` DEF-P-10) — the inverse-CDF sampler of §5.1.

### DEF-R-5 — `Fading` (Rayleigh / Rician fading; always random)

```
θ(d)   = 10^((PL̄(d) − γ) / 10) = (d / r50)^pathLossExponent
Rayleigh (K = 0):   p_s(d) = exp(−θ(d))
Rician   (K > 0):   p_s(d) = Q1(√(2K), √(2(K+1)·θ(d)))
```

`Q1(a, b) = ∫_b^∞ x·exp(−(x² + a²)/2)·I0(a·x) dx` (first-order Marcum Q; Simon & Alouini 2005,
DOI 10.1002/0471715220). Parameters: `plAt1mDb`, `pathLossExponent`, optional `kFactorDb`
(absent ⇒ Rayleigh `K = 0`; `K = 10^(kFactorDb/10)`, `kFactorDb ≥ 0`), `txPowerDbm`,
`sensitivityDbm`. `isDeterministic = false` always. `Q1(0, b) = exp(−b²/2)`; `Q1(a, 0) = 1`.
Sampler (§5.1): two standard normals `z1, z2` from one
`normalPair` call (`prng.md` DEF-P-5); `G = (s1 + z1/s2)² + (z2/s2)²` with
`s1 = sqrt(K/(K+1))`, `s2 = sqrt(2(K+1))`, `K = exp10(kFactorDb/10)` (`K = 0` gives
`G = (z1² + z2²)/2`); `R = r50 · expFixed(logFixed(G)/n)` with
`r50 = expFixed(((γ − plAt1mDb) / (10·n)) · LN10)` (`d0 = 1`).

### DEF-R-6 — `Industrial24` (indoor industrial at 2.4 GHz; the `LogDistance` of DEF-R-4 with measured parameters; needs randomness unless σ = 0)

Parameters: `scenario ∈ {los, nlos}` (required), `frequencyGhz` (default 2.4, `> 0`),
`txPowerDbm` (0.0), `sensitivityDbm` (−96.0). Derived (Jaeckel et al. 2019, DOI
10.1109/VTCFall.2019.8891356, Table II, p. 5) — the coefficients of the "combined indoor
industrial" model:

| scenario | PLµ (dB) | PLγ (dB/decade f) | PLε (dB/decade d) | PLσ (dB) | SFδ (dB/decade f) |
|---|---|---|---|---|---|
| LOS | 36.3 | 19.5 | 18.3 | 1.8 | −0.3 |
| NLOS | 29.1 | 25.4 | 24.1 | 1.15 | 3.15 |

```
pathLossExponent = PLε/10                LOS 1.83   NLOS 2.41
plAt1mDb         = PLµ + PLγ·log10(f)    LOS 43.7141  NLOS 38.7574    at f = 2.4 GHz
shadowingSigmaDb = PLσ + SFδ·log10(f)    LOS 1.6859   NLOS 2.3477 dB at f = 2.4 GHz
```

(Recomputed here: `r50 = 719.702 m` (LOS), `237.253 m` (NLOS) at 2.4 GHz, γ = 96 dB.) `log10(f)`
is `logFixed(f) / LN10` (`prng.md`; at `f = 2.4`, `0.380211241711606`); the derived values at
2.4 GHz are the quoted ones to the digits given, and `r50` is computed by the formula of DEF-R-4
with these parameters (`r50 = 719.7024903619885`, `237.2529484226236` exactly).

### DEF-R-7 — the two deterministic readings as engine predicates (threshold and expected field)

**(B) Threshold predicate.** For a threshold `p_min ∈ (0, 1]`, let `R_cm` be the quantile reach
`r_{p_min}` expressed in whole centimetres (rounded **down**: `R_cm = ⌊100·r_{p_min}⌋`). Then a
cell at distance `d = √d2` is covered iff

```
d ≤ R_cm / 100     ⇔     10⁴·d2 ≤ R_cm²     ⇔     d2 ≤ (R_cm² div 10⁴)
```

so the engine predicate is a **disk** with `Q = R_cm² div 10⁴` and `covers = d2 ≤ Q` (integer
arithmetic only, `Q ≤ 10^16 < 2^54` for `R_cm ≤ 10^8`). It is the disk of DEF-3 when `Q = r²`.

**(A) Expected field.** `q_t(i,j) = 1 − Π_k (1 − p_s(d_ij(c_k(t))))` and its history version
`q_t^K = 1 − Π_{s=lo(t)}^{t} (1 − q_s)`; the metric is `100/(W·L) · Σ_{i,j}` of `q` (mean over
`t = K…T` for `K ≥ 1`). This needs a real-valued product per cell and is **not** an integer
predicate; it is outside the engine contract of this version (it would put floating point in the
engine).

## 3. Requirements

**REQ-R-1 (names).** The model names are exactly `disk` (engine option value, lower case),
`QuasiUnitDisk`, `LogDistance`, `Fading`, `Industrial24`, and `reach` for the engine's
per-row model of DEF-R-8. Matching is exact and case-sensitive. The engine
accepts `disk` and `reach`; any other `--range` name is `E23`, exit 4 (REQ-E-2). A sampled model
of the first list is evaluated outside the engine by the reach layer (§5) and reaches the engine
as the `reach` model.

**REQ-R-2 (determinism flag).** A model MUST declare whether it is deterministic. `Disk` is
deterministic. `QuasiUnitDisk` is deterministic iff `annulusProbability ∈ {0, 1}` or
`rInner = rOuter`. `LogDistance` and `Industrial24` are deterministic iff
`shadowingSigmaDb = 0`. `Fading` is never deterministic. A deterministic model MUST consume no
random draw.

**REQ-R-3 (parameter validation).** A model MUST reject (with a message naming the key) a
parameter outside its constraint: `rInner ∈ [0, rOuter]`, `rOuter > 0`,
`annulusProbability ∈ [0, 1]`; `shadowingSigmaDb ≥ 0`, `pathLossExponent > 0`, `d0 > 0`;
`kFactorDb ≥ 0`; `frequencyGhz > 0`; `scenario ∈ {los, nlos}`; all numbers finite; an unknown
key is an error.

**REQ-R-4 (monotonicity).** `p_s` MUST be non-increasing in `d` and `p_s(0) = 1`; a sampled reach
MUST be clamped to `[0, maxReach]` with `maxReach = hypot(W, L)`.

**REQ-R-5 (quantile reach).** The deterministic threshold reach `r_{p_min}` is
`sup{ d ∈ [0, maxReach] : p_s(d) ≥ p_min }`, computed by bisection (96 iterations on
`[0, maxReach]`, `mid = (lo + hi)/2`, if `p_s(mid) ≥ p_min` then `lo = mid` else `hi = mid`) when
no closed form is used. For `LogDistance` with σ = 0 the closed form is `r_{p_min} = r50`; for
`Disk` it is `r`; for `QuasiUnitDisk` it is `rOuter` if `p_min ≤ annulusProbability` else
`rInner` (for `p_min ≤ 1`).

**REQ-R-6 (sampling order and draw counts).** A sampled model MUST draw exactly one reach per
(device, time step). Device `k` draws from its reach stream `seed(seed, 2^63 + k)` (`prng.md`
REQ-P-1) in the order `t = 1 … T`; the streams of different devices are independent, so the order
across devices does not matter (REQ-P-2). Draws per (device, step): `QuasiUnitDisk` one
`uniform01` (`prng.md` DEF-P-3); `LogDistance` and `Industrial24` one `normal` (DEF-P-6: one
`normalPair` call, second value discarded); `Fading` one `normalPair` (DEF-P-5: `z1, z2`). The
samplers are the exact expressions of §5.1.

**REQ-R-7 (where the randomness comes from — decided: outside the engine).** The engine has no
RNG (PROP-15, TB-5). The randomness of a sampled model MUST come from the reach layer (§5): the
reach of each (t, id) is drawn with `prng.md` on the device's reach stream, quantised to integer
centimetres and written into column `reach_cm` of a `kvtrace 2` trace (`trace-format.md` §8); the
engine reads the column as the integer predicate `reach` (DEF-R-8, `engine.md` DEF-13). No
sampled model draws inside the engine. The engine has no floating
point.

**REQ-R-8 (engine contract).** The engine MUST implement `disk` (the integer predicate
of DEF-R-2, on a `kvtrace 1` trace; outputs of `engine.md` REQ-E-9…REQ-E-12 with `radius_m=<r>`)
and `reach` (DEF-R-8 = `engine.md` DEF-13, on a `kvtrace 2` trace; outputs of REQ-E-28). A
`--range` name other than `disk` or `reach` MUST be refused with `E23`, exit 4.

**REQ-R-9 (output header for a non-disk model).** Defined for `reach`: the v2
files of `engine.md` REQ-E-28 (`koverage-coverage-series v2`, `koverage-coverage-summary v2`, a
`range=reach` line in place of `radius_m`; the reach has no parameters of its own because it is
per row and lives in the trace).

## 4. Test vectors (√ = recomputed)

| ID | Model | Setup | Expected |
|---|---|---|---|
| RM1 | Disk | `r = 50`: `p_s` at d = 0, 49.999, 50, 50.0001, 100 | 1, 1, 1, 0, 0 |
| RM2 | QuasiUnitDisk | `rInner = 100, rOuter = 200, p = 0.4`: `p_s` at d = 0, 100, 100.0001, 150, 200, 200.0001 | 1, 1, 0.4, 0.4, 0.4, 0 |
| RM4 √ | LogDistance | LDPL-A = (40, 2.5, 4, 0, −96, 1); `p_s` at d = 50, 100, r50, 200, 300, 500, 1000 | 0.999639462, 0.933192799, 0.5, 0.351439330, 0.0691691042, 0.00206170844, 1.01708324e−6 |
| RM5 √ | LogDistance | `r50 = d0·10^(M/(10n))`, M = 56 dB | `r50 = 173.780083 m` |
| RM9 | Fading | `Δ = PL̄ − γ` = −6, −3, 0, 3, 6 dB, K = 0, 2, 4, 10 (linear) | 4×5 table; K = 0 equals `exp(−θ)` |
| RM12 √ | Industrial24 | `nlos`, 2.4 GHz, 0 dBm, −96 dBm | `plAt1mDb = 38.7574`, `n = 2.41`, `σ = 2.3477`, `r50 = 237.253 m`; `los`: 43.7141, 1.83, 1.6859, 719.702 m |
| RM13 | reach 0 | reach 0 covers 1 cell | exact |
| RM14 | LogDistance, σ = 0 | `(40, 2.5, 0, 0, −96, 1)` = `Disk(r50)` | identical `p_s`, deterministic |

The probabilistic tests (RM7, RM8, RM10: sample counts, moments, χ²) and the statistical
coverage tests (RM3, RM6, RM18) are not part of this repository. The engine's sampled reading is
the integer predicate `reach` of DEF-R-8 (`engine.md` DEF-13); its tests are TC-70 and TC-72 of
`conformance.md`, and the sampler vectors are RM15–RM19 in §5.

## 5. The reach layer

**Why it is outside.** The sampling of a range model
stays out of the engine: the reach of each (device, time step) is drawn by the generator/driver
layer with the published PRNG and carried to the engine as an integer number of centimetres in a
`kvtrace 2` column. The engine stays integer, deterministic and free of a PRNG (`engine.md`
DEF-13, PROP-15, PROP-20). A column was chosen over a companion file because the reach belongs
to a row: the trace stays the single input, the row order defines the order of the reaches,
`trace_sha256` pins the reach values, and a corpus trace is one file.

**DEF-R-8 (the reach layer; the reach predicate).** A **reach layer** is the function that turns
a `kvtrace 1` trace into a `kvtrace 2` trace for a model and its parameters. With `seed` the
trace metadata seed, `seed64` its 64-bit two's-complement pattern, `N` devices and `T` steps:

```
for k = 0 … N−1:                                  # device id
    st = seed(seed64, 2^63 + k)                   # prng.md DEF-P-2; the reach stream (REQ-P-1)
    for t = 1 … T:
        (R ; st) = sampler_model(st; params)      # §5.1: one reach in metres (binary64)
        cm = floor(100.0 · R)                     # binary64 product, then floor
        reach_cm(t, k) = min(10^8, max(0, cm))    # clamp to the column bound
```

The layer writes a `kvtrace 2` file (`trace-format.md` §8): line 1 `kvtrace 2`, the metadata of
the input trace plus `reach_model=<model>` (REQ-T-21), the header `t,id,x_cm,y_cm,reach_cm`, and
the input rows in the same order with `reach_cm(t, k)` appended. Positions are not changed. The
layer consumes no draw other than those of the reach streams, so the positions of a trace are the
same whether the range model is `disk` or sampled.

**REQ-R-10 (the reach layer's draws).** A reach layer MUST use only the functions of `prng.md`,
the streams of REQ-R-6 and the exact expressions of §5.1; the quantisation
`reach_cm = min(10^8, max(0, floor(100.0·R)))`; and no library `log`, `exp`, `pow`, `hypot`,
`sin` or `cos`.

**REQ-R-11 (reach layer in the driver).** The experiment driver (`experiment-driver.md`) applies
the reach layer when `rangeModel` is a sampled model. The reach layer belongs to the unverified
generator/driver layer: it is not under the theorem of `engine.md` §5.

### 5.1 The samplers (exact expressions)

All operations are binary64 in the order written; `expFixed`, `logFixed`, `exp10` and the
constant `LN10` are `prng.md` DEF-P-8…DEF-P-10; `gamma = txPowerDbm − sensitivityDbm`;
`n = pathLossExponent`. The `r50` of `LogDistance` and `Industrial24`:

```
e   = (gamma − plAt1mDb) / (10.0 · n)
r50 = d0 · expFixed(e · LN10)
```

| Model | Draw (one per device, step) | Reach `R` |
|---|---|---|
| `QuasiUnitDisk` | `u = uniform01(st)` | `R = rOuter` if `u < annulusProbability`, else `R = rInner` (the parameter value, unchanged) |
| `LogDistance` | `z = normal(st)` | `a = shadowingSigmaDb · z`; `tt = (0.0 − a) / (10.0 · n)`; `R = r50 · expFixed(tt · LN10)` |
| `Industrial24` | as `LogDistance` | as `LogDistance`, with the derived `plAt1mDb`, `n`, `shadowingSigmaDb` of DEF-R-6 |
| `Fading` | `(z1, z2) = normalPair(st)` | `K = 0` without `kFactorDb`, else `K = expFixed((kFactorDb / 10.0) · LN10)`; `s1 = sqrt(K / (K + 1.0))`; `s2 = sqrt(2.0 · (K + 1.0))`; `o = z1 / s2`; `p = z2 / s2`; `q = s1 + o`; `G = q·q + p·p`; `R = r50 · expFixed(logFixed(G) / n)` with `d0 = 1` |

**Test vectors RM15–RM19.** `seed = 42`, device 0, reach stream `seed(42, 2^63)`:

| ID | Model and parameters | Draw at `t` | `R` (binary64, bits) | `reach_cm` |
|---|---|---|---|---|
| RM15 | `QuasiUnitDisk`, `rOuter=200, rInner=100, annulusProbability=0.4` | `t = 1`: u = 0.9423220530655343 (`3fee27809406e9da`) | 100.0 | 10000 |
| RM15 | same | `t = 4`: u = 0.08202638129002893 | 200.0 | 20000 |
| RM16 | `LogDistance` LDPL-A: `plAt1mDb=40, n=2.5, shadowingSigmaDb=4, txPowerDbm=0, sensitivityDbm=−96, d0=1`; `r50 = 173.7800828749377` (`4065b8f6705c80de`) | `t = 1`: z = 0.6522529318455298 (`3fe4df418a5fe4b3`); `tt = −0.10436046909528476` (`bfbab75e21c26c6a`) | 136.65940669427067 (`40611519dc1154fe`) | 13665 |
| RM16 | same | `t = 2`: z = 0.13630436367436896 | 165.26896290241524 | 16526 |
| RM16 | same | `t = 3`: z = 0.6494192722782236 | 136.80214797468585 | 13680 |
| RM17 | `Fading` (`kFactorDb=2`), `plAt1mDb=40, n=2.5, tx=0, sens=−96`: `K = 1.5848931924611136` (`3ff95bb8f6d46053`), `s1 = 0.7830305359008313`, `s2 = 2.273716425793293` | `t = 1`: z1 = 0.6522529318455298, z2 = −0.10723877106562311 (`bfbb740006970fa3`); `G = 1.1469040276090257` (`3ff259b809a3b401`) | 183.57385629751883 (`4066f25d07e1ce4e`) | 18357 |
| RM17 | same | `t = 2`: z1 = 0.13630436367436896, z2 = −0.800649416725989; `G = 0.8346098112940759` | 161.65658285364296 | 16165 |
| RM18 | `Fading` Rayleigh (no `kFactorDb`), same other parameters | `t = 1`: the same z1, z2 as RM17; `G = 0.2184670205603772` | 94.57021019943055 | 9457 |
| RM19 | `Industrial24`, `nlos`, 2.4 GHz, `tx=0, sens=−96`: `plAt1mDb=38.7574, n=2.41, shadowingSigmaDb=2.3477`; `r50 = 237.2529484226236` (`406da818274a57c8`) | `t = 1`: z = 0.6522529318455298; `t = 2`: z = 0.13630436367436896 | — | 20496 (t=1), 23010 (t=2) |
