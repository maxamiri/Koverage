# `Enterprise` generator — the Markov model

    spec 1.0.0 · generator name `Enterprise` · generator_version 2.2.0
    Kotlin class Enterprise; draws from prng.md

## 1. Intent

This is the **Specialised Synthetic Mobility Model** of Amiri, Eyers & Huang (2024, DOI
10.1109/ITNAC62915.2024.10815387): two **Markov models**, one for speed changes and one for
direction changes. It is fitted to recorded vehicle movement from an industrial site: the speed
change (km/h) and the direction change (degrees) are each drawn from a speed-class-dependent
discrete exponential distribution, every 5 s, on an integer support (`0…80` km/h, `0…180` degrees);
the sign of a change is persistent (the same sign is kept until the drawn change is zero).
Koverage includes it as the data-driven model: the baseline that the IKTM model is compared with.

Model (Amiri et al. 2024): the random variable is a
change in **km/h** with probabilities proportional to `a·e^(−b·k)` over the class's integer
support. (`a` cancels in the normalisation: `p_k = e^(−b·k) / Σ_j e^(−b·j)`.)

## 2. Parameters

| Key | Unit | Range | Default | Meaning |
|---|---|---|---|---|
| `minSpeed` | m/s | `0 ≤ minSpeed ≤ maxSpeed`, finite | — (column 7) | lower speed bound; converted to `vMinKmh = minSpeed·3.6` |
| `maxSpeed` | m/s | finite | — (column 8) | upper speed bound; `vMaxKmh = maxSpeed·3.6` |
| `waitTime` | — | integer ≥ 0 | — (column 9) | **ignored** |

`waitTime` is not used. `modelParams` must be empty (unknown key = error).

**Speed classes** (`EnterpriseParams.speedClasses`; `(min, max)` in km/h, support `0…80`, amplitude
`a`, decay `b`):

| Class (km/h) | support | a | b |
|---|---|---|---|
| 0–20 | 0…80 | 0.7186 | 0.0999 |
| 20–40 | 0…80 | 0.7443 | 0.0999 |
| 40–60 | 0…80 | 0.5538 | 0.0896 |
| 60–100 | 0…80 | 0.5937 | 0.0999 |

**Direction classes** (`EnterpriseParams.directionClasses`; support `0…180` degrees):

| Class (km/h) | support | a | b |
|---|---|---|---|
| 0–20 | 0…180 | 0.3679 | 0.0647 |
| 20–40 | 0…180 | 0.5312 | 0.0982 |
| 40–60 | 0…180 | 0.7148 | 0.0999 |
| 60–100 | 0…180 | 0.7830 | 0.0999 |

**EM-1 (class selection, open-ended top class).** `selectClass(x, classes)` returns the first
class with `x ∈ [min, max)`; if none, the last class with `x ≥ min`; if none, an error. The last
class is therefore `60+` for every `x ≥ 60` (the published "Class 60+"; an `x` above 100 must not
fail). For integer `x` this agrees with the published labels `1–19, 20–39, 40–59, 60+`.

**EM-2 (value distribution).** `generateValue(x, table)` samples an integer from the selected
class's support `{0,…,K}` (`K = 80` speed, `180` direction) with
`p_k = a·e^(−b·k) / Σ_{j=0}^{K} a·e^(−b·j)`. Sampling is inverse CDF: `u ← uniform01` (`prng.md`
DEF-P-3); scan k = 0, 1, … accumulating `p_k`; return the first k with `Σ_{j≤k} p_j ≥ u`, else
the last index. The arithmetic is fixed: `E_k = expFixed(−b·k)` (`prng.md` DEF-P-8 with
`expFixed` DEF-P-9), `S = Σ_{j=0}^{K} E_j` summed in ascending `j` in binary64, `p_k = E_k / S`,
and the running sum `Σ_{j≤k} p_j` accumulated in ascending `k`. (The amplitude `a` of the
published table cancels and is not used, `p_k = a·E_k/(a·S) = E_k/S`; this differs from a
formula that multiplies by `a` only in the last bits, and it is the formula of this spec.)

