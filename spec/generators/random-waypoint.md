# `RandomWaypoint` generator

    spec 1.0.0 · generator name `RandomWaypoint` · generator_version 2.1.0
    Kotlin class RandomWaypoint; draws from prng.md

## 1. Intent

The **Random Waypoint** model of Johnson & Maltz (1996, DOI 10.1007/978-0-585-29603-6_5): a node
draws a destination uniformly in the area, travels to it at a speed drawn uniformly in `[minSpeed,
maxSpeed]`, pauses `waitTime` steps, then draws the next destination. Koverage includes it as the
classic reference model whose stationary density is concentrated in the centre of the area; the
closed-form stationary law is Bettstetter, Resta & Santi (2003, DOI 10.1109/TMC.2003.1233531). It is
the baseline against which the other models are compared.

Model equations: a leg to a target at distance `d > 0` with speed `s ∈ [minSpeed,
maxSpeed)` takes `n = ⌈d/s⌉` steps: `n − 1` steps of length exactly `s` and one arrival step of
length `r = d − (n−1)·s ∈ (0, s]`.

## 2. Parameters (from the configuration line)

| Key | Unit | Range | Default | Meaning |
|---|---|---|---|---|
| `minSpeed` | m/s | `0 ≤ minSpeed ≤ maxSpeed`, finite | — (column 7) | lower bound of the uniform leg speed |
| `maxSpeed` | m/s | finite, `≥ minSpeed` | — (column 8) | upper bound of the uniform leg speed |
| `waitTime` | steps (= s) | integer `≥ 0` | — (column 9) | pause at each waypoint |

`waitTime` is used by this model (unlike `RandomDirection` and `Enterprise`). `radius`, `history`
and `logFile` (columns 5, 11, 12) are validated by the `SimulationConfig` rules and are not
model inputs (`trace-format.md` REQ-T-10). The model ignores `modelParams` (column 13) and MUST
reject an unknown key there.

## 3. State (per car)

```
targetX, targetY : double            the current waypoint (only valid when hasTarget)
hasTarget        : bool
dirX, dirY       : double            unit vector from the position to the waypoint
legSpeed         : double            m/s, drawn when the current leg started
legRemaining     : double            m still to travel on the leg
legWait          : int               wait steps still to serve
EPS              = 1e-9
```

Initial values: `targetX = targetY = dirX = dirY = legSpeed = legRemaining = 0.0`, `hasTarget =
false`, `legWait = 0`. The constructor consumes **no** random draw.

## 4. Update rule (`move`)

```
move(car):
    if legRemaining > 0.0:  advance(car); return
    if legWait > 0:         legWait ← legWait − 1; return
    startLeg(car)

startLeg(car):
    tx ← random.nextDouble(W)                                  -- draw 1
    ty ← random.nextDouble(H)                                  -- draw 2
    dx ← tx − x ;  dy ← ty − y ;  distance ← sqrt(dx² + dy²)
    targetX ← tx ; targetY ← ty ; hasTarget ← true
    legSpeed ← minSpeed + random.nextDouble()·(maxSpeed − minSpeed)       -- draw 3
    if distance ≤ EPS:                                         -- probability 0
        x ← tx ; y ← ty ; legRemaining ← 0 ; legWait ← waitTime ; return
    dirX ← dx / distance ; dirY ← dy / distance
    legRemaining ← distance
    if legSpeed > 0.0: advance(car)                            -- the leg moves in the same call

advance(car):
    if legRemaining ≤ legSpeed + EPS:                          -- arrival: this step covers the rest
        x ← targetX ; y ← targetY ; legRemaining ← 0 ; legWait ← waitTime
    else:
        x ← x + dirX·legSpeed ;  y ← y + dirY·legSpeed ;  legRemaining ← legRemaining − legSpeed
```

Rules:

- **RWP-1** The 2 destination draws come first, then the speed draw (the SmartIoT2025 version order).
- **RWP-2** A leg of length `d` at speed `s > 0` takes `⌈d/s⌉` calls: `⌈d/s⌉ − 1` steps of length
  exactly `s` and an arrival step that snaps to the target. No step is longer than the leg's
  speed, and no leg is abandoned or skipped.
- **RWP-3** After arrival, the next `waitTime` calls move the car by nothing (`legWait` is
  decremented once per call); the call after them starts the next leg and moves in that same call.
  The dwell at a waypoint is therefore exactly `waitTime` steps.
- **RWP-4** `legSpeed = 0` (the valid configuration `minSpeed = maxSpeed = 0`): the car stays at
  its position for ever (`advance` adds 0 and subtracts 0).
- **RWP-5** No other random draw is made.

## 5. Streams, draw order and count

Streams (`prng.md` REQ-P-1): device `k` (`id = k`, `0 ≤ k < N`) draws only from the stream
`seed(seed64, k)` of `prng.md` DEF-P-2, where `seed64` is the trace `seed` as a 64-bit
two's-complement word. Each device's stream is independent of the others; the order in which
streams are advanced is not defined (REQ-P-2).

