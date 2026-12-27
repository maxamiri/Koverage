# Conformance

    spec 1.0.0

What it means for an implementation (engine, generator, converter, driver) to conform to this
spec, the golden example with its exact numbers, the test-case table, the corpus, and the
reference lines of the generators (§7).

## 1. What conformance means

- **C-1 (every requirement).** A conforming engine MUST satisfy every `REQ-E-n` and the parser
  requirements `REQ-T-n`, and MUST implement `DEF-1…DEF-13` as its contract. A conforming
  generator MUST satisfy every rule of its chapter and `REQ-P-1…REQ-P-6` (`prng.md`). A
  conforming driver MUST satisfy every `REQ-D-n` (`experiment-driver.md`). A conformance statement
  lists each requirement and how it is met; a requirement that is not met makes the
  implementation non-conforming, not "conforming except".
- **C-2 (byte identity of the two engines).** The Kotlin engine and the Rattle engine MUST
  produce byte-identical `<prefix>.series.csv` and `<prefix>.summary.csv` on every successful
  case of the agreement corpus **that both engines implement**, and the same exit code and the
  same error code on every failing case (REQ-E-6, REQ-E-7). The comparison is the SHA-256 of each
  file; there is nothing to normalise (all-integer ASCII, fixed header). The `reach` model of a
  `kvtrace 2` trace is implemented in the Kotlin engine only and is outside the proof: the Rattle build parses `kvtrace 2`, validates the column (`E13`) and the
  version/range checks (`E27`), and refuses the model with exit 1 (`core: the reach model is not
  implemented in this build`); those cases are recorded `notcovered` by the harness (`run.py
  --rattle-not-covered`), neither agreement nor disagreement.
- **C-3 (golden example).** Both engines MUST reproduce the golden example of §2 to the byte.
- **C-4 (tests).** Both engines MUST pass the test cases of §3 at their stated tolerances; a
  tolerance is 0 (exact) unless the row states one.
- **C-5 (corpus).** The agreement corpus of §4 MUST be run in full; 100 % agreement on every case
  that both implementations implement (the `reach` cases of class F are not covered by the Rattle
  build: C-2).
- **C-6 (spec version).** A conformance claim names the spec version it was made against. A new
  version of the spec voids earlier claims until the corpus is re-run (README, the change rule).
- **C-7 (no silent change).** A disagreement is never closed by loosening the comparison, dropping
  a case or changing an expected value, except with a written reason in `repro/<slug>/README.md`
  that has been reviewed (triage in §5).
- **C-8 (generators).** A conforming generator MUST produce a canonical trace (REQ-T-1…REQ-T-14,
  REQ-T-19…REQ-T-22), MUST draw only through `prng.md` (`REQ-P-1…REQ-P-9`; `rng =
  xoshiro256starstar-1.0`), MUST reproduce the known-answer tests TC-64…TC-67, and MUST pass the
  statistical and round-trip tests of its chapter. **Bit-reproducibility:** a generator's trace
  MUST reproduce bit for bit. For a Kotlin generator this holds on any machine, because its `sin`
  and `cos` are `StrictMath.sin`/`StrictMath.cos` (REQ-P-7) and every other non-basic function is
  one of `prng.md` (`logFixed`, `expFixed`, `sqrt`); for the Python IKTM generator it holds
  within the pinned worker image its `source` names (REQ-P-9), and no claim is made across
  images. Agreement between two implementations of one generator is **not** claimed: each
  generator exists once (one Kotlin model class, or the Python IKTM script); the two
  implementations of this spec are the two engines (C-2).

**Implementation envelope (informative).** The envelope `V` of `engine.md` REQ-E-16 is the
mathematical one and is unchanged. An implementation may accept less. The Kotlin reference of
this spec keeps `last` as an `IntArray(W·L)` (`IMPLEMENTING.md` §1), so its implementation
envelope is `V` together with `W·L ≤ 2^31 − 1 = 2 147 483 647` cells. The Kotlin core
(`CoverageCore.kt`, `Engine.init`) checks it with `require(totalCells <= Int.MAX_VALUE)` and
throws `IllegalArgumentException` (`the grid <W>x<L> = <W·L> cells exceeds the IntArray limit`);
that is not one of the codes E20–E27. The CLI (`Core.kt`) catches that exception, prints that
one line on stderr and exits **2**, without an E-code (`engine.md` §2.1, "Implementation
envelope"; TC-87 (f)); a failure of the environment is outside the contract (REQ-E-6) and the
CLI exits 1 with one line `core: <ExceptionName>: <reason>`. With the default
`--max-cells 100000000` (REQ-E-24) the limit cannot be reached, so it bites only when
`--max-cells` is set above `2^31 − 1`. TC-12 and
TC-30 (`W·L = 2 500 000 000`) are therefore arithmetic tests of the `Long` summary arithmetic
(`CoverageCore.percentNum`, `CoverageCore.percentDen`), not runs over a grid of that size. The
Rattle engine's envelope is `V` itself: its `last` and `bucket` arrays are 64-bit (`Vec<u64>`,
8 bytes per cell), so it has no `2^31 − 1` limit; the `--max-cells` check (REQ-E-24, default
100 000 000, at most `2^49 − 1`) bounds the grid and the machine's memory bounds the run; a trace
of more than `10^18` bytes is refused with exit 1 (`core: the trace is too large`).

