#!/usr/bin/env python3
"""The definition-level oracle of the engine contract (DEF-1…DEF-9, DEF-13; TC-21).

It evaluates the definition (`engine.md` §1) directly and independently of the reference
algorithm (`engine.md` §3): for every time `t` it walks **every cell of the grid** and every
device and applies the predicate of the range model, stores the covered set `S_t` as a Python
set of cell indices, and computes `I_t`, `U_t`, `W_t^K` and the summary integers by set
operations. No boxes, no `last[]`, no `bucket[]`: it is the oracle the other two
implementations are compared with.

Cost `O(T·N·W·L)`: used for `W·L <= 800` and `T <= 40`.

Command line
    brute.py --trace T.kvt --area WxL --radius-m R|--range reach --history K --out PREFIX

writes `<PREFIX>.series.csv` and `<PREFIX>.summary.csv` in exactly the format of
`engine.md` §2.2 (DEF-11), so the files can be compared byte for byte with a core's output.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "tools"))
import kvtrace_io as kt  # noqa: E402


def disk_cells(area_x: int, area_y: int, radius: int, x_cm: int, y_cm: int):
    """`D(a)` of DEF-3: every cell of the grid within `radius` of the anchor, as cell indices."""
    ax, ay = x_cm // 100, y_cm // 100
    limit = radius * radius
    out = set()
    for i in range(area_x):
        dx = i - ax
        for j in range(area_y):
            dy = j - ay
            if dx * dx + dy * dy <= limit:          # DEF-3, closed disk (T3)
                out.add(i * area_y + j)
    return out


def reach_cells(area_x: int, area_y: int, reach_cm: int, x_cm: int, y_cm: int):
    """`D(a, R)` of DEF-13: `d2 <= (R·R) div 10^4`, every cell of the grid."""
    ax, ay = x_cm // 100, y_cm // 100
    q = (reach_cm * reach_cm) // 10_000
    out = set()
    for i in range(area_x):
        dx = i - ax
        for j in range(area_y):
            dy = j - ay
            if dx * dx + dy * dy <= q:
                out.add(i * area_y + j)
    return out


def oracle(trace_path, area_x: int, area_y: int, history: int, range_name: str,
           radius_m=None):
    """The definitions (DEF-4…DEF-8) for one trace; returns (rows, summary, meta).

    rows: list of (t, covered_cells, history_cells); summary: the DEF-8 integers and strings.
    """
    meta, rows = kt.read(trace_path)
    if meta.area_x != area_x or meta.area_y != area_y:
        raise ValueError("area %dx%d does not match the trace area %s" % (area_x, area_y, meta.area))
    if range_name == "disk":
        if meta.version != 1 or radius_m is None:
            raise ValueError("the disk model needs a kvtrace 1 trace and a radius")
    elif range_name == "reach":
        if meta.version != 2:
            raise ValueError("the reach model needs a kvtrace 2 trace")
    else:
        raise ValueError("unknown range model %r" % range_name)
    if history >= 1 and history > meta.duration:
        raise ValueError("history %d > duration %d" % (history, meta.duration))

    times = {}
    for row in rows:
        times.setdefault(row.t, []).append(row)

    sets = {}
    for t in range(1, meta.duration + 1):
        covered = set()
        for row in times.get(t, []):
            if range_name == "disk":
                covered |= disk_cells(area_x, area_y, radius_m, row.x_cm, row.y_cm)
            else:
                covered |= reach_cells(area_x, area_y, row.reach_cm, row.x_cm, row.y_cm)
        sets[t] = covered

    with open(trace_path, "rb") as handle:
        trace_sha = kt.sha256_hex(handle.read())

    series = []
    union_cells = set()
    for t in range(1, meta.duration + 1):
        union_cells |= sets[t]
        if history >= 1:
            low = max(1, t - history + 1)             # lo(t), T8/T9
            window = set()
            for s in range(low, t + 1):
                window |= sets[s]
            history_cells = len(window)
        else:
            history_cells = len(union_cells)          # U_t, K <= 0 (T12)
        series.append((t, len(sets[t]), history_cells))

    final_union = len(union_cells)
    if history >= 1:
        window_sum = sum(row[2] for row in series if row[0] >= history)
        window_count = meta.duration - history + 1
        mode = "window_mean"
        percent_num = 100 * window_sum
        percent_den = window_count * area_x * area_y
    else:
        window_sum = final_union
        window_count = 1
        mode = "union"
        percent_num = 100 * final_union
        percent_den = area_x * area_y

    summary = {
        "trace_version": meta.version,
        "trace_sha256": trace_sha,
        "area": (area_x, area_y),
        "range": range_name,
        "radius_m": radius_m,
        "history": history,
        "duration": meta.duration,
        "total_cells": area_x * area_y,
        "mode": mode,
        "window_sum": window_sum,
        "window_count": window_count,
        "final_union_cells": final_union,
        "percent_num": percent_num,
        "percent_den": percent_den,
        "series": series,
    }
    return summary


def series_text(result) -> str:
    """The bytes of `<prefix>.series.csv` (REQ-E-9…REQ-E-13, REQ-E-28)."""
    width, length = result["area"]
    out = []
    if result["trace_version"] == 2:
        out.append("koverage-coverage-series v2\n")
        out.append("trace_sha256=%s\n" % result["trace_sha256"])
        out.append("area=%dx%d\n" % (width, length))
        out.append("range=%s\n" % result["range"])
        out.append("history=%d\n" % result["history"])
    else:
        out.append("koverage-coverage-series v1\n")
        out.append("trace_sha256=%s\n" % result["trace_sha256"])
        out.append("area=%dx%d\n" % (width, length))
        out.append("radius_m=%d\n" % result["radius_m"])
        out.append("history=%d\n" % result["history"])
    out.append("t,covered_cells,history_cells\n")
    for t, covered, hist in result["series"]:
        out.append("%d,%d,%d\n" % (t, covered, hist))
    return "".join(out)


def summary_text(result) -> str:
    """The bytes of `<prefix>.summary.csv` (REQ-E-11…REQ-E-13, REQ-E-28)."""
    width, length = result["area"]
    out = []
    if result["trace_version"] == 2:
        out.append("koverage-coverage-summary v2\n")
        out.append("trace_sha256=%s\n" % result["trace_sha256"])
        out.append("area=%dx%d\n" % (width, length))
        out.append("range=%s\n" % result["range"])
        out.append("history=%d\n" % result["history"])
    else:
        out.append("koverage-coverage-summary v1\n")
        out.append("trace_sha256=%s\n" % result["trace_sha256"])
        out.append("area=%dx%d\n" % (width, length))
        out.append("radius_m=%d\n" % result["radius_m"])
        out.append("history=%d\n" % result["history"])
    out.append("duration=%d\n" % result["duration"])
    out.append("total_cells=%d\n" % result["total_cells"])
    out.append("mode=%s\n" % result["mode"])
    out.append("window_sum=%d\n" % result["window_sum"])
    out.append("window_count=%d\n" % result["window_count"])
    out.append("final_union_cells=%d\n" % result["final_union_cells"])
    out.append("percent_num=%d\n" % result["percent_num"])
    out.append("percent_den=%d\n" % result["percent_den"])
    return "".join(out)


def compute(trace_path, area_x, area_y, history, range_name, radius_m=None):
    """Convenience: the oracle's two output texts for one trace and settings."""
    result = oracle(trace_path, area_x, area_y, history, range_name, radius_m)
    return series_text(result), summary_text(result)


def parse_area(text: str):
    left, sep, right = text.partition("x")
    if not sep:
        raise argparse.ArgumentTypeError("area must be WxL, was %r" % text)
    return int(left), int(right)


def main(argv) -> int:
    parser = argparse.ArgumentParser(prog="brute.py", description=__doc__.splitlines()[0])
    parser.add_argument("--trace", required=True)
    parser.add_argument("--area", required=True, type=parse_area)
    parser.add_argument("--range", default="disk", choices=("disk", "reach"))
    parser.add_argument("--radius-m", type=int, default=None)
    parser.add_argument("--history", required=True, type=int)
    parser.add_argument("--out", required=True)
    args = parser.parse_args(argv)
    result = oracle(args.trace, args.area[0], args.area[1], args.history, args.range, args.radius_m)
    with open(args.out + ".series.csv", "w", encoding="ascii", newline="") as handle:
        handle.write(series_text(result))
    with open(args.out + ".summary.csv", "w", encoding="ascii", newline="") as handle:
        handle.write(summary_text(result))
    print("brute: %s t=1..%d final_union_cells=%d percent_num=%d percent_den=%d" % (
        args.trace, result["duration"], result["final_union_cells"], result["percent_num"],
        result["percent_den"]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