Notation of §4: `random.nextDouble()` is `u = uniform01(s)`; `random.nextDouble(x)` is
`u = uniform01(s)`, then `x·u` in binary64.

Per device, in the order of its own calls: two draws for the initial position (`x = W·u`, then
`y = H·u`), then the model is constructed (0 draws). Then for `t = 1…T`, `move` draws 3 values on
a leg-start call (`tx = W·u1`, `ty = H·u2`, `legSpeed = minSpeed + u3·(maxSpeed − minSpeed)`) and
0 otherwise. **RWP-6** A generator MUST draw in this order, from the device's own stream.

## 6. Output trace

One row per `(t, id)`, `t = 1…T` (no row at `t = 0`), `x_cm = toCm(x)`, `y_cm = toCm(y)`
(`trace-format.md` REQ-T-9). Metadata: `generator = RandomWaypoint`,
`generator_version = 2.1.0` (the generator's own version), `area = WxH`, `devices = N`,
`duration = T`, `dt = 1`, `seed = <cfg.seed>`, `params = maxSpeed=…;minSpeed=…;waitTime=…`,
`config_sha256` per REQ-T-11, `rng = xoshiro256starstar-1.0` (`prng.md` REQ-P-3).

This generator uses no `sin` or `cos` (its update rule is `+ − × ÷` and `sqrt` only, `prng.md`
§5), so the change of the trigonometric function leaves its trace bytes
unchanged and its `generator_version` stays `2.1.0`.

## 7. Validation tests

| Test | Setup | Expected |
|---|---|---|
| TC-35 | the three repository lines and the reference line, twice | two runs byte-identical; the sha256 is recorded |
| TC-68 | `1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,` (speeds 0, so the car stays at its initial position) | 276 bytes; SHA-256 `fee7baa91471fd0cdbaa4e464624fbc581517cce8259935f70e808428b7c3d1b`; the single row `1,0,700,278` (u1 = 0.7005764821796896, u2 = 0.2787512294737843 from `seed(7,0)`); with `seed=8`: `9c286c0e…`, row `1,0,821,604` |
| TC-36 | the `5,…` line, seeds 42, 1001 and 1002, against the model class driven directly | for every `(t, id)`: trace anchor = `⌊x⌋, ⌊y⌋`; `100·x − x_cm ∈ [0, 1)` |
| TC-37 | one car, `minSpeed = 5, maxSpeed = 15`, seed fixed, `waitTime = 0` and `waitTime = 3` | every moving step `≤ legSpeed + 1e-9`; a leg of length `d` takes `⌈d/s⌉` steps; at least one step with `0 < displacement < minSpeed`; the dwell between arrival and the next move is exactly `waitTime` calls |
| TC-38 | the thin strip through the generator path: line `20000,2000,1,4000,50,RandomWaypoint,5,15,0,20260101,-1,` (20 000 cars, 4 000 steps, 2 000 × 1 m), 20 equal bins of x in `[0, 2000)`, bins 0 and 19 excluded | `p_k = F((k+1)/20) − F(k/20)`, `F(u) = 3u² − 2u³`; χ² on df 17 < 33.409 (p ≥ 0.01); the 18 inner bins within 15 %; central half `[500, 1500)` within 3·SE of 0.6875; optional D2 part: the central 4 × 4 of a 10 × 10 histogram on `20000,5000,5000,4000,50,RandomWaypoint,5,15,0,20260102,-1,` (df 15, `conformance.md` TC-38) |

**TC-38.** The 1-D stationary law of §8 does not hold for the x histogram of a square area, where the 2-D density is only an
approximation near the border; measured there, χ² = 115.9 on 19 df.
The test is made where the 1-D law holds — the thin strip `W × 1` — on the
positions the generator's own streams produce (one `StreamRng` per device, spec mode), and the
central-region check of the validation tests is its optional second part. The row with the numbers is
`conformance.md` TC-38.

Tests for the class are `RandomWaypointLegTest` and `MovementInvariantsTest` I3;
they are the model-level counterparts of TC-37.

## 8. Expected statistics

- **Step length.** Every moving step is `≤ legSpeed ≤ maxSpeed`; the realised mean step on the
  5 000 m square with speeds `U[5, 15)` is `E[d/⌈d/s⌉] = 9.966 m` (the SmartIoT2025 version: 10.030 m, −0.64 %);
  the maximum is `< 15 m` (the SmartIoT2025 version: 28.34 m). (Recomputed here by Monte Carlo: 9.969 m ± 0.003,
  `E[d] = 2608 m`, `E[⌈d/s⌉] = 286.95`.)
- **Dwell.** `waitTime` steps per leg (the SmartIoT2025 version: `waitTime + 1`).
- **Stationary law.** `(1−q)·f + q·Uniform` with `f(x, y) = 36·x(W−x)·y(L−y)/(W³L³)` (1-D:
  `6x(W−x)/W³`) and `q ≈ 1/(E[n]+1)` — about 0.35 % on the square and 1.3 % in a thin strip. The 1-D law is exact (Bettstetter et al. 2003); the 2-D product is an
  approximation good in the centre and poor at the border.
- **RNG draws.** 3 per leg-start call, 0 otherwise.