## 2. Golden example

The golden trace is a `kvtrace 1` trace: 218 bytes, SHA-256
`508412c019fc9c5af646842c7e18f47bad046f892e505324265979808282f4d9`,
`config_sha256` = `427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b` (the pseudo-line
`1,10,10,2,0,hand,0,0,0,none,-1,`), `params` empty:

```
kvtrace 1
area=10x10
config_sha256=427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b
devices=1
dt=1
duration=2
generator=hand
generator_version=1
params=
seed=none
t,id,x_cm,y_cm
1,0,250,550
2,0,300,600
```

Run with `--area 10x10 --radius-m 1`. Anchors: `(2,5)` and `(3,6)`. The two disks are
`(2,5) = {(1,5),(2,4),(2,5),(2,6),(3,5)}` and `(3,6) = {(2,6),(3,5),(3,6),(3,7),(4,6)}`; they share
`(2,6)` and `(3,5)`; so `I(1) = I(2) = 5`, `u(2) = 8`.

| `--history` | series rows | summary `mode`, `window_sum`, `window_count`, `final_union_cells`, `percent_num`/`percent_den` | series SHA-256 | summary SHA-256 |
|---|---|---|---|---|
| −1 | `1,5,5` / `2,5,8` | union, 8, 1, 8, 800/100 | `fb7e5453626c9427f4f8eb49b45d96d72caabf0f0e45f364b1cae60ca2b757ee` | `82f56b2a55bcf53a42905995f3c504259e022a1f90d55553b0fe508c0e8d2d1f` |
| 1 | `1,5,5` / `2,5,5` | window_mean, 10, 2, 8, 1000/200 | `ca7b2280a6087b9ff9f23ca7f4e1f3a9a8bf71299996018475d71e06aed0b0a3` | `5b171e0d6e2ee7c7d2244087ac0a2f0da8be76d44686fe411d822301051f22de` |
| 2 | `1,5,5` / `2,5,8` | window_mean, 8, 1, 8, 800/100 | `e4df362925a824f2a91260864def51fa775260b3ea01e64ccc39c1962081dbb3` | `83ffa67ae7e0eadc948963188d117126f1ec5418c070b68bb8b0efb74d032786` |

Full expected files (bytes; each file ends with a final LF):

`--history -1`, series (181 bytes):
```
koverage-coverage-series v1
trace_sha256=508412c019fc9c5af646842c7e18f47bad046f892e505324265979808282f4d9
area=10x10
radius_m=1
history=-1
t,covered_cells,history_cells
1,5,5
2,5,8
```
`--history -1`, summary (258 bytes):
```
koverage-coverage-summary v1
trace_sha256=508412c019fc9c5af646842c7e18f47bad046f892e505324265979808282f4d9
area=10x10
radius_m=1
history=-1
duration=2
total_cells=100
mode=union
window_sum=8
window_count=1
final_union_cells=8
percent_num=800
percent_den=100
```
`--history 1`, series (180 bytes) differs only in `history=1` and the last row `2,5,5`; its summary
(265 bytes) has `mode=window_mean`, `window_sum=10`, `window_count=2`, `percent_num=1000`,
`percent_den=200`. `--history 2`, series (180 bytes) has `history=2` and the rows `1,5,5` /
`2,5,8`; its summary (263 bytes) has `mode=window_mean`, `window_sum=8`, `window_count=1`,
`percent_num=800`, `percent_den=100`, `history=2`.

### 2.1 The `kvtrace 2` example (reach model)

The same hand-made trace with a reach column — 257 bytes, SHA-256
`f19bb2ff7347e12ad068ce834c76183990acc3db86d1e533dda298453eb1f8f3`:

```
kvtrace 2
area=10x10
config_sha256=427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b
devices=1
dt=1
duration=2
generator=hand
generator_version=1
params=
reach_model=LogDistance
seed=none
t,id,x_cm,y_cm,reach_cm
1,0,250,550,150
2,0,300,600,0
```

Run with `--area 10x10 --history -1` (the range model is `reach`, the default for a `kvtrace 2`
trace; no `--radius-m`). Row 1: anchor `(2,5)`, `R = 150`, `Q = (150·150) div 10^4 = 2`, so the
cells with `d2 ≤ 2` are the nine `(1,4),(1,5),(1,6),(2,4),(2,5),(2,6),(3,4),(3,5),(3,6)`;
`I(1) = 9`. Row 2: anchor `(3,6)`, `R = 0`, `Q = 0`: the single cell `(3,6)`; `I(2) = 1`;
`u(2) = 9`. Series (`koverage-coverage-series v2`, 182 bytes, SHA-256
`377f7f6c7f6b7eb01e2f5a0bf15c0aff4a3a6949f87def50b75123bcdf9dd1eb`):

```
koverage-coverage-series v2
trace_sha256=f19bb2ff7347e12ad068ce834c76183990acc3db86d1e533dda298453eb1f8f3
area=10x10
range=reach
history=-1
t,covered_cells,history_cells
1,9,9
2,1,9
```

Summary (`koverage-coverage-summary v2`, 259 bytes, SHA-256
`c71459b5991c30abe8675acfdff24a5f940e32cdb3225db65bfabca120305466`):

