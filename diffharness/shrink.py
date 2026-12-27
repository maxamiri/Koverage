#!/usr/bin/env python3
"""Delta debugging of a failing corpus case (conformance.md §5).

Reduces a trace and its settings while the property "the two engines differ" still holds:

    the settings   K (history), r (radius), the area, T (duration), N (devices)
    the rows       one row at a time while the property holds

The search is greedy and deterministic: the candidate lists are fixed, and every accepted
reduction is kept before the next one is tried. A reduced case is saved as

    <out>/trace.kvt        the minimal trace (canonical `kvtrace 1`, hand metadata)
    <out>/settings.json    the settings that go with it
    <out>/diff.json        the first differing series row of the two engines
    <out>/README.md        filled in by the operator: the classification

Command line
    shrink.py --trace T.kvt --settings '{"area": "10x10", "range": "disk", "radius_m": 1,
              "history": -1}' --kotlin "<cmd>" --rattle "<cmd>" --out diffharness/repro/<slug>
              [--runs 400]

The two command templates are those of `run.py` (placeholders {trace} {area} {range}
{radius_m} {radius_opt} {history} {out}). A different property is expressed by the templates:
the file never decides what "differ" means, it asks the two commands.
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

HARNESS = Path(__file__).resolve().parent
sys.path.insert(0, str(HARNESS))
sys.path.insert(0, str(HARNESS.parent / "tools"))

import harness_common as hc  # noqa: E402
import kvtrace_io as kt  # noqa: E402


class Runner:
    """Runs the two engines on one candidate and answers "do they differ?"."""

    def __init__(self, args, classpath: str):
        self.args = args
        self.classpath = classpath
        self.runs = 0

    def compare(self, trace: Path, settings: dict):
        """Returns (differ: bool, detail: dict or None)."""
        self.runs += 1
        case = {"name": "candidate", "settings": settings}
        with tempfile.TemporaryDirectory(prefix="koverage-shrink-") as tmp:
            results = {}
            for label, template in (("kotlin", self.args.kotlin), ("rattle", self.args.rattle)):
                prefix = os.path.join(tmp, label)
                values = hc.case_values(case, str(trace), prefix, self.classpath)
                argv = hc.substitute(template, values)
                try:
                    proc = subprocess.run(argv, capture_output=True, text=True,
                                          timeout=self.args.timeout, cwd=str(hc.ROOT))
                except (OSError, subprocess.TimeoutExpired) as exc:
                    return False, {"error": str(exc)}
                results[label] = {
                    "exit": proc.returncode,
                    "series_sha256": hc.sha256_file(prefix + ".series.csv"),
                    "summary_sha256": hc.sha256_file(prefix + ".summary.csv"),
                    "error": hc.first_line(proc.stderr) if proc.returncode != 0 else "",
                    "series": (Path(prefix + ".series.csv").read_bytes()
                               if Path(prefix + ".series.csv").is_file() else b""),
                }
        kotlin = results["kotlin"]
        rattle = results["rattle"]
        if kotlin["exit"] != rattle["exit"]:
            return True, {"kind": "exit", "kotlin": kotlin["exit"], "rattle": rattle["exit"]}
        if kotlin["exit"] != 0:
            different = kotlin["error"] != rattle["error"]
            return different, ({"kind": "error", "kotlin": kotlin["error"],
                                "rattle": rattle["error"]} if different else None)
        if kotlin["series_sha256"] != rattle["series_sha256"]:
            return True, {"kind": "series", "diff": first_row(kotlin["series"], rattle["series"])}
        if kotlin["summary_sha256"] != rattle["summary_sha256"]:
            return True, {"kind": "summary", "kotlin": kotlin["summary_sha256"],
                          "rattle": rattle["summary_sha256"]}
        return False, None


def first_row(expected: bytes, actual: bytes) -> dict:
    """The smallest t at which two series files differ."""
    def rows(data: bytes):
        out = {}
        for line in data.decode("ascii", "replace").splitlines():
            fields = line.split(",")
            if len(fields) == 3 and fields[0].isdigit():
                out[int(fields[0])] = (fields[1], fields[2])
        return out

    left = rows(expected)
    right = rows(actual)
    for t in sorted(set(left) | set(right)):
        if left.get(t) != right.get(t):
            detail = {"t": t, "kotlin": left.get(t), "rattle": right.get(t)}
            if left.get(t) and right.get(t):
                detail["delta_covered"] = int(right[t][0]) - int(left[t][0])
                detail["delta_history"] = int(right[t][1]) - int(left[t][1])
            return detail
    return {"t": None}


def write_trace(path: Path, meta, rows):
    """Writes a canonical trace from an existing metadata object and row list."""
    kt.write(path, meta, rows)


def load(trace: Path):
    meta, rows = kt.read(trace)
    return meta, rows


def shrink_meta(meta, width, length, devices, duration, version=1, reach_model=None):
    """A copy of [meta] with the reduced area, device count and duration (hand metadata)."""
    line = "%d,%d,%d,%d,0,hand,0,0,0,none,-1," % (devices, width, length, duration)
    return kt.TraceMeta(
        area_x=width, area_y=length, config_sha256=kt.config_sha256(line), devices=devices,
        duration=duration, generator="hand", generator_version="1", params="", seed="none",
        version=version, reach_model=reach_model)


def restrict(rows, devices, duration, width, length, reach_values=None):
    """Rows with id < devices and t <= duration, coordinates clipped to the reduced area."""
    out = []
    for row in rows:
        if row.id >= devices or row.t > duration:
            continue
        x = min(row.x_cm, 100 * width)
        y = min(row.y_cm, 100 * length)
        reach_cm = row.reach_cm
        if reach_cm is None and reach_values is not None:
            reach_cm = reach_values
        out.append(kt.Row(row.t, row.id, x, y, reach_cm))
    return out


HISTORY_RANK = {-1: 0, 0: 1, 1: 2, 2: 3}


def candidates_settings(settings: dict, duration: int):
    """The settings tried in order: a strictly simpler K (by rank), then a smaller radius.

    Only a candidate of a strictly lower rank than the current value is offered, so the greedy
    loop cannot oscillate between two values that both keep the engines apart.
    """
    out = []
    current_rank = HISTORY_RANK.get(settings["history"], 99)
    for history in sorted(HISTORY_RANK, key=HISTORY_RANK.get):
        if HISTORY_RANK[history] < current_rank and (history <= 0 or history <= duration):
            out.append(dict(settings, history=history))
    radius = settings.get("radius_m")
    if radius not in (None, 0):
        for candidate in (0, 1, 2, radius // 2):
            if candidate < radius:
                out.append(dict(settings, radius_m=candidate))
    return out


def shrink(trace: Path, settings: dict, runner: Runner, max_runs: int):
    """Greedy reduction; returns (settings, trace_text, rows, detail)."""
    meta, rows = load(trace)
    width, length = meta.area_x, meta.area_y
    devices, duration = meta.devices, meta.duration
    reach_model = meta.reach_model
    version = meta.version
    reach_value = rows[0].reach_cm if rows and rows[0].reach_cm is not None else None

    with tempfile.TemporaryDirectory(prefix="koverage-shrink-work-") as tmp:
        work = Path(tmp) / "candidate.kvt"

        def try_candidate(new_settings, new_rows, new_w, new_l, new_n, new_t):
            nonlocal meta, rows, settings, width, length, devices, duration
            if runner.runs >= max_runs:
                return False
            new_meta = shrink_meta(meta, new_w, new_l, new_n, new_t, version, reach_model)
            try:
                write_trace(work, new_meta, new_rows)
            except ValueError:
                return False
            differ, detail = runner.compare(work, new_settings)
            if differ:
                meta, rows, settings = new_meta, new_rows, new_settings
                width, length, devices, duration = new_w, new_l, new_n, new_t
                return True
            return False

        detail = None
        differ, detail = runner.compare(trace, settings)

        # settings: K, then radius
        improved = True
        while improved:
            improved = False
            for candidate in candidates_settings(settings, duration):
                if try_candidate(candidate, rows, width, length, devices, duration):
                    improved = True
                    break

        # duration: smallest T that still differs (binary search on a prefix)
        low, high = 1, duration
        while low < high:
            mid = (low + high) // 2
            new_rows = restrict(rows, devices, mid, width, length)
            if new_rows and try_candidate(settings, new_rows, width, length, devices, mid):
                high = mid
            else:
                low = mid + 1
        # devices: smallest N
        low, high = 1, devices
        while low < high:
            mid = (low + high) // 2
            new_rows = restrict(rows, mid, duration, width, length)
            if new_rows and try_candidate(settings, new_rows, width, length, mid, duration):
                high = mid
            else:
                low = mid + 1

        # area: halve a side while the property holds
        for axis in (0, 1):
            improved = True
            while improved and runner.runs < max_runs:
                improved = False
                new_w = width // 2 if axis == 0 and width > 1 else width
                new_l = length // 2 if axis == 1 and length > 1 else length
                if (new_w, new_l) == (width, length):
                    break
                new_rows = restrict(rows, devices, duration, new_w, new_l)
                if new_rows and try_candidate(settings, new_rows, new_w, new_l, devices, duration):
                    improved = True

        # rows: delete one row at a time
        index = 0
        while index < len(rows) and runner.runs < max_runs:
            candidate = rows[:index] + rows[index + 1:]
            if candidate and try_candidate(settings, candidate, width, length, devices, duration):
                continue
            index += 1

        # final detail of the two engines on the minimum (rewrite the accepted trace: `work`
        # may still hold the last rejected candidate)
        write_trace(work, meta, rows)
        differ, detail = runner.compare(work, settings)
        if not differ:
            raise SystemExit("shrink: internal error, the reduced case does not differ")
        return settings, kt.render(meta, rows), rows, detail, meta


def main(argv) -> int:
    parser = argparse.ArgumentParser(prog="shrink.py", description=__doc__.splitlines()[0])
    parser.add_argument("--trace", required=True)
    parser.add_argument("--settings", required=True, help="the settings as a JSON object")
    parser.add_argument("--kotlin", required=True)
    parser.add_argument("--rattle", required=True)
    parser.add_argument("--out", required=True, help="the repro directory to write")
    parser.add_argument("--runs", type=int, default=400)
    parser.add_argument("--timeout", type=float, default=120.0)
    args = parser.parse_args(argv)
    args.harness = HARNESS
    settings = json.loads(args.settings) if args.settings.strip().startswith("{") else \
        json.loads(Path(args.settings).read_text(encoding="utf-8"))

    trace = Path(args.trace)
    if not trace.is_absolute():
        trace = (HARNESS / trace) if not trace.exists() else trace
    runner = Runner(args, hc.kotlin_classpath())
    differ, detail = runner.compare(trace, settings)
    if not differ:
        print("shrink: the two engines do not differ on this case; nothing to shrink")
        return 1
    new_settings, text, rows, detail, meta = shrink(trace, settings, runner, args.runs)

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    (out / "trace.kvt").write_text(text, encoding="ascii")
    (out / "settings.json").write_text(json.dumps(new_settings, indent=1) + "\n", encoding="utf-8")
    (out / "diff.json").write_text(json.dumps(detail, indent=1, sort_keys=True) + "\n",
                                   encoding="utf-8")
    print("shrink: %s -> %s (%d rows, %d x %d, N=%d, T=%d, %d runs)" % (
        trace.name, out, len(rows), meta.area_x, meta.area_y, meta.devices, meta.duration,
        runner.runs))
    print("shrink: settings %s" % json.dumps(new_settings, sort_keys=True))
    print("shrink: first diff %s" % json.dumps(detail, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
