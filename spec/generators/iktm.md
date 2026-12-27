# `IKTM` generator

    spec 1.0.0 · generator name `IKTM` · generator_version 1.2
    Python: tools/iktm_trace.py; draws from prng.md

## 1. Intent

Traces from the **Industrial Kinematic Trajectory Model** (IKTM) of Amiri & Eyers (2026,
arXiv:2609.22173; DOI 10.48550/arXiv.2609.22173): an autoregressive generator that emits, at
1 Hz, a speed `v_t` (m/s, clamped to `[0, 13.9]`) and a heading change `Δθ_t` (radians), with a
stop head; it is *coordinate-free* — no position, no absolute bearing, no site extent (paper
p. 10). Koverage includes it as the data-driven generative model, compared against the
Markov (`Enterprise`) and the classic models.

Since a generated sequence has no position, the generator **replays** a finite pool of sequences
into an area: the kinematic reconstruction is the midpoint rule, the boundary rule is
specular reflection, trips are chained, and a trip is placed at the
car's current position with a uniformly drawn initial heading. The pool is generated outside the
repository and is treated as "the IKTM generator"; the script only replays it.

## 2. Parameters

| Key | Unit | Constraint | Meaning |
|---|---|---|---|
| `poolFile` | path | — | the pool CSV |
| `poolSha256` | hex | `[0-9a-f]{64}` | SHA-256 of the pool file; the script MUST reject a mismatch (exit 2, `E_IKTM_POOL_SHA`) |
| `seed` | int | from column 10 | the RNG seed |

Both keys are in the generator line's `modelParams` (column 13) and therefore in the trace
`params`. The pool's own columns (header exactly):

```
trace_id,step,v_mps,dtheta_rad,stop,target_duration_s
```

`trace_id` `0…n−1`; `step` `0…T` contiguous from 0 per trace; `v_mps ∈ [0, 13.9]`; `dtheta_rad ∈
(−π, π]`; row 0 has `v = 0, dtheta = 0, stop = 0`; `stop = 1` only on a trace's last row and
required there; `target_duration_s` equal on all rows of a trace and `≥` its last step. Rows are
sorted by `(trace_id, step)`; the fields are written with 6 (`v`) and 9 (`dtheta`) decimals. The
loader MUST validate these rules and reject a violation with the 1-based pool line number: exit
2, no output file, one stderr line `iktm_trace: E_IKTM_POOL: pool line <n>: <detail>`.

**Command line.** `tools/iktm_trace.py --line '<generator line>' --out <path> [--pool <path>]`.
The pool is read from the line's `poolFile`; `--pool` is an optional override of the **location**
read only — the bytes read MUST still hash to the line's `poolSha256` (`E_IKTM_POOL_SHA`), and
the trace's `params` keeps the line's `poolFile` value.

## 3. State (per car)

`trace : Trace?` (the sequence being replayed: arrays `v[]`, `dtheta[]`, `stop[]`, rows `0…T`),
`step : int`, `heading : double` (radians).

## 4. Update rule

**`move(car)`**:

```
if trace = null or step ≥ trace.steps:  startTrip(car)

if step ≥ 1:                                    -- replay row `step`
    v ← trace.v[step] ;  dθ ← trace.dtheta[step]
    θprev ← heading
    θmid  ← θprev + dθ/2
    nx ← x + v·cos(θmid) ;  ny ← y + v·sin(θmid)
    θnew ← θprev + dθ
    -- specular reflection at the area walls (below): adjust nx, ny, θnew
    heading ← θnew ;  x ← nx ;  y ← ny
else:                                           -- row 0 is the BOS/rest token
    -- zero displacement; the heading was set by startTrip
step ← step + 1
```

`cos` and `sin` in `move` are Python's `math.cos` and `math.sin` (`prng.md` §5, REQ-P-9).

**`startTrip(car)`**:

```
u1 ← uniform01(state)                         -- draw 1: prng.md DEF-P-3
idx ← ⌊u1 · pool.size⌋                        -- trace index
u2 ← uniform01(state)                         -- draw 2
heading0 ← 6.283185307179586·u2               -- initial heading in radians
trace ← pool.traces[idx] ;  step ← 0 ;  heading ← heading0 ;  tripsStarted ← tripsStarted + 1
-- the origin is the car's current position (unchanged)
```

Rules:

- **IKTM-1** A trip starts when there is no trace or `step ≥ trace.steps`; the next `move`
  continues from the current position and heading (no resampling of the origin).
- **IKTM-2** Exactly **two draws per trip start**, in order: index, then heading. **No draw per
  replay step.**
- **IKTM-3** Row 0 of a trace is a zero-displacement step (BOS / rest).
- **IKTM-4** Row `step ≥ 1` moves by `v` metres with the **midpoint** heading `θprev + dθ/2`, then
  updates the heading by `dθ`.
