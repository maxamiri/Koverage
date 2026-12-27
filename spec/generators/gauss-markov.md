# `GaussMarkov` generator

    spec 1.0.0 · generator name `GaussMarkov` · generator_version 2.2.0
    Kotlin class GaussMarkov; draws from prng.md

## 1. Intent

The **Gauss–Markov** mobility model of Liang & Haas (1999, DOI 10.1109/INFCOM.1999.752157, §II.A
eqs. (1)–(4), PDF p. 2): the velocity is a Gauss–Markov process, so the speed and direction at one
step are correlated with the previous step by the memory factor `α`; with `α = 1` the velocity is
constant, with `α = 0` it is i.i.d. normal. The paper prescribes the 2-D extension by "substituting
a vector of random processes for the single random process" (PDF p. 2) — two independent AR(1)
velocity components, the form BonnMotion's `OriginalGaussMarkov` implements. The Camp et al. (2002,
DOI 10.1002/wcm.72) speed/direction variant is not implemented. Koverage includes it as the classic
model of *correlated* (smooth) motion that has memory, compared with the memoryless Random Waypoint
and with the fitted models.

## 2. Parameters

| Key (`modelParams`) | Unit | Default | Constraint | Meaning |
|---|---|---|---|---|
| `alpha` | — | 0.75 | `0 ≤ α ≤ 1` | per-step memory factor (with Δt = 1 s, `α = e^(−β·1 s)`) |
| `meanSpeed` | m/s | 10.0 | `≥ 0` | `|μ|`, magnitude of the mean velocity vector |
| `velocityStdDev` | m/s | 2.0 | `≥ 0` | `σ`, stationary standard deviation of **each** component |
| `meanDirectionDeg` | degrees | unset | finite | direction of `μ`; unset = each car draws its own uniformly in `[0°, 360°)` |

Columns 7–9 (`minSpeed`, `maxSpeed`, `waitTime`) are validated but **not used** by this model
(they are part of the trace `params` string because they are on the line). An unknown
`modelParams` key is an error.

## 3. State (per car)

`velocityX`, `velocityY`, `meanVelocityX`, `meanVelocityY` (all double, m/s). The last two change
sign when the car is reflected.

## 4. Update rule

**Constructor** (draw order):

```
φ0 ← if meanDirectionDeg unset then 6.283185307179586·u                       -- 1 draw (when unset)
      else radians(meanDirectionDeg)
μ  ← (meanSpeed·cos φ0, meanSpeed·sin φ0)
(z1, z2) ← normalPair(random)                -- one normal pair (prng.md DEF-P-5)
(vx, vy) ← μ + velocityStdDev·(z1, z2)       -- a draw from the stationary law, not from zero
```

`cos` and `sin` in the constructor are `java.lang.StrictMath.cos` and `java.lang.StrictMath.sin`
(`prng.md` REQ-P-7).

**`move(car)`** (`W`, `H` the area sides):

```
(z1, z2) ← normalPair(random)                                 -- one normal pair
vx ← alpha·vx + (1 − alpha)·μx + velocityStdDev·sqrt(1 − alpha·alpha)·z1
vy ← alpha·vy + (1 − alpha)·μy + velocityStdDev·sqrt(1 − alpha·alpha)·z2
x  ← x + vx ;  y ← y + vy
-- reflection, once per axis:
if x < 0:     x ← −x      ; vx ← −vx ; μx ← −μx
else if x > W: x ← 2W − x ; vx ← −vx ; μx ← −μx
if y < 0:     y ← −y      ; vy ← −vy ; μy ← −μy
else if y > H: y ← 2H − y ; vy ← −vy ; μy ← −μy
-- safety clamp (reachable only if |v| > area size):
x ← clamp(x, 0, W) ;  y ← clamp(y, 0, H)
```

Rules:

- **GM-1** `normalPair(s)` is the Marsaglia–Bray polar pair of `prng.md` DEF-P-5 (uniforms drawn
  u then v; trials rejected while `w ≥ 1` or `w = 0`); one call returns `(z1, z2)`.
- **GM-2** The reflection mirrors the position, the velocity **and** the mean velocity (the rule
  of BonnMotion's `OriginalGaussMarkov`; the paper's model is unbounded). Mirroring `μ` keeps
  `|μ|` and the stationary speed law unchanged.
- **GM-3** `α = 1` ⇒ the noise factor is 0 and the velocity never changes; `α = 0` ⇒ the velocity
  is i.i.d. `N(μ, σ²)` per step.
- **GM-4** One `normalPair` call per `move` (at least 2 `uniform01` draws; the number depends on
  the rejection). The constructor uses one `normalPair` plus one `uniform01` when
  `meanDirectionDeg` is unset.

## 5. Streams, draw order and count

