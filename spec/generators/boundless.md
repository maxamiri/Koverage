# `Boundless` generator

    spec 1.0.0 · generator name `Boundless` · generator_version 2.2.0
    Kotlin class Boundless; draws from prng.md

## 1. Intent

The **Boundless Simulation Area** (BSA) model of Haas (1997, DOI 10.1109/ICUPC.1997.627227) as
given by Camp, Boleng & Davies (2002, DOI 10.1002/wcm.72, §2.4 pp. 8–9): the speed and the
heading change by a bounded random increment each step and the node wraps around a torus, so
there is no boundary effect and positions stay uniform. Koverage includes it as the classic
*torus* model: the third border rule (wrap) beside the bounce of Random Waypoint and the
reflection of Random Direction, and a comparison model that is available for cross-checking
against BonnMotion.

Equations (Camp et al. p. 8): `v(t+Δt) = min[max(v(t) + Δv, 0), V_max]`, `Δv ~ U(−A_max·Δt,
A_max·Δt)`; `θ(t+Δt) = θ(t) + Δθ`, `Δθ ~ U(−α·Δt, α·Δt)`; `x(t+Δt) = x(t) + v·cos θ`, `y` likewise.
**Koverage order:** the survey prints the position with the old `v(t), θ(t)`; Koverage applies the
updated `v(t+Δt), θ(t+Δt)` (the order of BonnMotion's `Boundless.java:130–134`). The step is fixed
at `Δt = 1 s` (no `deltaT` parameter), which matches BonnMotion only at `-t 1`.

## 2. Parameters

| Key | Unit | Default | Constraint | Meaning |
|---|---|---|---|---|
| `maxSpeed` | m/s | — (column 8) | `> 0` | `V_max` |
| `minSpeed` | m/s | — (column 7) | `0 ≤ minSpeed ≤ maxSpeed` | lower bound of the **initial** speed draw only; later speeds may fall to 0 |
| `maxAccel` | m/s² | 1.5 | `≥ 0` | `A_max` |
| `maxTurn` | rad per step | π/2 = 1.5707963267948966 | `≥ 0` | `α`, maximum turn per 1-s step |

`waitTime` is ignored (there is no pause in the BSA model). An unknown `modelParams` key is an
error. `maxAccel`/`maxTurn` are the `modelParams` keys; do not confuse them with column 9.

## 3. State (per car)

`speed : double` (m/s), `directionRad : double` (rad).

## 4. Update rule

**Constructor** (draw order):

```
speed        ← minSpeed + u·(maxSpeed − minSpeed)          -- draw 1: uniform01
directionRad ← 6.283185307179586·u                          -- draw 2: uniform01
```

**`move(car)`**:

```
dv     ← (2·u − 1)·maxAccel                                  -- draw 1: uniform01
dtheta ← (2·u − 1)·maxTurn                                   -- draw 2: uniform01
directionRad ← directionRad + dtheta
speed ← clamp(speed + dv, 0, maxSpeed)
x ← (x + speed·cos(directionRad)) mod W                 -- floor-mod, result in [0, W)
y ← (y + speed·sin(directionRad)) mod H                 -- result in [0, H)
```

`cos` and `sin` in `move` are `java.lang.StrictMath.cos` and `java.lang.StrictMath.sin`
(`prng.md` REQ-P-7).

Rules:

- **BS-1** The draws are `(2u − 1)` scaled by `A_max` and by `α`: uniform on `[−A_max, A_max]` and
  on `[−α, α]`, in this order (acceleration first, then turn).
- **BS-2** The updated speed **and** the updated direction are used for the displacement of the
  same step.
- **BS-3** Speed is clamped to `[0, maxSpeed]`; a speed of 0 makes no displacement but the
  heading still changes.
- **BS-4** The position wraps on the torus (`mod` in `[0, W)` / `[0, H)`), never reflects.
- **BS-5** Exactly 2 draws per `move`, 2 at construction.

## 5. Streams, draw order and count

Streams (`prng.md` REQ-P-1): device `k` draws only from `seed(seed64, k)`; the streams are
independent (REQ-P-2). Per device: initial position (2 `uniform01` draws), constructor (2
`uniform01` draws), then 2 per `move`: acceleration, turn (`prng.md` DEF-P-3). **BS-6** the order
is: acceleration first, then turn. `cos` and `sin` are `StrictMath.cos` and `StrictMath.sin`
(`prng.md` §5, REQ-P-7).

## 6. Output trace

Rows `(t, id, toCm(x), toCm(y))`. Metadata: `generator = Boundless`,
`generator_version = 2.2.0`, `area`, `devices`, `duration`, `dt = 1`,
`seed`,
`params = maxAccel=…;maxSpeed=…;minSpeed=…;waitTime=…` (merged, sorted; `waitTime` ignored),
`config_sha256`, `rng = xoshiro256starstar-1.0`.

## 7. Validation tests

| Test | Setup | Expected | Tolerance |
|---|---|---|---|
| BS1 | `Area(5000,5000)`, `minSpeed = 5`, `maxSpeed = 15`, `maxAccel = 1.5`, `maxTurn = π/2`, N = 200, T = 3000, `Random(11)` | every step `0 ≤ speed ≤ 15`, `|Δspeed| ≤ 1.5`, `|Δdirection| ≤ π/2`, `0 ≤ x, y ≤ 5000`, finite; at least one wrap and one clamp occurred | exact (1e−12) |
| BS2 | the reference configuration (below), N = 4000, T = 300, `Random(42)`; last-step turn, excluding zero-speed steps and wraps | uniform on `[−π/2, π/2]`, sd `π/(2√3) = 0.9069` | KS ≤ 0.0267 |
| BS3 | N = 4000, T = 300, `Random(43)` | stationary speed: mean 7.50, sd 4.58, `P(v=0) = 0.039`, `P(v=15) = 0.038` | 0.29, 0.21, 0.012, 0.012 |
| BS4 | same run, 10×10 histogram of the final positions | uniform | χ²(99) ≤ 148.23 (α = 0.001) |
| BS5 | same run, 12 bins of the direction mod 2π | uniform | χ²(11) ≤ 31.264 |
| BS6 | same run, 15 bins of the speed on [0, 15] | the stationary speed table | χ²(14) ≤ 36.123 |
| TC-43 | metadata fields of the reference trace | name, version, params, `config_sha256`, `rng` exact | exact |
| TC-35 | determinism | identical bytes | exact |

Reference configuration: `Boundless(Area(5000,5000), Random(42), minSpeed = 5.0,
maxSpeed = 15.0, maxAccel = 1.5, maxTurn = π/2)`, N = 4000, T = 300.

## 8. Expected statistics

- Speed stationary: mean 7.50 m/s, sd 4.58, point masses at the clamp values 0 and 15.
- Position: uniform on the torus, direction uniform.
- No dwell; RNG draws: 2 per move.