## 3. State (per car)

```
firstRun : bool = true
speedKmh : double              current speed in km/h
directionDeg : int             0 ≤ directionDeg < 360
remainingTripTime : int
speedX, speedY : double        components of the velocity, m/s
previousSpeedSign, previousDirectionSign : int ∈ {−1, 0, 1}
reflectionCount : long         diagnostic
```

## 4. Update rule (`move`)

```
move(car):
    if firstRun:
        speedKmh      ← vMinKmh + (vMaxKmh − vMinKmh)·random.nextDouble()     -- draw 1
        directionDeg  ← random.nextInt(360)                                   -- draw 2
        remainingTripTime ← 5
        calculateSpeedComponents()
        firstRun ← false
    -- x axis: fold + reverse the direction by 180° per crossing
    (fx, cx) ← foldAxis(x + speedX, W)              -- foldAxis as in random-direction.md
    x ← fx
    if cx > 0:  reflectionCount += cx ; changeDirection(180·cx)
    -- y axis, using the components after any x reversal
    (fy, cy) ← foldAxis(y + speedY, H)
    y ← fy
    if cy > 0:  reflectionCount += cy ; changeDirection(180·cy)

    remainingTripTime ← remainingTripTime − 1
    if remainingTripTime = 0:
        classX ← ⌊speedKmh⌋                                  -- class of the speed in km/h
        proposedSpeedChange     ← generateValue(classX, speedTable)     -- draw (EM-2)
        proposedDirectionChange ← generateValue(classX, directionTable) -- draw (EM-2)
        remainingTripTime ← 5
        if proposedSpeedChange = 0: previousSpeedSign ← 0
        else if previousSpeedSign = 0: previousSpeedSign ← +1 if random.nextBoolean() else −1   -- draw
        speedKmh ← clamp(speedKmh + proposedSpeedChange·previousSpeedSign, vMinKmh, vMaxKmh)
        if proposedDirectionChange = 0: previousDirectionSign ← 0
        else if previousDirectionSign = 0: previousDirectionSign ← +1 if random.nextBoolean() else −1  -- draw
        changeDirection(proposedDirectionChange·previousDirectionSign)

changeDirection(δ):
    directionDeg ← floorMod(directionDeg + δ, 360)          -- in [0, 360)
    calculateSpeedComponents()

calculateSpeedComponents():
    rad ← radians(directionDeg)
    v   ← speedKmh / 3.6
    speedX ← v·cos(rad) ;  speedY ← v·sin(rad)
```

`cos` and `sin` in `calculateSpeedComponents` are `java.lang.StrictMath.cos` and
`java.lang.StrictMath.sin` (`prng.md` REQ-P-7).

Rules:

- **EM-3 (speed in km/h).** The drawn integer change is added in km/h and the clamp acts on
  `[vMinKmh, vMaxKmh]`; fractional `minSpeed`/`maxSpeed` are respected. (The SmartIoT2025 version rounded the change
  to integer m/s, which mapped 0–3 km/h to zero — see the expected statistics.)
- **EM-4 (direction).** The direction stays in `[0, 360)` (`floorMod`); a change of `180·cx`
  degrees is applied at each crossing, so two crossings leave it unchanged.
- **EM-5 (sign).** The sign is sticky: kept while nonzero proposals continue, reset to 0 by a
  zero proposal, and redrawn (one `nextBoolean`) the first time a non-zero proposal arrives with
  sign 0. This is the published rule, kept unchanged.
- **EM-6 (fold).** `foldAxis` with a crossing count is used: identical to the SmartIoT2025 version
  mirror for `speed ≤ min(W, L)`, and `0 ≤ x ≤ W`, `0 ≤ y ≤ L` holds for every speed.
- **EM-7 (update clock).** `remainingTripTime` is set to 5 on the first call and decremented on
  every call, so the change step happens on calls 5, 10, 15, … (every 5 s).

## 5. Streams, draw order and count