```
koverage-coverage-summary v2
trace_sha256=f19bb2ff7347e12ad068ce834c76183990acc3db86d1e533dda298453eb1f8f3
area=10x10
range=reach
history=-1
duration=2
total_cells=100
mode=union
window_sum=9
window_count=1
final_union_cells=9
percent_num=900
percent_den=100
```

With `reach_cm = 100` in both rows instead of `150` and `0`, the run gives the golden `disk`
result with `r = 1` (series rows `1,5,5` / `2,5,8`, `u(2) = 8`): L-9.

## 3. Test-case table

Tolerances are 0 (exact) unless a row states one. "CM" = engine. The source column gives the test
ID of the vault spec the case comes from.

### 3.1 Engine vectors

| ID | What | Setup | Expected |
|---|---|---|---|
| TC-1 | golden trace bytes | the 218 bytes of §2 | SHA-256 `508412c0…f4d9`; 218 bytes; `config_sha256` as §2 |
| TC-2 | golden, `K = −1` | §2, `--area 10x10 --radius-m 1 --history -1` | the two files of §2, SHAs `fb7e5453…`, `82f56b2a…` |
| TC-3 | golden, `K = 1` | as TC-2, `--history 1` | `ca7b2280…`, `5b171e0d…` |
| TC-4 | golden, `K = 2` | as TC-2, `--history 2` | `e4df3629…`, `83ffa67a…` |
| TC-5 | lattice disk count `N(r)` | `r = 0,1,2,3,5,10,20,50,100,150,200`; formula `4r+1+4Σ isqrt(r²−k²)` | 1, 5, 13, 29, 81, 317, 1257, 7845, 31417, 70681, 125629 |
| TC-6 | boundary anchors, 10×10, `r = 1`, one row each | `(1000,550)`, `999,550`, `(100,550)`, `(1000,1000)`, `(0,0)` | 1, 4, 5, 0, 3 cells |
| TC-7 | 5000×5000, `r = 50`, anchors | `(2500,2500)`, `(0,0)`, `(5000,2500)` | 7845, 2012, 3872 cells |
| TC-8 | golden cell sets | anchors `(2,5)`, `(3,6)` on 10×10, `r = 1` | each 5 cells; shared `(2,6)`, `(3,5)`; union 8 |
| TC-9 | radius sweep at the centre | 5000×5000, anchor `(2500,2500)`, `r = 0,1,2,3,5,10,20,50,100,150,200` | `N(r)` of TC-5 (unclipped, `r ≤ 2500`) |
| TC-10 | window aging | 5×1 strip, `r = 0`, rows `(0,50)`, `(100,50)`, `(200,50)`, `K ∈ {1,2,3,−1}` | history_cells 1,1,1 / 1,2,2 / 1,2,3 / 1,2,3; window_sum 3, 4, 3; counts 3, 2, 1 |
| TC-11 | coincident devices | golden rows duplicated as 3 devices at the same position; two devices at `(250,550)` and `(300,600)` in one time | same counts as one device per position |
| TC-12 | 64-bit arithmetic | `W = L = 50 000` (`total_cells = 2 500 000 000`); `u_T = 10⁹`; arithmetic test (§1, implementation envelope) | `percent_num = 100 000 000 000`, `percent_den = 2 500 000 000`; no 32-bit overflow |
| TC-13 | empty inputs | (N=0,T=0), (N=0,T=3), (N=1,T=0), `K = −1` | `T = 0`: header only, no rows; `N = 0, T = 3`: three rows `1,0,0` / `2,0,0` / `3,0,0` (REQ-E-23); `final_union_cells=0`, `percent_num=0`, `percent_den = W·L`; exit 0 |
| TC-14 | invalid settings | `K = 3` with `T = 2`; `--area 10x11`; `--radius-m -1`; `--radius-m 1.5`; `--range foo`; missing `--out` | E22; E20; E21; E21; E23 (exit 4); E24; exit 2 otherwise; no output file |
| TC-15 | parser rejections | one file per code E01–E13 (e.g. CR, `kvtrace 3`, unknown key, keys out of order, `dt=2`, missing `seed`, bad header, leading zero, `t=0` row, duplicate id, `id ≥ N`, `x_cm > 100W`, extra row; E13 is `reach_cm > 10^8` in a `kvtrace 2` file) | the specified E-code and line number; `reach_cm = 10^8` itself is accepted (`valid/reach-max.kvt`) |
| TC-16 | `toCm` | `0.0, 0.999, 1.0, 9.999, 12.345678, 4999.999999`; 10⁶ random doubles in `[0,5000]` (fixed seed) | 0, 99, 100, 999, 1234, 499999; for all: `q div 100 = ⌊x⌋`, `0 ≤ 100x − q < 1` |
| TC-17 | config hash and params | the five lines of `trace-format.md` REQ-T-11 | the five hashes and five `params` strings (the `hand` line gives the empty `params`, REQ-T-5) |
| TC-18 | `kvb1` round trip | golden trace → `kvb2kvt.py` → text | identical golden bytes; payload 16 bytes |
| TC-19 | metadata of a generator trace | `5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,` | `area=5000x5000`, `devices=5`, `duration=600`, `dt=1`, `seed=42`, `generator=RandomWaypoint`, `generator_version=2.1.0`, `params=maxSpeed=15;minSpeed=5;waitTime=0`, `config_sha256=eef5f10b…`, `rng=xoshiro256starstar-1.0` |
| TC-20 | full-size run | generated N=20, T=600, 5000×5000, `r=100`, `K=−1` (12 000 rows, 252 kB) | completes; result equals an independent count of the covered cells; peak memory ≈ 100 MB (reported, not asserted) |
| TC-21 | definition-level oracle | 300 random small cases (`W,H ≤ 12`, `r ≤ 4`, `T ≤ 6`, `N ≤ 3`, `K ∈ {−1,0,1,2,T}`, seed 2026): `brute.py` vs the engine | counts equal |
| TC-22 | parser precedence | a file with an error at line 3 and another at line 7 | the line-3 code |
| TC-23 | error line and clean failure | a parse error and a settings error | one line on stderr in the form of REQ-E-7; no `.csv` and no `.part` file left |
| TC-24 | only two files written | run a trace in a directory | the trace is unchanged; only `<prefix>.series.csv` and `<prefix>.summary.csv` are new |
| TC-25 | encoder injectivity | vary each of `series`, `mode`, `window_sum`, `window_count`, `final_union_cells`, `percent_num`, `percent_den`, header values one at a time | `emit` differs every time; the header lines parse back to the values |
| TC-26 | exit-code matrix | valid; parse error; settings error; unknown range | 0; 2; 2; 4 |
| TC-27 | encoding errors | CR in a line; a BOM; no final LF | E01 each |
| TC-28 | metadata grammar errors | `dt=2`; missing `seed`; `seed=+1`; `area=0x10` | E05 / E04 / E05 / E05 |
| TC-29 | settings precedence | `--area 10x11` **and** `K = 3` with `T = 2` | E20 (area before history) |
| TC-30 | bounds | `W·L > 2^31` (TC-12); `r = 200` at the centre (125 629 cells); cell index near `W·L−1`; arithmetic for `W·L > 2^31 − 1` (§1, implementation envelope) | exact; no wrap; all indices `< W·L` |
| TC-31 | monotonicity | small traces: add a device; increase `r`; increase `K ≤ t` | counts never decrease |
| TC-32 | envelope boundary | `100·Nsum + D ≤ 2^63 − 1` at the reference envelope (`W·L = 25·10^6`, `T = 600`): `100·Nsum + D ≤ 1.515·10^12` | exact `Long` arithmetic |
| TC-33 | no float, no RNG | textual scan of the engine sources for `Double`, `Float`, `f64`, `f32`, `Math.random`, `Random` | none on the path from trace to output; output fields are integers only |
| TC-34 | swept area and lattice–area identity | straight run of length `vT`, radius `r` (small grid, many seeds); compare with `π r² + 2 r v T` | within the analytical bound and 4 SE |

