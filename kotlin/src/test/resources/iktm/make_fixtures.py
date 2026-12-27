#!/usr/bin/env python3
"""Write the synthetic IKTM trace-pool fixtures of the tests (`generators/iktm.md` §7).

    src/test/resources/iktm/iktm_fixture_10.csv            the 10-trace pool
    src/test/resources/iktm/iktm_fixture_10_expected.csv   positions and headings of each trace
                                                           (origin (0, 0), heading 0)
    src/test/resources/iktm/SHA256SUMS                     sha256sum format of the two files

Run from the repository root (once; the tests read the files and never run this script):

    python3 src/test/resources/iktm/make_fixtures.py

**These values are not IKTM output.** No checkpoint, no model and no recorded vehicle data are
used: the speeds and heading changes come from a 64-bit linear congruential generator (the MMIX
constants below) seeded with 20261221, a scripted stand-in written only to exercise the replay
of `tools/iktm_trace.py`. No recorded vehicle data is read and no dataset is downloaded.
The pool satisfies the schema of `iktm.md` §2: header
`trace_id,step,v_mps,dtheta_rad,stop,target_duration_s`; `trace_id` 0..9; `step` 0..T contiguous
from 0; `v_mps` in [0, 13.9] with 6 decimals; `dtheta_rad` in (-pi, pi] with 9 decimals; row 0
`v = 0, dtheta = 0, stop = 0`; `stop = 1` on the last row only; `target_duration_s` equal on all
rows of a trace and >= its last step (three traces of the ten are early stops, target > T).

The expected file is the reference integration in the relative frame: `theta_t =
theta_{t-1} + dtheta_t`, `p_t = p_{t-1} + v_t (cos(theta_{t-1} + dtheta_t/2),
sin(theta_{t-1} + dtheta_t/2))`, `p_0 = (0, 0)`, `theta_0 = 0`, printed with 9 decimals. It is
computed from the pool text as written (read back from the file), so the test compares the
generator's replay with a second, independent integration of the same numbers.
"""

from __future__ import annotations

import hashlib
import math
from pathlib import Path

HERE = Path(__file__).resolve().parent
POOL = HERE / "iktm_fixture_10.csv"
EXPECTED = HERE / "iktm_fixture_10_expected.csv"
SUMS = HERE / "SHA256SUMS"

HEADER = "trace_id,step,v_mps,dtheta_rad,stop,target_duration_s"
EXPECTED_HEADER = "trace_id,step,x_m,y_m,heading_rad"

# The trip lengths (last step T) of traces 0..9; rows per trace = T + 1.
DURATIONS = [2, 12, 35, 60, 78, 90, 105, 130, 160, 220]
# Early stops: trace index -> target_duration_s - last step (target > last step).
EARLY = {2: 7, 5: 12, 8: 20}
MAX_SPEED = 13.9
ANGLE = 3.141592653  # the largest |dtheta| written with 9 decimals (pi rounds up to ...654)
FIXTURE_SEED = 20261221

MASK64 = (1 << 64) - 1


class Lcg:
    """A 64-bit linear congruential generator (Knuth's MMIX constants); the fixture device."""

    def __init__(self, seed: int) -> None:
        self.state = seed & MASK64

    def next_word(self) -> int:
        self.state = (self.state * 6364136223846793005 + 1442695040888963407) & MASK64
        return self.state

    def unit(self) -> float:
        """A double in [0, 1): the top 53 bits of one output word."""
        return (self.next_word() >> 11) * (2.0 ** -53)


def build_pool() -> str:
    """The text of the 10-trace pool (header + rows), see the module docstring."""
    lcg = Lcg(FIXTURE_SEED)
    out = [HEADER]
    for trace_id, duration in enumerate(DURATIONS):
        target = duration + EARLY.get(trace_id, 0)
        rows = [(0, 0.0, 0.0, 0)]
        for step in range(1, duration + 1):
            r = lcg.unit()
            if r < 0.15:
                v = 0.0
            elif r > 0.985:
                v = MAX_SPEED
            else:
                v = min(MAX_SPEED, round(MAX_SPEED * lcg.unit(), 6))
            if lcg.unit() < 0.10:
                dtheta = 0.0
            else:
                dtheta = round((2.0 * lcg.unit() - 1.0) * ANGLE, 9)
            rows.append((step, v, dtheta, 0))
        last = rows[-1]
        rows[-1] = (last[0], last[1], last[2], 1)
        for step, v, dtheta, stop in rows:
            out.append("%d,%d,%.6f,%.9f,%d,%d" % (trace_id, step, v, dtheta, stop, target))
    return "\n".join(out) + "\n"


def read_pool(text: str):
    """Parse the written pool text: [(trace_id, [(step, v, dtheta), ...]), ...]."""
    traces = []
    for line in text.splitlines()[1:]:
        trace_id, step, v, dtheta, _stop, _target = line.split(",")
        trace_id, step = int(trace_id), int(step)
        if trace_id == len(traces):
            traces.append([])
        traces[trace_id].append((step, float(v), float(dtheta)))
    return traces


def integrate(rows):
    """The path in the relative frame from origin (0, 0) and heading 0: [(step, x, y, theta)]."""
    x = 0.0
    y = 0.0
    theta = 0.0
    out = [(0, 0.0, 0.0, 0.0)]
    for step, v, dtheta in rows[1:]:
        mid = theta + dtheta / 2.0
        x += v * math.cos(mid)
        y += v * math.sin(mid)
        theta += dtheta
        out.append((step, x, y, theta))
    return out


def build_expected(pool_text: str) -> str:
    """The expected positions and headings of every trace (9 decimals)."""
    out = [EXPECTED_HEADER]
    for trace_id, rows in enumerate(read_pool(pool_text)):
        for step, x, y, theta in integrate(rows):
            out.append("%d,%d,%.9f,%.9f,%.9f" % (trace_id, step, x, y, theta))
    return "\n".join(out) + "\n"


def sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("ascii")).hexdigest()


def main() -> None:
    pool_text = build_pool()
    expected_text = build_expected(pool_text)
    POOL.write_text(pool_text, encoding="ascii", newline="")
    EXPECTED.write_text(expected_text, encoding="ascii", newline="")
    SUMS.write_text(
        "%s  %s\n%s  %s\n" % (sha256_text(pool_text), POOL.name,
                              sha256_text(expected_text), EXPECTED.name),
        encoding="ascii", newline="")
    print("wrote %s (%d bytes, sha256 %s)" % (POOL.name, len(pool_text), sha256_text(pool_text)))
    print("wrote %s (%d bytes, sha256 %s)" % (EXPECTED.name, len(expected_text),
                                              sha256_text(expected_text)))


if __name__ == "__main__":
    main()
