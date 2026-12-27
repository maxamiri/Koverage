# `SmoothRandom` generator

    spec 1.0.0 · generator name `SmoothRandom` · generator_version 2.2.0
    Kotlin class SmoothRandom; draws from prng.md

## 1. Intent

The **Smooth Random Mobility Model** of Bettstetter (2001, DOI 10.1145/381591.381600, §3.1–3.2,
eqs. (1)–(7), PDF pp. 4–6): speed and direction change at random event times (exponential
inter-arrival), and between events the speed accelerates at a bounded rate towards a target speed
drawn from a distribution with preferred speeds, and the direction turns smoothly at a rate set by
a random *curve time* `Δt_c` towards a target direction. Koverage includes it as the smooth-motion
model: the only model of the set whose acceleration and turn rate are bounded, so it can be
compared with the physical limits of industrial vehicles.

The paper's example parameters (Tables 1–2, pp. 5–6, a "car downtown" class): `V_max = 13.9 m/s`,
preferred speeds `0` and `13.9 m/s` with `p = 0.3` each, `a ∈ [−4, 2.5] m/s²`, mean time between
speed events `μ_v* = 25 s` (`p_v* = 0.04` at Δt = 1 s ⇒ `speedChangeRate = 0.04`), mean time between
direction events `μ_φ* = 50 s` (`directionChangeRate = 0.02`), curve time `Δt_c ∈ [2, 10] s`.
Koverage's defaults for `maxAccel`, `minAccel` and the two rates are its own; `curveTimeMin = 2`
and `curveTimeMax = 10` are the paper's range. The optional extensions of §3.3 (stop-turn-and-go,
slowdown of turning nodes) are **not** implemented; the base model's speed and direction processes
are independent.

## 2. Parameters

| Key | Unit | Default | Constraint | Meaning |
|---|---|---|---|---|
| `maxSpeed` | m/s | — (column 8) | `> 0` | `V_max` |
| `prefSpeeds` | `v:p\|v:p\|…` | `""` (empty) | `0 ≤ v ≤ maxSpeed`; `p > 0`; `Σp ≤ 1 + 1e−9`; no duplicate `v` | preferred speeds (m/s) with probabilities; empty = only the uniform component |
| `maxAccel` | m/s² | 1.0 | `≥ 0` | `a_max` |
| `minAccel` | m/s² | −1.0 | `≤ 0` | `a_min`, the strongest deceleration |
| `speedChangeRate` | events/s | 1/60 | `> 0` | `λ_v` |
| `directionChangeRate` | events/s | 1/60 | `> 0` | `λ_θ` |
| `curveTimeMin` | s | 2.0 | `> 0` | lower bound of the curve time `Δt_c` |
| `curveTimeMax` | s | 10.0 | `≥ curveTimeMin` | upper bound of the curve time |

`prefSpeeds` is parsed by `parsePrefSpeeds(text, maxSpeed)`: tokens `v:p`, frequencies sorted
ascending; invalid forms (`"5"`, `"5:0"`, `"20:0.1"` above `maxSpeed`, `"5:0.6|10:0.6"`, a
duplicate `v`) throw. `waitTime` is ignored.

## 3. State (per car)

`speed`, `directionRad`, `targetSpeed`, `targetDirectionRad`, `turnStepRad` (the signed per-step
turn during a curve, rad per 1-s step; 0 when no curve is in progress), `acceleration`,
`nextSpeedEventTime`, `nextDirectionEventTime` (absolute simulation time, s), step counter `t`
(starts 0), `speedChangeEvents`, `directionChangeEvents`, and the diagnostics `reflectionCount`
(one increment per wall mirror of step 7, so 0, 1 or 2 per `move`; not in the trace, and it
changes no draw and no position).

## 4. Update rule

**Helpers.**

```
nextExponential(s, rate) = exponential(s, rate) = −logFixed(1 − u)/rate     -- prng.md DEF-P-7
wrapPi(a) = (a + π) mod 2π − π                            -- result in [−π, π); π = 3.141592653589793

sampleSmoothRandomTargetSpeed(s, maxSpeed, prefs):        -- prefs sorted ascending,
    u ← uniform01(s)                                      -- cum_i = Σ_{j≤i} p_j, P = Σ p_i
    if u < P: return v_pref_i for the smallest i with u < cum_i
    else:     return maxSpeed·(u − P)/(1 − P)             -- 1 uniform01
```

The interval of `wrapPi` is the one the formula computes, not the one a hand computation might
guess: the floor-mod (`Double.mod`) of `a + π` by `2π` lies in `[0, 2π)`, so `wrapPi` maps into
`[−π, π)` in binary64 — `a = π` gives `−π`, not `+π`.

