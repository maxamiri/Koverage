#!/usr/bin/env python3
"""Write a `kvtrace 1` trace as a the ONE external-movement text file (the inverse of one2trace).

Normative definition: `spec/generators/one-converter.md` ONEC-8 (round trip),
`spec/conformance.md` TC-57.

Command line
    tools/trace2one.py --trace <path> --out <path>

Output (canonical external-movement text)
    <minTime maxTime minX maxX minY maxY>    one header line: `0 <T-1> 0 <W> 0 <H>`
    <time id x y>                            rows in trace order (t ascending, id ascending),
                                             time = t - 1, id 0..N-1
    Positions are written at the midpoint of their quantisation interval,
    (x_cm + 0.5) / 100 m, printed `%.3f` (see tools/kvconvert.py). `to_cm` of every written
    value is exactly the trace's `x_cm`, so `one2trace.py` of this file gives back the same
    rows; and because the metadata `source_sha256` is the SHA-256 of the input file, a file
    that is already in this canonical form gives back a byte-identical trace (TC-57).

An empty trace (duration 0 or devices 0) has no sample to write: exit 2.
The trace bytes are read by tools/kvtrace_io.py; the reading follows REQ-T-15 (an invalid
input trace is reported with its `kvtrace: E<nn> line <n>: <detail>` line, exit 2).
"""

from __future__ import annotations

import argparse
import sys

import kvtrace_io as kt
import kvconvert as kc

PROG = "trace2one"


def convert(args) -> None:
    """Read the trace and write the external-movement text to `args.out`."""
    try:
        meta, rows = kt.read(args.trace)
    except kt.KvTraceError as exc:
        raise kc.TraceError(str(exc))
    if meta.devices == 0 or meta.duration == 0:
        raise kc.ConvertError("an empty trace has no sample to write as external movement")
    lines = ["0 %d 0 %d 0 %d" % (meta.duration - 1, meta.area_x, meta.area_y)]
    for row in rows:
        lines.append("%d %d %s %s" % (row.t - 1, row.id,
                                      kc.metres_text(row.x_cm, meta.area_x),
                                      kc.metres_text(row.y_cm, meta.area_y)))
    with open(args.out, "w", encoding="ascii", newline="\n") as fh:
        fh.write("\n".join(lines) + "\n")


def main(argv) -> int:
    parser = argparse.ArgumentParser(
        prog="trace2one.py",
        description="Write a kvtrace 1 trace as a the ONE external-movement text file.")
    parser.add_argument("--trace", required=True, help="the trace to read")
    parser.add_argument("--out", required=True, help="external-movement file to write")
    args = parser.parse_args(argv[1:])
    convert(args)
    return 0


if __name__ == "__main__":
    sys.exit(kc.run(PROG, main, sys.argv))