- **IKTM-5** The last row (`stop = 1`) is replayed like any moving row; at the next `move` a new
  trip starts at the current position. A trip occupies `T + 1` simulation steps; there is no dwell
  beyond row 0.
- **IKTM-6** The scale factor is exactly 1 (m/s and 1 s); no fitting of a bounding box; the trace
  is not truncated to the area.

**Boundary (specular reflection).** For each axis independently, with `S` the area
side on that axis and `u` the unreflected coordinate:

```
m ← ((u mod 2S) + 2S) mod 2S ;        folded ← m if m ≤ S else 2S − m
k ← number of wall crossings folded into u  (0 for u ∈ [0,S];  ⌈|u|/S⌉ for u < 0;  ⌈(u−S)/S⌉ for u > S)
x-wall:  if k odd: θ ← π − θ        y-wall:  if k odd: θ ← −θ
```

Both axes are folded in sequence (corner reflection). In the reference configurations `v ≤ 13.9`
and `W, L ≥ 50`, so `k ∈ {0, 1}`; the folded form is specified so that the rule stays exact for
small test areas.

## 5. Streams, draw order and count for a full run

Streams (`prng.md` REQ-P-1): device `k` draws only from `seed(seed64, k)`; the streams are
independent (REQ-P-2). Per device: `x_k = W·u1`, `y_k = L·u2` (two successive `uniform01` draws,
in this order), then the replay of §4, whose only draws are the two `uniform01` draws of each
`startTrip` (index, heading). No draw is made per replay step.

**IKTM-7** the initial position of device `i` is `x = W·u`, `y = L·u` with two successive draws
of the device's stream.

**RNG.** The streams of `prng.md` (`xoshiro256**`, SplitMix64 seeding), `rng =
xoshiro256starstar-1.0` (`prng.md` REQ-P-3). CPython's `random` is not used: the
Python generator draws through the same functions as the Kotlin generators.
`logFixed` and `expFixed` are the fdlibm transcriptions of `prng.md` §4. `cos`, `sin` in §4 are
`math.cos`, `math.sin` of CPython, which call the platform's libm (`prng.md` §5, REQ-P-9): the
trace is bit-reproducible within the pinned worker image only, and the trace's `source` records
the Python version and the libm (C library) version — `source = CPython-<major.minor.micro>+
<libc>-<version>`, e.g. `CPython-3.12.4+glibc-2.36` (`trace-format.md` REQ-T-4).

## 6. Output trace

Rows `(t, id, to_cm(x), to_cm(y))`: the integration runs in double, `to_cm` is applied only when
the row is written (`trace-format.md` REQ-T-9). Metadata: `generator = IKTM`,
`generator_version = 1.2`, `source = CPython-<major.minor.micro>+<libc>-<version>` (the
Python version and the libm version of the worker image, e.g. `CPython-3.12.4+glibc-2.36`;
`prng.md` REQ-P-9), `pool_sha256 = <hex of
the pool file>`, `rng = xoshiro256starstar-1.0`, `seed = <cfg.seed>`, `params` = the line's
`params` string (which contains `poolFile` and `poolSha256`), `config_sha256` per REQ-T-11.

## 7. Validation tests

| Test | Setup | Expected |
|---|---|---|
| TC-53 | the 10-trace fixture (`iktm_fixture_10.csv` + its expected positions) | on steps that do not cross a wall: each step length **before** quantisation equals the trace's `v_t` to 1e-9 (midpoint rule) |
| TC-53 | same | on the same steps, after quantisation `|step length in cm − 100·v_t| ≤ 2√2 cm` (both axes quantised, each by < 1 cm) |
| TC-54 | same pool, same seed, twice | identical bytes (determinism) |
| TC-54 | reflection rate over a run: 20 seeds × 5 sinks × 600 steps on 5 000×5 000 with the 10-trace fixture pool | printed; ≤ 0.5 %, the prior is 0.137 % |
| TC-54 | a line whose `poolSha256` token is wrong | exit 2, `E_IKTM_POOL_SHA`, no output file |
| TC-43 | metadata fields | exact (`IKTM`, `1.2`, `CPython-…+glibc-…`/the image's libc, `xoshiro256starstar-1.0`, `pool_sha256`) |

## 8. Expected statistics

- Speeds: clamp `[0, 13.9]` m/s; the pool's marginal speed distribution is preserved exactly by
  the replay (an isometry per step), except that the signed turn sequence is mirrored after each
  reflection — IKTM's training distribution is left/right symmetric.
- Trip length: rows per trace = `T + 1`; expected trips per sink per 600-s run
  `1 + 600/E[D+1] = 6.48`.
- Reflection rate: `λ = P·v/(π·A) = 1.37·10⁻³ s⁻¹` at 5.39 m/s on 5 000×5 000 (0.137 % of
  device-steps); the test threshold 0.5 % is about 3.6× that expectation.
- RNG draws: 2 per car for the initial position; 2 per trip start; 0 per replay step.