### 3.2 Generators and converters

| ID | What | Setup | Expected |
|---|---|---|---|
| TC-35 | determinism of a generator | same line, same seed, twice | identical bytes; sha256 recorded |
| TC-36 | generator equals its model class | the `5,…` lines of RandomWaypoint, RandomDirection and Enterprise (§7), seeds 42, 1001 and 1002; the model class driven directly on the stream `seed(seed64, k)` | every `(t, id)`: anchor = `⌊x⌋, ⌊y⌋`; `100x − x_cm ∈ [0,1)` |
| TC-37 | RWP leg and dwell | one car, `waitTime = 0` and `3`, `minSpeed 5`, `maxSpeed 15` | step `≤ legSpeed + 1e−9`; `⌈d/s⌉` steps per leg; dwell = `waitTime` |
| TC-38 | RWP stationary x-law on the thin strip, through the generator path | line `20000,2000,1,4000,50,RandomWaypoint,5,15,0,20260101,-1,` (20 000 cars, 4 000 steps, `W = 2000` m, `L = 1` m, speeds 5–15 m/s, `waitTime = 0`, seed 20260101): the positions the generator's own streams give (`generators/random-waypoint.md` §5, one `StreamRng` per device, spec mode — no trace file is needed); 20 equal bins of x in `[0, 2000)` (100 m); `p_k = F((k+1)/20) − F(k/20)`, `F(u) = 3u² − 2u³`; bins 0 and 19 excluded; the 18 inner bins compared with `N·p_k` | χ² on df 17 < 33.409 (p ≥ 0.01); largest inner-bin relative deviation ≤ 15 %; central half `[500, 1500)` share within 3·SE of 0.6875 (3·SE = 0.0098) — pilot χ² = 12.81, deviation 0.086 (bin 2), share 0.6815. Optional D2 part: line `20000,5000,5000,4000,50,RandomWaypoint,5,15,0,20260102,-1,`, a 10 × 10 histogram, the central 4 × 4 (bins 3…6, `[1500, 3500]²`), expected counts conditional on that region (16 bins, df 15): χ² < 30.578 and relative deviation ≤ 25 % against `N·p_i·p_j`; central mass within 0.03 of 0.3226; full 10 × 10 χ² against uniform > 180.792 — pilot 20.23, 0.117 (cell 4,5), 0.3161, 7147.65 |
| TC-39 | — | reserved | — |
| TC-40 | RD step and box | RD reference line twice; 1-car fixed angle | identical bytes; step length = `speed`; positions in the box |
| TC-41 | RD uniform stationary law | 20 000 cars, 4 000 steps, 5 000×5 000, 10×10 | χ²(99) below threshold; outer-ring share ≈ 0.36 (pilot 106.04, 0.3585) |
| TC-42 | RD fold | 1-car fold; unit vectors `foldAxis` | triangle wave; `foldAxis(0,W)=(0,0)`, `(W,W)=(W,1)`, `(1.5W,W)=(0.5W,1)`, `(−1,W)=(1,1)`, `(2.5W,W)=(0.5W,2)` |
| TC-43 | metadata of a generator trace | each Kotlin generator's reference line | generator name, `generator_version=2.1.0` (RandomWaypoint) or `2.2.0` (RandomDirection, Enterprise, Boundless, GaussMarkov, SmoothRandom), params, `config_sha256`, `rng=xoshiro256starstar-1.0` exact |
| TC-44 | Enterprise seeded | `5,5000,5000,600,50,Enterprise,5,15,0,42,-1,` twice | identical bytes; no `Math.random()` in the sources |
| TC-45 | Enterprise change distribution | `b = 0.0999` and `0.0896` | `p_0 = 0.0951012`, `Σ_{k=1..3} p_k = 0.2344114`; `0.0857636`, `0.2156553` |
| TC-46 | Enterprise clamp and classes | `minSpeed = maxSpeed = 10 m/s`; 100 cars, 100 steps | `speedKmh ∈ [36, 36]`; class = `⌊speedKmh⌋`; `directionDeg ∈ [0,360)` |
| TC-47 | Enterprise top class | `maxSpeed = 50 m/s`; speeds 60, 100, 150 km/h | last class used; no exception |
| TC-48 | Enterprise fold | a car at a wall with speed > side | reflected at the true intersection; heading +180° per crossing; in box |
| TC-49 | GaussMarkov class equivalence | generator trace vs class driven directly | equal anchors; `100x − x_cm ∈ [0,1)` |
| TC-50 | Boundless invariants and law | the cases of `generators/boundless.md` §7 | invariants exact; speed mean 7.50, sd 4.58, `P(0) = 0.039`, `P(15) = 0.038`; positions uniform |
| TC-51 | SmoothRandom target sampler | the case SR1 of `generators/smooth-random.md` §7 | atom counts `50 000 ± 774`; χ²(3) ≤ 16.266; KS ≤ 0.0073 |
| TC-52 | SmoothRandom invariants | the case SR3 of `generators/smooth-random.md` §7 | as stated there |
| TC-53 | IKTM replay accuracy | the 10-trace fixture | step length = `v_t` to 1e−9 before quantisation; `|step_cm − 100 v_t| ≤ 2√2 cm` after |
| TC-54 | IKTM determinism, reflection rate, pool hash | fixed pool and seed; wrong `poolSha256` | identical bytes; reflection ≤ 0.5 %; exit 2 `E_IKTM_POOL_SHA` |
| TC-55 | BonnMotion round trip | CV1 (`kotlin/src/test/resources/converters/`, synthetic) | data rows identical; metadata identical except `params` and `config_sha256`, whose difference is exactly the provenance fields (BMC-5); byte-identical for the canonical fixture |
| TC-56 | BonnMotion interpolation | CV2 | `(5000,0)`, `(10000,2500)`, `(10000,5000)` |
| TC-57 | the ONE round trip | CV3 (`kotlin/src/test/resources/converters/`, synthetic) | data rows identical; metadata identical except `params` and `config_sha256`, whose difference is exactly the provenance fields (ONEC-8); byte-identical for the canonical fixture; `T = 61` |
| TC-58 | `.one` file | CV4 | `T = 60`; row `t` ↔ time `t−1`; `|x_cm − 100x| < 1` |
| TC-59 | real, two forms | CV5 | data rows identical; metadata identical except `params` and `config_sha256`, whose difference is exactly the provenance fields `file_sha256` and `format` (REC-6) |
| TC-60 | real rejects gaps | CV6 | exit 2, no trace written; `E_REAL_GAP` (missing row, non-1-s gap), `E_REAL_COORD`, `E_REAL_ID`, `E_REAL_DUP` |