Streams (`prng.md` REQ-P-1): device `k` draws only from `seed(seed64, k)`; the streams are
independent (REQ-P-2). Notation of §4: `random.nextDouble()` is `uniform01` (`prng.md` DEF-P-3);
`random.nextInt(360)` is `bounded(s, 360)` (DEF-P-4); `random.nextBoolean()` is
`bounded(s, 2) = 1` (true when the drawn bit is 1; DEF-P-4 with `n = 2`).

Per device: initial position (2 draws), then the constructor (0 draws; the state is initialised by
`firstRun` on the first `move`). Per `move`: **2 draws on the first call** (initial speed,
initial direction); on an update call **2** (speed change, direction change — each an inverse-CDF
scan of EM-2 that consumes one `uniform01`) **plus 1 per sign drawn** (`bounded(s, 2)`); 0
otherwise. **EM-8** the order is: within an update, speed change, direction change, speed sign
(if needed), direction sign (if needed). In `calculateSpeedComponents`, `radians(d)` is
`d·0.017453292519943295`; `cos`, `sin` are `StrictMath.cos`, `StrictMath.sin` (`prng.md` §5,
REQ-P-7).

## 6. Output trace

Rows `(t, id, toCm(x), toCm(y))`. Metadata: `generator = Enterprise`,
`generator_version = 2.2.0`, `area`, `devices`, `duration`, `dt = 1`,
`seed`, `params = maxSpeed=…;minSpeed=…;waitTime=…`, `config_sha256`,
`rng = xoshiro256starstar-1.0`.

## 7. Validation tests

| Test | Setup | Expected |
|---|---|---|
| TC-44 | `5,5000,5000,600,50,Enterprise,5,15,0,42,-1,` twice; and a run with `seed = 42` on one car | identical bytes; every draw comes from the seeded stream (no `Math.random()` anywhere in the sources) |
| TC-45 | the change distribution of EM-2 for `b = 0.0999`: `p_0 = (1 − e^(−b))/(1 − e^(−81b))`, `Σ_{k=1}^{3} p_k` | `p_0 = 0.0951012`, `Σ_{k=1}^{3} p_k = 0.2344114`; for `b = 0.0896`: `p_0 = 0.0857636`, `Σ_{k=1}^{3} p_k = 0.2156553` (exact sums; agree with the closed form to 1e-15) |
| TC-46 | `minSpeed = maxSpeed = 10 m/s` (`vMinKmh = vMaxKmh = 36`): 100 cars, 100 steps | `speedKmh` stays in `[vMinKmh, vMaxKmh]` = `[36, 36]`; class selection is `floor(speedKmh)`; `directionDeg ∈ [0, 360)` |
| TC-47 | `maxSpeed = 50 m/s` (180 km/h): class selection at 60, 100, 150 km/h | the last class is used; no exception (the SmartIoT2025 version covered speeds up to 100 km/h) |
| TC-48 | a car at `(x, 5)` moving east with `W = 8`, speed 10 m/s | the fold reflects it at the true intersection; heading +180° per crossing; position in `[0, W]` |

## 8. Expected statistics

- **Speed change law.** `P(Δ = 0) = 0.0951012` (b = 0.0999), `P(1 ≤ Δ ≤ 3) = 0.2344114`.
  the SmartIoT2025 version gave `Δv = ⌊k/3.6⌋`, so `Δv = 0` for `k ∈ {0,1,2,3}` with probability 0.3295126; the
  addition of integer km/h is applied without truncation.
- **Initial speed.** Continuous uniform on `[vMinKmh, vMaxKmh]` (the publication does not specify
  it); **initial direction** uniform on `0…359`.
- **Speed clamp.** `speedKmh ∈ [vMinKmh, vMaxKmh]` always; with the repository lines
  (`minSpeed = 5`, `maxSpeed = 15` m/s) that is `[18, 54]` km/h.
- **Dwell.** None beyond the 5-s update clock.
- **RNG draws.** First call 2; update call 2 (+1 per sign drawn, at most 2); else 0.