**Constructor** (draw order):

```
targetSpeed ← sampleSmoothRandomTargetSpeed(...) ;  speed ← targetSpeed
acceleration ← 0.0 ;  turnStepRad ← 0.0
directionRad ← 6.283185307179586·u ;  targetDirectionRad ← directionRad
nextSpeedEventTime     ← nextExponential(state, speedChangeRate)
nextDirectionEventTime ← nextExponential(state, directionChangeRate)
```

**`move(car)`**:

```
1. t ← t + 1
2. while nextSpeedEventTime ≤ t:
       targetSpeed ← sampleSmoothRandomTargetSpeed(...)              -- 1 uniform01
       if targetSpeed > speed:  acceleration ← u·maxAccel             -- 1 uniform01, u
       elif targetSpeed < speed: acceleration ← −u·|minAccel|         -- 1 uniform01
       else:                    acceleration ← 0                      -- NO draw
       nextSpeedEventTime ← nextSpeedEventTime + nextExponential(state, speedChangeRate)  -- 1
       speedChangeEvents ← speedChangeEvents + 1
3. while nextDirectionEventTime ≤ t:
       targetDirectionRad ← 6.283185307179586·u                      -- 1 uniform01
       curveTime ← curveTimeMin + u·(curveTimeMax − curveTimeMin)    -- 1 uniform01
       turnStepRad ← wrapPi(targetDirectionRad − directionRad) / curveTime
       nextDirectionEventTime ← nextDirectionEventTime + nextExponential(state, directionChangeRate)
       directionChangeEvents ← directionChangeEvents + 1
4. if acceleration > 0: speed ← min(speed + acceleration, targetSpeed)
   elif acceleration < 0: speed ← max(speed + acceleration, targetSpeed)
   speed ← clamp(speed, 0, maxSpeed)
5. d ← wrapPi(targetDirectionRad − directionRad)
   if |d| ≤ |turnStepRad|: directionRad ← targetDirectionRad ; turnStepRad ← 0.0
   else:                    directionRad ← directionRad + turnStepRad
6. x ← x + speed·cos(directionRad) ;  y ← y + speed·sin(directionRad)
7. reflection (specular, with the target mirrored too):
   if x < 0:  x ← −x   ; directionRad ← wrapPi(π − directionRad) ; targetDirectionRad ← wrapPi(π − targetDirectionRad)
   if x > W:  x ← 2W − x ; the same two mirrors
   if y < 0:  y ← −y   ; directionRad ← wrapPi(−directionRad) ; targetDirectionRad ← wrapPi(−targetDirectionRad)
   if y > H:  y ← 2H − y ; the same two mirrors
   clamp x to [0, W] and y to [0, H]
```

`cos` and `sin` in step 6 are `java.lang.StrictMath.cos` and `java.lang.StrictMath.sin`
(`prng.md` REQ-P-7).

Rules:

- **SR-1** `while`, not `if`: two events can fall in one second (rare) and both are handled.
- **SR-2** The equality branch `targetSpeed = speed` sets `acceleration = 0` and consumes **no**
  acceleration draw (corrected from the paper, p. 5: "a is set to 0 if v*(t*) = v(t*)").
- **SR-3** The turn during a curve is `Δφ(t*)·Δt/Δt_c` per step (with `Δt = 1 s`), i.e.
  `turnStepRad`; the direction is steered towards the target until it is reached (`|d| ≤
  |turnStepRad|`), then `turnStepRad = 0` (eq. (7), p. 5; the earlier spec used a fixed 0.2 rad/step cap;
  this version follows eq. (7)).
- **SR-4** Reflection is specular (vertical wall `θ → π − θ`, horizontal wall `θ → −θ`) and
  mirrors the target direction as well; a pending curve continues towards the mirrored target
  with the same `|turnStepRad|`. Each wall mirror of step 7 adds 1 to the diagnostic
  `reflectionCount` of §3 (a `move` that hits a vertical and a horizontal wall adds 2); the
  diagnostic is never in a trace and consumes no draw.
- **SR-5** The order inside a `move` is: speed events, direction events, speed update, direction
  update, position, reflection.

## 5. Streams, draw order and count

Streams (`prng.md` REQ-P-1): device `k` draws only from `seed(seed64, k)`; the streams are
independent (REQ-P-2). All draws are `uniform01` (`prng.md` DEF-P-3); `nextExponential` is
`exponential` (`prng.md` DEF-P-7: one `uniform01`, `logFixed`).

Constructor: 4 `uniform01` (target speed, direction, two event times). Per `move`: **3 per speed
event** (target, acceleration, next time; **2** when `targetSpeed = speed`), **3 per direction
event** (target direction, curve time, next time); 0 when there is no event. **SR-6** the order
within an event is the order of the lines above. `cos`, `sin` and the constant `2π` are used in
the position step; `sin`, `cos` are `StrictMath.sin`, `StrictMath.cos` (`prng.md` §5, REQ-P-7).