### 3.3 System

| ID | What | Expected |
|---|---|---|
| TC-61 | corpus classes A–E (H1, H4) | every case `agree`; every class and count present |
| TC-62 | a mutant engine (H3) | the mutant is detected, triaged, and shrunk to a small repro |
| TC-63 | harness determinism (H2) | two runs give identical `report.json` hashes |

### 3.4 PRNG, `kvtrace 2`, the reach model and the input limits

| ID | What | Setup | Expected |
|---|---|---|---|
| TC-64 | PRNG seeding known-answer | the `seed(seed64, stream_id)` rows and the SplitMix64 words of `prng.md` §7.1 | state words and first outputs exact (hex bit patterns) |
| TC-65 | PRNG draws known-answer | `prng.md` §7.2–7.4: `uniform01` rows, `bounded` rows (incl. `n = 2^31 + 1` from seed `(1,0)`: attempts 2, 1, 1), `normalPair` rows (incl. seed `(6,0)`: 12 `uniform01` calls), `exponential` rows | exact values and bit patterns |
| TC-66 | `logFixed` known-answer | the 20 inputs of `prng.md` §7.5 | the output bit patterns equal |
| TC-67 | `expFixed`, `exp10` known-answer | the 20 inputs and the 4 `exp10` rows of `prng.md` §7.6 | the output bit patterns equal (e.g. `expFixed(1.0) = 4005bf0a8b14576a`) |
| TC-68 | generator stream, metadata and bytes | `1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,` and the same line with `seed=8` | 276 bytes each; seed 7: SHA-256 `fee7baa91471fd0cdbaa4e464624fbc581517cce8259935f70e808428b7c3d1b`, single row `1,0,700,278`; seed 8: `9c286c0e90a1f53afb33a4c9fe0132886aaa6623cc295874f2fa2f62ea6c855c`, row `1,0,821,604`; `generator_version=2.1.0`, `rng=xoshiro256starstar-1.0`, `config_sha256=533435489a…` (seed 7) / `61f5bcfa…` (seed 8) |
| TC-69 | `kvtrace 2` parser | accept the 257-byte example of §2.1; reject: `reach_cm = 100000001` (E13), `reach_model` absent (E04), `reach_model=foo` (E05), header `t,id,x_cm,y_cm` (E06), a row of four fields (E07), `reach_model` in a `kvtrace 1` file (E03) | the specified code and line number |
| TC-70 | reach model, end to end | the §2.1 example with `--area 10x10 --history -1` (no `--radius-m`); then the golden trace rewritten as `kvtrace 2` with `reach_cm=100` in both rows | the two v2 files and SHA-256 of §2.1 (`377f7f6c…`, `c71459b5…`); the second gives the golden `disk` result (`1,5,5` / `2,5,8`, union 8) |
| TC-71 | E25, E26, E27 and their precedence | (a) a valid-header `kvtrace 1` with `devices=0`, `area=21474836x21474836`, `duration=999999999`, `--radius-m 1 --history -1`: E25 (before E26); (b) golden trace with `--max-cells 99`: E26; with `--max-cells 100`: accepted; `--max-cells 0` or `1.5`: E26; (c) valid-header trace `area=10001x10000`, `devices=0`, `duration=1`, default `--max-cells`: E26 (`100010000 > 10^8`); `area=10000x10000`: accepted; (d) the §2.1 trace with `--range disk --radius-m 1`, or with `--radius-m 1`, and the golden trace with `--range reach`: E27; (e) golden trace with `--area 10x11` and `--max-cells 99`: E20 (before E26) | the codes and exit 2, no output file |
| TC-72 | reach samplers | RM15–RM19 of `range-models.md` §5 (seed 42, device 0, reach stream `seed(42, 2^63)`) | the `reach_cm` values exact, and the `R` bit patterns |

