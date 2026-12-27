# IKTM replay fixtures: the synthetic 10-trace pool of `generators/iktm.md` §7

Every file here is **synthetic**. It is written by `make_fixtures.py` (in this directory) and
no recorded vehicle data is read: the pool is *not* IKTM
output and is not a sample of any other pool. `make_fixtures.py` draws the speeds and heading
changes from a 64-bit linear congruential generator (Knuth's MMIX constants, seed 20261221), a
scripted stand-in written only to exercise the replay of `tools/iktm_trace.py`. No checkpoint,
no model and no dataset is involved; no claim is made about IKTM's distribution.

The pool schema is `spec/generators/iktm.md` §2 , header exactly
`trace_id,step,v_mps,dtheta_rad,stop,target_duration_s`. The fixture is 10 traces (ids 0..9),
trip lengths `T` = 2, 12, 35, 60, 78, 90, 105, 130, 160, 220 (rows `T + 1`), 902 rows; `v_mps`
in `[0, 13.9]` with 6 decimals (one row at the clamp 13.9 per trace where the draw allows it),
`dtheta_rad` in `(-pi, pi]` with 9 decimals, row 0 `v = 0, dtheta = 0, stop = 0`, `stop = 1` on
the last row only. Traces 2, 5 and 8 are **early stops**: `target_duration_s` is 7, 12 and 20 s
above the last step; the other seven have `target_duration_s` equal to the last step.

`iktm_fixture_10_expected.csv` is the reference integration in the relative frame:
`theta_t = theta_{t-1} + dtheta_t`,
`p_t = p_{t-1} + v_t (cos(theta_{t-1} + dtheta_t/2), sin(theta_{t-1} + dtheta_t/2))`,
`p_0 = (0, 0)`, `theta_0 = 0`, 9 decimals. It is computed from the pool text read back from
the file, by an integration written in `make_fixtures.py` independently of
`tools/iktm_trace.py`. `tools/test_iktm_trace.py` compares the generator's replay (origin =
current position, heading = the drawn `heading0`) with this file (`TC-53`, the midpoint rule).

Regenerate (once; the tests read the files and never run the script):

```
cd kotlin
python3 src/test/resources/iktm/make_fixtures.py
```

## Files and their SHA-256

The machine-readable list is `SHA256SUMS` (sha256sum format), checked by
`tools/test_iktm_trace.py::FixturesTest`.

| Fixture | Bytes | SHA-256 | Contents |
|---|---:|---|---|
| `iktm_fixture_10.csv` | 29511 | `85b16e4e1bf00083fe5782cbe9cb792f44d9f9ed91a1041ba14311f0e8d53d90` | the 10-trace pool, 902 rows |
| `iktm_fixture_10_expected.csv` | 40755 | `50588a76349746a72aa4f75493980091f7e5db2b0112e4f055303d2c8952f3bd` | per trace, step, `x_m`, `y_m`, `heading_rad` (M1, origin (0, 0)) |

Not fixtures: `make_fixtures.py` (writes them; not run by the tests), `SHA256SUMS`, this file.

The processor line the tests use (`tools/test_iktm_trace.py`, `make_line`) is

```
<N>,<W>,<L>,<T>,50,IKTM,0,15,0,<seed>,-1,,poolFile=src/test/resources/iktm/iktm_fixture_10.csv;poolSha256=<hex of the pool>
```

(`poolFile` is relative to the repository root, the working directory of the tests.)