## 6. Output trace

Rows `(t, id, toCm(x), toCm(y))`. Metadata: `generator = SmoothRandom`,
`generator_version = 2.2.0`, `area`, `devices`, `duration`, `dt = 1`,
`seed`, `params` (sorted merge: the eight keys of §2 plus `minSpeed`, `maxSpeed`, `waitTime`;
`prefSpeeds` keeps its `v:p|v:p` form), `config_sha256`,
`rng = xoshiro256starstar-1.0`. Example `params` for the reference line:
`curveTimeMax=10;curveTimeMin=2;directionChangeRate=0.016666666666666666;maxAccel=1;maxSpeed=15;minAccel=-1;minSpeed=5;prefSpeeds=5:0.25|10:0.25|15:0.25;speedChangeRate=0.016666666666666666;waitTime=0`
(its `config_sha256` is in `trace-format.md` REQ-T-11).

## 7. Validation tests

| Test | Setup | Expected | Tolerance |
|---|---|---|---|
| SR1 | `sampleSmoothRandomTargetSpeed(Random(7), 15.0, [(5.0,0.25),(10.0,0.25),(15.0,0.25)])`, n = 200 000 | `P(5) = P(10) = P(15) = 0.25`; continuous part `U(0,15)` with mass 0.25; each atom 50 000 ± 774 | χ²(3) ≤ 16.266; KS of the continuous draws ≤ 0.0073 |
| SR2 | reference configuration, N = 4000, T = 600, `Random(42)`; `speedChangeEvents` and `directionChangeEvents` | Poisson(10): mean 10; bin probabilities 0.0293, 0.1910, 0.3628, 0.2814, 0.1085, 0.0270 for [0,5), [5,8), [8,11), [11,14), [14,17), [17,∞) | χ²(5) ≤ 20.515 each; \|mean − 10\| ≤ 0.20 |
| SR3 | reference configuration, `Random(13)`, `Area(5000,5000)`, N = 200, T = 3000; the reflection of a step is `reflectionCount` (§3) increased by the `move`: it is read before and after each `move` | `0 ≤ speed ≤ 15`, `|Δspeed| ≤ 1.0`, `|Δdirection| ≤ π/2` on every step **without** a reflection (≤ π on a reflection step), `0 ≤ x, y ≤ 5000`, finite, at least one reflection (`reflectionCount` > 0) | exact (1e−12) |
| SR4 | reference configuration, `Random(42)`, N = 4000, T = 600; speed at T | mean 9.371, sd 4.015; 15-bin histogram | 0.254; 0.18; χ²(14) ≤ 36.123 |
| SR5 | same run as SR4 | positions uniform (10×10), direction uniform (12 bins) | χ²(99) ≤ 148.23; χ²(11) ≤ 31.264 |
| SR6 | `Random(21)` at T = 100 and `Random(22)` at T = 600, N = 4000 each | both means equal 9.371 | \|mean₁₀₀ − mean₆₀₀\| ≤ 0.36; each within 0.36 |
| TC-51 | the sampler unit test of SR1 with `prefSpeeds` from the reference line | atom counts and continuous KS as SR1 | as SR1 |
| TC-52 | the invariants of SR3 on the reference run | as SR3 | exact |
| TC-43 | metadata fields | exact | exact |
| TC-35 | determinism | identical bytes | exact |

Reference configuration (the line whose `config_sha256` is in `trace-format.md`):
`5,5000,5000,600,50,SmoothRandom,5,15,0,42,-1,,prefSpeeds=5:0.25|10:0.25|15:0.25;maxAccel=1;minAccel=-1;speedChangeRate=0.016666666666666666;directionChangeRate=0.016666666666666666;curveTimeMin=2;curveTimeMax=10`,
N = 4000 cars for the statistical tests above, T = 600.

## 8. Expected statistics

- Speed: stationary mean 9.371 m/s, sd 4.015 (reference configuration; SR4).
- Speed and direction change events: Poisson with mean `λ·T` (10 in 600 s at 1/60 s⁻¹).
- Positions and directions: uniform at stationarity (SR5).
- Invariants: `0 ≤ speed ≤ maxSpeed`; per step `|Δspeed| ≤ max(|maxAccel|, |minAccel|)`;
  `|Δdirection| ≤ π·Δt/curveTimeMin` (≤ π/2 with the default curveTimeMin = 2 s) on a
  non-reflecting step; a reflection step can change the heading by up to π.
- RNG draws: constructor 4; per move as §5.