The driver's own tests are TC-D-1…TC-D-8 of `experiment-driver.md` §13.

### 3.5 Parser error corpus and precedence

The parser's error corpus is `kotlin/src/test/resources/formats/errors/` (106 files) with the manifest
`kotlin/src/test/resources/formats/errors.tsv` (`name<TAB>code<TAB>line`): one file for each condition of
REQ-T-15 and for the precedence cases of REQ-T-24. Both implementations (Kotlin and Python) read
the same files and the same manifest, so they are held to the same code and line on the same
bytes. A `precedence-*.kvt` file carries two defects and gives the code of the earlier one.

| ID | What | Setup | Expected |
|---|---|---|---|
| TC-73 | error corpus, all codes | the 106 files of `errors.tsv`: E01 8, E02 7, E03 7, E04 6, E05 27, E06 8, E07 15, E08 6, E09 6, E10 5, E11 5, E12 3, E13 3 | each file: the manifest's code and line, in both implementations |
| TC-74 | E01 before E02 (item 1) | `errors/precedence-e01-before-e02.kvt`: a BOM on line 1, line 1 `kvtrace 3` | E01 line 1 |
| TC-75 | E02 before E05 (item 2) | `errors/precedence-e02-before-e05.kvt`: line 1 `kvtrace 3`, `dt=2` on line 5 | E02 line 1 |
| TC-76 | E05 in file order (item 3) | `errors/precedence-e05-line3-before-line7.kvt`: `config_sha256=abcd` line 3, `generator=Random Waypoint` line 7 | E05 line 3 |
| TC-77 | E04 before E06 (item 4) | `errors/precedence-e04-before-e06.kvt`: `seed` missing, line 10 `t,id,x,y` | E04 line 10 |
| TC-78 | E05 before E06 (items 3, 4) | `errors/precedence-e05-before-e06.kvt`: `dt=2` line 5, line 10 `t,id,x_cm` | E05 line 5 |
| TC-79 | E07 before E12 (items 5(a), 5(b)) | `errors/precedence-e07-before-e12.kvt`: `N = 1, T = 2`, surplus row `x,y` line 14 | E07 line 14 |
| TC-80 | E08 before E11 (items 5(d), 5(g)) | `errors/precedence-e08-before-e11.kvt`: line 13 `1,0,1001,600` — a repeated `(1,0)` and `x_cm = 1001 > 1000` | E08 line 13 |
| TC-81 | E10 before E09 (items 5(e), 5(f)) | `errors/precedence-e10-before-e09.kvt`: `devices=1`, line 12 `1,1,250,550` | E10 line 12 |
| TC-82 | E11 before E13 (items 5(g), 5(h)) | `errors/precedence-e11-before-e13.kvt`: `kvtrace 2`, line 13 `1,0,1001,550,100000001` | E11 line 13 |
| TC-83 | blank line | `errors/e07-blank-line.kvt` (a blank line after the last row) E07 line 14; `errors/e02-empty-first-line.kvt` E02 line 1; a blank line in the metadata block E03 | the specified code and line |
| TC-84 | numbers of more than 18 digits | `errors/e10-id-huge.kvt`, `e11-x-huge.kvt`, `e11-y-huge.kvt`, `e13-reach-huge.kvt` (one field of 21 digits) | E10 line 12; E11 line 12; E11 line 12; E13 line 13 — never E07 |
| TC-85 | `params` of the hand pseudo-line | the REQ-T-11 line `1,10,10,2,0,hand,0,0,0,none,-1,` | `params` empty (REQ-T-5, REQ-T-11); `config_sha256` `427671c3…`; the golden trace of §2 |
| TC-86 | `toCm` domain | `toCm(−0.001)` and `toCm(21 474 837.0)` | refused by the domain check (Kotlin `IllegalArgumentException`, Python `ValueError`, REQ-T-9) |
| TC-87 | CLI check precedence (REQ-E-7) | (a) an unknown option → E24; (b) `errors/e01-bom.kvt` with `--area 10x11 --radius-m 1` → E01 line 1 (the header is parsed before the settings); (c) `errors/e11-x-too-big.kvt` with `--area 10x11 --radius-m 1` → E20 (the settings are checked before the data rows); (d) the §2.1 `kvtrace 2` example with `--range disk` and no `--radius-m` → E24 (not E27); (e) the §2.1 example with `--range disk --radius-m 1` → E27; (f) a trace with `area=50000x50000`, `devices=0`, `duration=1` and `--max-cells 2500000000` | the code of the earlier step in every case; in (f) `core: the grid 50000x50000 = 2500000000 cells exceeds the IntArray limit`, exit 2, no E-code (§1, implementation envelope) |

