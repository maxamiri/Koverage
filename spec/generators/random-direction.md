# `RandomDirection` generator

    spec 1.0.0 · generator name `RandomDirection` · generator_version 2.2.0
    Kotlin class RandomDirection; draws from prng.md

## 1. Intent

The **Random Direction** model of Royer, Melliar-Smith & Moser (2001, DOI 10.1109/ICC.2001.937360):
a node picks a direction and a speed once, travels in a straight line until it reaches the boundary,
reflects there and continues. Koverage includes it as the classic "reflector" counterpoint to Random
Waypoint: with specular reflection its stationary position law is **uniform** on the box (PROP-16),
so it has no centre bias (the SmartIoT2025 version, which paused at the boundary, had more weight
near the boundary).

The rule: one 1-s step unfolds to a straight line and is folded back into the box exactly;
the car reaches the wall at the true intersection point, reflects there, and spends the remainder
of the step in the reflected direction (possibly several crossings if `speed > W` or `> L`).

## 2. Parameters

| Key | Unit | Range | Default | Meaning |
|---|---|---|---|---|
| `minSpeed` | m/s | `0 ≤ minSpeed ≤ maxSpeed`, finite | — (column 7) | lower bound of the speed draw |
| `maxSpeed` | m/s | finite, `≥ minSpeed` | — (column 8) | upper bound of the speed draw |

`waitTime` (column 9) is **ignored** by this model  (it was the maximum pause at a
boundary hit in the SmartIoT2025 version); it remains a validated configuration field. `modelParams` (column 13)
must be empty; an unknown key is an error.

## 3. State (per car)

```
angleDeg   : double      direction in degrees, 0 ≤ angleDeg < 360 (0 = +x, counter-clockwise)
speed      : double      m/s, constant for the whole run
reflectionCount : long   total wall crossings, diagnostic (not in the trace)
```

## 4. Update rule

**Constructor** (draw order):

```
angleDeg ← random.nextDouble(0.0, 360.0)                                  -- draw 1
speed    ← minSpeed + random.nextDouble()·(maxSpeed − minSpeed)           -- draw 2
```

**The fold function** `foldAxis(p, size) → (position, crossings)` for a coordinate `p` of an
unfolded particle moving with constant velocity in `[0, size]`:

```
period ← 2·size
m      ← p mod period                     -- in [0, period): floor-mod, m = p − period·⌊p/period⌋
folded ← if m ≤ size then m else period − m                    -- in [0, size]
crossings ← |⌊p / size⌋|                  -- number of wall crossings in [0, p]; a touch counts
return (folded, crossings)
```

**`move(car)`**:

```
rad ← radians(angleDeg)
(fx, cx) ← foldAxis(x + speed·cos(rad), W)
x ← fx
if cx is odd:  angleDeg ← (180 − angleDeg) mod 360          -- mirror at a vertical wall
(fy, cy) ← foldAxis(y + speed·sin(rad), H)
y ← fy
if cy is odd:  angleDeg ← (−angleDeg) mod 360               -- mirror at a horizontal wall
reflectionCount ← reflectionCount + cx + cy
```

(Each axis uses the direction as it stands after any reflection on the previous axis, so a step
that crosses both walls is reflected twice, in that order: vertical wall first, then horizontal.)

`cos` and `sin` in `move` are `java.lang.StrictMath.cos` and `java.lang.StrictMath.sin`
(`prng.md` REQ-P-7).

Rules:

- **RD-1** One continuous 1-s step, folded exactly: the step length is exactly `speed` before
  reflection and the path is the specular reflection of the straight segment (an isometry).
- **RD-2** A reflection at a vertical wall maps the heading `θ → 180° − θ`; at a horizontal wall
  `θ → −θ`; both modulo 360. Direction after `k` crossings on an axis: parity of `k` only.
- **RD-3** No pause at a wall; no random draw in `move`; `speed` never changes.
- **RD-4** Positions stay in `[0, W] × [0, L]` exactly, for every speed (including speeds larger
  than an area side, which fold several times in one step).
- **RD-5** `waitTime` is not used; the constructor parameter is kept for source compatibility.

## 5. Streams, draw order and count

Streams (`prng.md` REQ-P-1): device `k` draws only from `seed(seed64, k)`; the streams are
independent (REQ-P-2). Per device, in its own call order: initial position (2 draws: `x = W·u`,
`y = H·u`), then the constructor (2 draws: `angleDeg = 360.0·u`, `speed = minSpeed + u·(maxSpeed −
minSpeed)`). Then `t = 1…T`: 0 draws. **RD-6** total 4 draws per device, all at construction, all
`uniform01` (`prng.md` DEF-P-3).

`radians(a)` in §4 is `a·0.017453292519943295` (the binary64 nearest π/180); `cos` and `sin` are
`StrictMath.cos` and `StrictMath.sin` (`prng.md` §5, REQ-P-7).

## 6. Output trace

Rows `(t, id, toCm(x), toCm(y))`, `t = 1…T`. Metadata: `generator = RandomDirection`,
`generator_version = 2.2.0`, `area`, `devices`, `duration`, `dt = 1`,
`seed`, `params = maxSpeed=…;minSpeed=…;waitTime=…` (waitTime is in the config line and therefore
in `params`, although the model ignores it), `config_sha256`, `rng = xoshiro256starstar-1.0`.

## 7. Validation tests

| Test | Setup | Expected |
|---|---|---|
| TC-40 | `5,5000,5000,600,50,RandomDirection,5,15,0,42,-1,` twice; and a 1-car run with a fixed angle | identical bytes; the step length (Euclidean distance between consecutive rows before quantisation) equals `speed` for every step; reflected steps preserve it; positions in `[0, W] × [0, L]` |
| TC-41 | 20 000 cars, 4 000 steps, 5 000×5 000, 10×10 histogram of the final positions | χ² on 99 df below the V&V threshold; outer-ring share ≈ 0.36; all positions in `[0, 5000]` (a pilot run gave χ² = 106.04 on 99 df, outer-ring share 0.3585) |
| TC-42 | one car starting at `(x, 5)` with `angleDeg = 0`, `speed = 10`, `W = 8`: several steps | position follows the triangle wave of period `2W`; heading turns to `180° − θ` at each crossing; crossings counted |
| TC-42 | fold unit vectors: `foldAxis(0, W) = (0, 0)`; `foldAxis(W, W) = (W, 1)`; `foldAxis(1.5W, W) = (0.5W, 1)`; `foldAxis(−1, W) = (1, 1)`; `foldAxis(2.5W, W) = (0.5W, 2)`; touch at a wall counts one crossing | exact |

## 8. Expected statistics

- **Stationary position law:** uniform on `[0, W] × [0, L]` at every integer time (PROP-16). No
  burn-in is needed.
- **Speed:** constant, drawn once, `U[minSpeed, maxSpeed)`.
- **Reflection rate:** with `v = 5.39 m/s`, `W = L = 5 000`, about `v·P/(π·A) = 1.37·10⁻³ s⁻¹`
  (Crofton; 0.82 crossings per 600-s run, 0.137 % of device-steps) — the same order as the IKTM
  reflection threshold (`generators/iktm.md`).
- **RNG draws:** 2 per car at construction, 0 per step.
