#!/usr/bin/env python3
"""Write a `kvtrace 1` trace as a BonnMotion native movements file (the inverse of
bonnmotion2trace).

Normative definition: `spec/generators/bonnmotion-converter.md` BMC-5 (round trip),
`spec/conformance.md` TC-55.

Command line
    tools/trace2bm.py --trace <path> --out <path>

Output (BonnMotion native movements format, README §7 p. 17)
    One line per node (id 0, 1, ..., N-1), each line all its waypoints, one waypoint per
    sample: `t x y t x y ...`, with t = row.t - 1 (the sample time 0, 1, ..., T-1), single
    spaces between the numbers. Positions are written at the midpoint of their quantisation
    interval, (x_cm + 0.5) / 100 m, printed `%.3f` (see tools/kvconvert.py), so that `to_cm`
    of a written value is exactly the trace's `x_cm` and `bonnmotion2trace.py` of this file
    gives back the same rows.

    With the same --params, --tag, --area and --duration (the last sample time, T - 1) the
    second conversion gives a byte-identical trace when the first movements file is in this
    canonical form (BMC-5, TC-55).

An empty trace (duration 0 or devices 0) has no waypoint to write: exit 2.
The trace is read by tools/kvtrace_io.py (REQ-T-15; a parse error is its `kvtrace:` line,
exit 2).
"""

from __future__ import annotations

import argparse
import sys

import kvtrace_io as kt
import kvconvert as kc

PROG = "trace2bm"


def convert(args) -> None:
    """Read the trace and write the native movements file to `args.out`."""
    try:
        meta, rows = kt.read(args.trace)
    except kt.KvTraceError as exc:
        raise kc.TraceError(str(exc))
    if meta.devices == 0 or meta.duration == 0:
        raise kc.ConvertError("an empty trace has no waypoint to write")
    per_device = [None] * meta.devices
    for row in rows:
        line = per_device[row.id]
        if line is None:
            line = per_device[row.id] = []
        line.append("%d %s %s" % (row.t - 1,
                                  kc.metres_text(row.x_cm, meta.area_x),
                                  kc.metres_text(row.y_cm, meta.area_y)))
    text = "".join(" ".join(waypoints) + "\n" for waypoints in per_device)
    with open(args.out, "w", encoding="ascii", newline="\n") as fh:
        fh.write(text)


def main(argv) -> int:
    parser = argparse.ArgumentParser(
        prog="trace2bm.py",
        description="Write a kvtrace 1 trace as a BonnMotion native movements file.")
    parser.add_argument("--trace", required=True, help="the trace to read")
    parser.add_argument("--out", required=True, help="movements file to write")
    args = parser.parse_args(argv[1:])
    convert(args)
    return 0


if __name__ == "__main__":
    sys.exit(kc.run(PROG, main, sys.argv))