## 4. The agreement corpus

Classes (manifest `diffharness/corpus.json`):

| Class | Cases | Count |
|---|---|---:|
| A. generators × parameters × seeds | each Kotlin generator (6) × 2 reference lines × seeds {42, 1001, 1002}; plus small variants (N=1/T=1, area 200×200) | 36 + 18 |
| A′. IKTM | 10-trace fixture, 3 seeds, N ∈ {1,5} (6 cases); the 20 000-trace pool × 3 seeds (3 cases, declared **optional** — the pool is not in the repository: `optional: true`, no trace, reported `skip`) | 9 |
| A″. converted sources | BonnMotion fixture, ONE fixture, `.one` fixture, a recorded Koverage position log, a GeoLife-like CSV | 6 |
| B. adversarial/edge traces (hand-made) | empty; N=0/T=3; N=1/T=0; N=1/T=1; a straight line across the area; boundary positions (49 devices, T=1); coincident devices; ids swapped; T=2, K=2; strips 5×1 and 1×5000; radii 0, 1, `W`; far edge and corner; one cell per step (window aging, 20 steps, K ∈ {2,5}); four further edge traces: `B-diagonal`, `B-coincident-split`, `B-t3-k3`, `B-anchor-far-y` — and the FV-10 case `B-radius-gt-min-wl` (`r = 20 > min(W, L) = 10`, the golden trace) | 25 |
| C. settings sweep on one trace | K ∈ {−1000, −1, 0, 1, 2, 3, T−1, T}; invalid K = T+1; r ∈ {0,1,5,50,200}; area ≠ header area | 15 |
| D. maximum sizes | N=4000, T=300, 5000², r=50 (1.2 M rows, 27.6 MB); 10 000², N=1, T=3, r=2000 (100 M cells, 400 MB); N=2000, T=1; T=5000, N=1, K=100 | 4 |
| E. malformed files (negative corpus) | one file per E-code E01–E12, plus CR, leading zero, duplicate row, missing id, extra time, out-of-range coordinate | 18 |
| F. `kvtrace 2` and reach settings | the §2.1 example; the golden trace as `kvtrace 2` with `reach_cm = 100`; `reach_cm = 150` (not a multiple of 100); `reach_cm = 0`; `K = 1` and `K = 2` on the §2.1 example (2 cases); `reach_cm = 100000001` (E13) | 7 |
| G. golden examples (conformance.md §2) | the golden trace, `--history` −1, 1 and 2, area 10×10, r = 1 | 3 |
| R. uniform random integers | 50 traces of uniform random integers drawn by `diffharness/make_corpus.py` `random_case(seed)`, seeds 20260101–20260150: `W, L ∈ {1,2,3,5,8,10,12}` with `W·L ≤ 800`, `n ∈ {1..4}`, `T ∈ {1,2,3,4,5,6,8,10}`, `r ∈ {0,1,2,3,5,min(W,L),min(W,L)+1,max(W,L)+2}`, `K ≤ 0` or `1 ≤ K ≤ T`, positions uniform `x_cm ∈ [0, 100·W]`, `y_cm ∈ [0, 100·L]`; metadata `generator=hand`, `generator_version=1` | 50 |
| **Total** | | **191** |

