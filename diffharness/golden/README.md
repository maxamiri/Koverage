# Golden files (spec `conformance.md` §2)

The golden example is the hand-made trace of `conformance.md` §2 (218 bytes, SHA-256
`508412c019fc9c5af646842c7e18f47bad046f892e505324265979808282f4d9`) and its six output files
for `--area 10x10 --radius-m 1 --history -1`, `1` and `2`. The cases `G-golden-k-1`,
`G-golden-k1` and `G-golden-k2` of `corpus.json` use `trace.kvt` from this directory; the
expected outputs of those cases are the six files below (the same bytes as the specification's
table), not copies under `expected/`.

## How they were produced

- `trace.kvt` is a byte copy of `kotlin/src/test/resources/formats/golden.kvt` (the golden trace of
  S1, TC-1); `make_corpus.py` copies it here.
- The six output files are the Kotlin core's own output on that trace,
  `./gradlew --no-daemon core --args="--trace diffharness/golden/trace.kvt --area 10x10
  --radius-m 1 --history K --out <prefix>"` for `K = -1, 1, 2`, written by
  `python3 diffharness/run.py --emit-expected`.
- Each of the nine files was then checked against the SHA-256 values printed in
  `conformance.md` §2 and §2.1: `DifferentialCorpusTest.theGoldenFilesAreTheBytesOfTheSpecification`
  fails if any of them changes. `brute.py` (the definition-level oracle, D5.7) reproduces the
  same six files byte for byte on this trace with the three histories.

## SHA-256 (all files in this directory)

| File | Bytes | SHA-256 | Case (`corpus.json`) |
|---|---:|---|---|
| `trace.kvt` | 218 | `508412c019fc9c5af646842c7e18f47bad046f892e505324265979808282f4d9` | G-golden-k-1, G-golden-k1, G-golden-k2 (trace) |
| `G-golden-k-1.series.csv` | 181 | `fb7e5453626c9427f4f8eb49b45d96d72caabf0f0e45f364b1cae60ca2b757ee` | G-golden-k-1, `--history -1` |
| `G-golden-k-1.summary.csv` | 258 | `82f56b2a55bcf53a42905995f3c504259e022a1f90d55553b0fe508c0e8d2d1f` | G-golden-k-1 |
| `G-golden-k1.series.csv` | 180 | `ca7b2280a6087b9ff9f23ca7f4e1f3a9a8bf71299996018475d71e06aed0b0a3` | G-golden-k1, `--history 1` |
| `G-golden-k1.summary.csv` | 265 | `5b171e0d6e2ee7c7d2244087ac0a2f0da8be76d44686fe411d822301051f22de` | G-golden-k1 |
| `G-golden-k2.series.csv` | 180 | `e4df362925a824f2a91260864def51fa775260b3ea01e64ccc39c1962081dbb3` | G-golden-k2, `--history 2` |
| `G-golden-k2.summary.csv` | 263 | `83ffa67ae7e0eadc948963188d117126f1ec5418c070b68bb8b0efb74d032786` | G-golden-k2 |

The `kvtrace 2` example of `conformance.md` §2.1 (257 bytes, SHA-256
`f19bb2ff7347e12ad068ce834c76183990acc3db86d1e533dda298453eb1f8f3`) is not copied here: it
is the trace of the corpus case `F-example` (`corpus/F/F-example.kvt`, a byte copy of
`kotlin/src/test/resources/formats/golden-reach.kvt`) and its two output files are committed in
`expected/` (`F-example.series.csv` 182 bytes `377f7f6c…`, `F-example.summary.csv` 259 bytes
`c71459b5…`), the same bytes as §2.1.