Streams (`prng.md` REQ-P-1): device `k` draws only from `seed(seed64, k)`; the streams are
independent (REQ-P-2). Per device: initial position (2 `uniform01` draws), constructor (one
`uniform01` when `meanDirectionDeg` is unset, then one `normalPair`), then one `normalPair` per
`move`. **GM-5** within the pair, `z1` is the x-component noise and `z2` the y-component noise.
`radians(deg)` is `deg·0.017453292519943295`; `cos`, `sin` are `StrictMath.cos`, `StrictMath.sin`
(`prng.md` §5, REQ-P-7).

## 6. Output trace

Rows `(t, id, toCm(x), toCm(y))`. Metadata: `generator = GaussMarkov`,
`generator_version = 2.2.0`, `area`, `devices`, `duration`, `dt = 1`,
`seed`,
`params = alpha=…;maxSpeed=…;meanSpeed=…;minSpeed=…;velocityStdDev=…;waitTime=…` (the merged
`params` string of REQ-T-5: the four model keys plus the line's `minSpeed`, `maxSpeed`,
`waitTime`, which are present because they are on the line),
`config_sha256`, `rng = xoshiro256starstar-1.0`.

## 7. Validation tests

| Test | Setup | Expected | Tolerance |
|---|---|---|---|
| GM1 | `alpha=0.75, meanSpeed=10, velocityStdDev=2, meanDirectionDeg=0`, `Area(10⁸,10⁸)`, N = 4000, T = 300, `Random(1)` | mean(vx) 10.0, sd(vx) 2.0, mean(vy) 0, mean\|v\| 10.2021, mean\|v\|² 108.0, sd\|v\| 1.9790 | 4 SE: 0.126, 0.0894, 0.126, 0.125, 2.58, 0.0885 |
| GM2 | same, `Random(2)`, `velocityX` every step, pooled ρ_k, k = 1, 5, 10 | α^k = 0.75, 0.2373, 0.0563 | \|ρ_k − α^k\| ≤ 0.01 |
| GM3 | `meanSpeed = 0`, `meanDirectionDeg = 0`, N = 4000, T = 300, `Random(3)` | speed ~ Rayleigh(σ = 2): mean 2.5066, sd 1.3103, mean\|v\|² 8.0 | KS ≤ 0.0258; 0.0829; 0.506 |
| GM4 | (a) `alpha = 1`, N = 100, T = 50, `Random(4)`; (b) `alpha = 0`, N = 4000, T = 300, `Random(5)` | (a) velocity constant (`\|Δv\| ≤ 1e−12` every step), `x_T = x_0 + T·vx`, `y_T = y_0 + T·vy`; (b) ρ₁ = 0 | (a) `x_0 + T·vx` within 1e−12 **relative** (`1e−12·max(1, \|x_0 + T·vx\|)`), **and** exact (0 tolerance) against `x_0 + T·vx` accumulated by T repeated additions; (b) \|ρ₁\| ≤ 0.01 |
| GM5 | `Area(100,100)`, `alpha = 0.75`, `meanSpeed = 10`, `velocityStdDev = 2`, `meanDirectionDeg = 45`, N = 200, T = 2000, `Random(6)` | every step `0 ≤ x, y ≤ 100`, finite; mean\|v\|² at T = 108 | exact; \|mean − 108\| ≤ 11.5 |
| TC-35 | determinism (same line, same seed, twice) | identical bytes | exact |
| TC-49 | model equivalence: the generator's positions equal the `GaussMarkov` class driven directly (trace positions ÷ 100 vs. the class's positions), seeds 42, 1001, 1002 | equal to the floating-point position before `toCm` within the quantisation bound (`100·x − x_cm ∈ [0,1)`) | exact anchors |

**GM4 (a) is stated relative, for a stated reason.** At `Area(10⁸, 10⁸)` and T = 50 a coordinate
near 5·10⁷ has 1 ulp = 7.45·10⁻⁹, so `x_T` (50 additions) and `x_0 + T·vx` (one multiply-add)
differ by about 3.5·10⁻⁹ — more than an absolute 1e−12, through rounding alone. The row therefore reads: the velocity change ≤ 1e−12; `x_0 + T·vx` within 1e−12
relative; and the **exact** value is the model's own accumulation, `x ← x + vx` repeated T times,
which the repeated-addition sum reproduces bit for bit (0 tolerance). The same holds for y.

## 8. Expected statistics

- Stationary law: `N(μ, σ²·I)` per component, so `|v|` has a Rice (`μ > 0`) or Rayleigh (`μ = 0`)
  distribution with mean 10.2021 and sd 1.9790 at the defaults.
- Autocorrelation of a component: `α^k` (0.75, 0.2373, 0.0563 at k = 1, 5, 10).
- After 300 steps the memory is `α³⁰⁰ ≈ 10⁻³⁸`: the initial draw (stationary) and a zero start are
  indistinguishable in distribution.
- RNG draws (GM-4, §5): per `move` one `normalPair` — 2 `uniform01` per trial of the
  Marsaglia–Bray rejection of `prng.md` DEF-P-5 (`0 < w < 1`), so at least 2 draws and the count
  varies with the rejections; at construction one `normalPair`, plus one `uniform01` when
  `meanDirectionDeg` is unset (the draw of `φ0`).