The corpus is built once into `diffharness/corpus/`; classes A–C, E, F, G and R are committed as
text (158 trace files, 1 496 987 bytes), class D is generated and not committed, and the three
optional A′ cases have no trace. `corpus.json` is the manifest and `corpus.tsv` its flat twin.
The total is 191 cases (54 + 9 + 6 + 25 + 15 + 4 + 18 + 7 + 3 + 50): 184 are runnable from the
committed corpus (the six fixture A′ cases included) and the four class D cases are built and
run separately. With class D built, and with the Rattle binary as the second engine, the
harness reports `cases=191 agree=182 differ=0 notcovered=6 overlimit=0 error=0 skip=3`: the six
`notcovered` are the class F cases that compute with `reach_cm` (the `reach` model is outside the
proof and is implemented in the Kotlin engine only; C-2), the three `skip` are the optional A′
pool cases, and 182 = 191 − 6 − 3 agree byte for byte.
The traces of the reference lines (§7) are not part of the corpus.

The parser's own error corpus is `kotlin/src/test/resources/formats/errors/` with the
manifest `errors.tsv` (106 files: the conditions E01–E13 of REQ-T-15 and the precedence cases
TC-74…TC-82 of §3.5). It is the corpus of the parser (REQ-T-15, REQ-T-24), read by both
implementations' tests (TC-73); it is not a class of the agreement corpus.

## 5. Triage of a disagreement

1. The harness reports the case, the first differing `t`, both values, and both output hashes.
2. `shrink.py` reduces the case (area, T, N, r, K, rows deleted) keeping "the two engines differ";
   the minimal trace is saved under `diffharness/repro/<slug>/`.
3. Classification: (a) both differ from the definition (`brute.py`) → the spec or the
   reference algorithm is wrong: fix the spec first, then both; (b) one differs → a bug in that
   implementation; (c) both agree but differ from `brute.py` → an ambiguity not covered (add a
   case, a `T1`–`T15` rule); (d) error-handling mismatch → align to REQ-T-15/REQ-E-7; (e) all
   agree → a harness bug. A disagreement not explained by (a)–(e) is evidence of a hole in
   Rattle's checker or trusted base: recorded in the verification log, not patched silently.
4. Fixed seeds and deterministic inputs: a disagreement is reproducible from the saved trace and
   settings alone.

## 6. Conformance report (template)

```
spec version: 1.0.0
implementation: <Kotlin twin | Rattle twin | generator name | driver> at <commit/build>
C-1  REQ-E-1…28, REQ-T-1…26, REQ-R-1…11, REQ-P-1…9, REQ-D-1…15 (as applicable), DEF-1…13:
     met / not met (with reason) per identifier
C-2  corpus: <N> cases, <N> agree, <N> differ, report at <path>; harness version
C-3  golden: six SHA-256 as §2; and the two v2 SHA-256 as §2.1 for the reach model
C-4  tests: table of §3 with pass/fail per TC-id (and TC-D-1…TC-D-8 for a driver)
C-6  other requirements not applicable to this implementation: list
C-8  PRNG known-answer: TC-64…TC-67 pass
```

## 7. Reference lines of the Kotlin generators

A Kotlin generator MUST write exactly these bytes for these lines (TC-35). The traces are not
committed, because they are large; their SHA-256 is recorded here and tested in `TraceGenTest`.
Radius, history and log file are not in the trace metadata (REQ-T-10, REQ-T-11), so lines that differ
only in them give the same bytes. `kotlin.random.Random` MUST NOT be used by a generator.

| Configuration line | `trace_sha256` |
|---|---|
| `5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,` | `0d7a9c87ceec3016562bd929779632b73858b8258bb1b89597c97beaa0781f9a` |
| `6,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,` | `0164896777273042782df9bce179150551ba4c628897e404a6d4fa0c1a24de7d` |
| `7,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,` | `113de5e71b0c4c33be54e7f35334d72e23744474f2f06f8dfa70ebbe882336ff` |
| `5,5000,5000,600,50,RandomDirection,5,15,0,42,-1,` | `125c1e6e794f3fcc29f57da3ab49ffeaee5d804657b0920162516bd1f5e6a434` |
| `5,5000,5000,600,50,Enterprise,5,15,0,42,-1,` | `5b3f36008b47ac91a7e047033d15e06dc4f2abe55791d18e209757d921a0cd20` |
| `5,5000,5000,600,50,GaussMarkov,5,15,0,42,-1,,alpha=0.75;meanSpeed=10;velocityStdDev=2` | `78cbb4cb575f8583e9aa6e74d8760d1accd12dfed5c0b9f8cf69a6b18a0f9851` |
| `5,5000,5000,600,50,Boundless,5,15,0,42,-1,,maxAccel=1.5;maxTurn=1.5707963267948966` | `dad5cb779651f0520d0c9ff489a5178238e04dd33f1fe29a7f401100bda30d4c` |
| `5,5000,5000,600,50,SmoothRandom,5,15,0,42,-1,,prefSpeeds=5:0.25\|10:0.25\|15:0.25;maxAccel=1;minAccel=-1;speedChangeRate=0.016666666666666666;directionChangeRate=0.016666666666666666;curveTimeMin=2;curveTimeMax=10` | `b072855634bdbb60f43913771a9acacfc26ce016ff511d4420d8bc0af43c478a` |

The last three lines use the default parameters of their chapters (`generators/gauss-markov.md`,
`boundless.md`, `smooth-random.md` §2). `RandomWaypoint`, `RandomDirection` and `Enterprise` take no
`modelParams`.
