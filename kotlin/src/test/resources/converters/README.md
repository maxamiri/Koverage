# Converter fixtures: synthetic inputs of the CV1–CV6 tests

Every file here is **synthetic**. It is written by `make_fixtures.py` (in this directory) from
the formats described in the spec chapters of `spec/`:

| Format | Source of the format description |
|---|---|
| BonnMotion 3.0.1 native movements file (`t x y` triples, one line per node) | `spec/generators/bonnmotion-converter.md` §1 (BonnMotion 3.0.1 `doc/README.pdf` §7 p. 17) |
| BonnMotion `TheONEFile` `.one` file (header `0.0 <duration> 0.0 <x> 0.0 <y>`, then `t i x y`) | `spec/generators/one-converter.md` ONEC-7 (README §7.7 p. 20) |
| the ONE external-movement file (header `minTime maxTime minX maxX minY maxY`, then `time id xPos yPos`) | `spec/generators/one-converter.md` §3 |
| `csv` (`id,t,x_m,y_m`) and `koverage-log` (`id,t,x,y`) | `spec/generators/recorded-trajectories.md` §2 |

**Provenance — what these files are not.** No BonnMotion and no the ONE installation was used:
the fixtures were written by hand (the script), not produced by those tools, so no claim is
made about RandomWaypoint statistics, about BonnMotion's output formatting in general, or about
any recorded vehicle data. No recorded vehicle data was read, no dataset was
downloaded, and no GPL code was copied. The paths are a seeded random walk on the centimetre
grid (`make_fixtures.py`, `walk`). The spec's CV1 fixture is described as "BonnMotion 3.0.1"
output and its sha256 as recorded in `src/test/resources/formats/README.md`; these fixtures
live in `converters/` instead (the task's allowance) and this file is the record of their
SHA-256. If a real BonnMotion-produced fixture replaces one of these later, regenerate
`SHA256SUMS` and this table.

**Why the round trips are byte-identical.** The trace-position `x_cm` is written to a source
file at the midpoint of its quantisation interval, `(x_cm + 0.5) / 100` m, printed `%.3f`
(`tools/kvconvert.py`, `metres_text`): `to_cm` of that decimal is exactly `x_cm`, and
`trace2bm.py` / `trace2one.py` write the same canonical form. The BonnMotion movements file has
one waypoint at every integer second, so `trace2bm` gives back exactly its text; the ONE file is
in `trace2one`'s canonical form (header `0 60 0 500 0 500`, `%.3f` positions). With the same
`--params`/`--tag`/`--area`/`--duration` the second conversion therefore has the same metadata,
`source_sha256` included, and the two traces are byte-identical (TC-55, TC-57).

## Files and their SHA-256

The machine-readable list is `SHA256SUMS` (sha256sum format), checked by
`tools/test_converters.py::FixturesTest`.

| Fixture | Bytes | SHA-256 | Written for |
|---|---:|---|---|
| `bm_rwp5_60.movements.gz` | 2453 | `f3257df58d56aa82da0ca147ff68a3b42de468323200d29e1eb67afc53c4149f` | CV1/TC-55: 5 node lines, waypoints `t = 0..60` (61 per node), 500×500 |
| `bm_rwp5_60.params` | 241 | `63358884b511b0003f920271aafe95b12562b2a7f3449658ac22830f32544b93` | CV1: `x=500`, `y=500`, `duration=60`, `randomSeed=42`, `mobilityModel=RandomWaypoint`, `minSpeed=1`, `maxSpeed=5` |
| `bm_interp_1node.movements` | 25 | `727693926ab55810f5669b9260d6a94a54522dd3106ece0c49f43de5df9f429e` | CV2/TC-56: waypoints `(0,0,0) (10,100,0) (20,100,50)`, area 100×100, duration 20 |
| `one_5nodes_60s.txt` | 6314 | `caf3f5af20c8864271cd1bbefdf86591a3329d28a7a3b756f27a748cc1f4b45a` | CV3/TC-57: header `0 60 0 500 0 500`, 5 ids, 61 samples (t = 0..60) |
| `bm_rwp5_60.one` | 6222 | `5c6492a87dc688f8ae6841f59345d61eb82eceb093bd35ff9e8f551d17c91ec6` | CV4/TC-58: header `0.0 60.0 0.0 500.0 0.0 500.0`, 5 ids, 60 samples (t = 0..59), same 5 paths |
| `real_cv5.csv` | 248 | `e7d2939bb00defc60cfaae0e356997a8ab4510fac27ae5b033b705e4dba005a1` | CV5/TC-59: 3 devices, 5 steps, header `id,t,x_m,y_m` |
| `real_cv5.log` | 244 | `4322773b081fce7bd9ba23393788845d89f85a2febbfa474ff7f1b5986fea462` | CV5/TC-59: the same 3×5 data as a position log, header `id,t,x,y`, t = 1..5 |
| `errors/bm_3d.movements` | 19 | `fc825ad89e349015e5f44dacb9e8c71c48b77cb3ebbb68f6179f795bbe58117f` | 3-D (quadruples) movements file: exit 2 |
| `errors/one_gap2s.txt` | 118 | `59a8504fc547b43aab64f59025bf9e75a525217a2a175eb73b1824093fedda08` | a 2-s interval: exit 2, `E_ONE_INTERVAL` |
| `errors/one_badid.txt` | 128 | `b098b68a0f29e8d6ed0b4c1866cd74ee8ed7c57563307025899065b42ffdfeeb` | a non-integer id: exit 2, `E_ONE_ID` |
| `errors/real_missing_row.csv` | 88 | `15c3c4159cc45b8a7dab9a9aa3330ab8804ea793944552602b79ce34e4dc431b` | CV6: id 1 has no row at t = 3: exit 2, `E_REAL_GAP` |
| `errors/real_gap.csv` | 73 | `26b6ae163e7eec2417892be8dbd893eb44534ab553e8d40161888ecf46b5f36f` | CV6: times 1, 2, 4, 5: exit 2, `E_REAL_GAP` |
| `errors/real_neg.csv` | 43 | `0ff08de4c1d8da420d9aac87c866572763b2e46563d9d62035d028a23ee0211a` | CV6: x = −1.5: exit 2, `E_REAL_COORD` |
| `errors/real_badid.log` | 103 | `05e054da6db02850ad286547ecf9e2b8d67d71a25dbef920ca30e3542ccc97bc` | CV6: ids 0, 1, 3: exit 2, `E_REAL_ID` |
| `errors/real_dup.csv` | 58 | `48a5a1003b7c7ee94f4e63417f95d9f0a82d8e52bd413f258839ab493c7e96eb` | CV6: `(0, 1)` twice: exit 2, `E_REAL_DUP` |

Not fixtures: `make_fixtures.py` (writes them; not run by the tests), `SHA256SUMS`, this file.

The SHA-256 of the **decompressed** movements text (what `bonnmotion2trace.py` puts in the
`source_sha256` token of `modelParams`) is
`6115cc2b3390b1fb699e1f1253fad92cf1396dc53d53e42bb660fe8dfaf4a965` (5687 bytes). The gzipped
file's own SHA-256 is the table's first row; `bonnmotion2trace.py` hashes the movements content,
not the gzip container, so that the `.movements.gz` fixture and the plain file `trace2bm.py`
writes pin the same movements (BMC-5).

## Trace SHA-256 of the round-trip tests (regenerated by the tests, not committed)

| Test case | Trace | SHA-256 |
|---|---|---|
| TC-55/CV1 (with `--params bm_rwp5_60.params --duration 60 --area 500x500`, no tag) | 5 nodes, T = 61 | `c80c76ae395819cc586bb3d42bbfab8651272fc35daf61d77aefaf6e451a2ba0` |
| TC-57/CV3 (`one2trace` of `one_5nodes_60s.txt`) | 5 nodes, T = 61 | `91423b8aae83d7d389a4afaeb6934c410ba8564e61edda9807818a53ee8dbc53` |
