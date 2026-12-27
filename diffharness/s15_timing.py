#!/usr/bin/env python3
"""Wall time and peak RSS at thesis scale.

Measured on one machine, recorded, not graded:

  1. the S15 case, E1-like: W = L = 5000, r = 50, T = 101, K = 101 — one device on the E1 line
     (x_m = 500 + 10k, y_m = 2500, k = 0..100; kvs the swept-area case of the validation tests), 5 runs of
     each engine;
  2. a scaling series, one factor at a time, 3 runs a point: n (devices), r (radius), T
     (duration, x_m = 500 + 10(t-1)) and the area side (W = L, the others at the S15 case; the
     area points put the line at y_m = 1250 so that the disks are not clipped at 2500 × 2500).

Each run is one engine at a time (never the two engines at once). Before a run the 1-minute load
average is read from /proc/loadavg; a run is started only when it is below 4 — if it does not fall
below 4 within --max-wait the run starts anyway and `load_exceeded` is 1 in the raw table. Every
run's load, wall seconds and peak RSS (`os.wait4`, ru_maxrss, KiB) are written to raw.tsv, the
medians and ranges to summary.tsv; conditions.txt holds the CPU, JVM and date.

    python3 diffharness/s15_timing.py --out diffharness/results/timing \
        --rattle diffharness/rattle-bin/kcorebin
"""

from __future__ import annotations

import argparse
import math
import os
import platform
import statistics
import subprocess
import sys
import tempfile
import time
from pathlib import Path

HARNESS = Path(__file__).resolve().parent
sys.path.insert(0, str(HARNESS))
sys.path.insert(0, str(HARNESS.parent / "tools"))

import harness_common as hc  # noqa: E402
import kvtrace_io as kt  # noqa: E402

LOAD_LIMIT = 4.0
BASELINE_RUNS = 5
SCALING_RUNS = 3


def load1() -> float:
    """The 1-minute load average of the shared desktop (/proc/loadavg)."""
    return float(Path("/proc/loadavg").read_text().split()[0])


def wait_for_load(max_wait: float):
    """Waits until the 1-minute load average is below LOAD_LIMIT; returns (load, waited_s, exceeded)."""
    start = time.monotonic()
    while True:
        load = load1()
        if load < LOAD_LIMIT:
            return load, round(time.monotonic() - start, 1), False
        waited = time.monotonic() - start
        if waited >= max_wait:
            return load, round(waited, 1), True
        time.sleep(5)


def e1_rows(duration: int, devices: int, y_cm: int):
    """The E1-like rows: device d is at (500 + 10(t-1), y_cm/100 - 100 d) metres."""
    rows = []
    for t in range(1, duration + 1):
        for device in range(devices):
            rows.append(kt.Row(t, device, 100 * (500 + 10 * (t - 1)), y_cm - 10_000 * device))
    return rows


def write_trace(path: Path, width: int, length: int, duration: int, devices: int, y_cm: int) -> None:
    line = "%d,%d,%d,%d,0,hand,0,0,0,none,-1," % (devices, width, length, duration)
    meta = kt.TraceMeta(
        area_x=width, area_y=length, config_sha256=kt.config_sha256(line), devices=devices,
        duration=duration, generator="hand", generator_version="1", params="", seed="none")
    kt.write(path, meta, e1_rows(duration, devices, y_cm))


# name, factor, value, trace, area, radius, history, runs
POINTS = (
    ("s15-baseline", "baseline", "-", "e1-101", "5000x5000", 50, 101, BASELINE_RUNS),
    ("n-2", "n", "2", "n2", "5000x5000", 50, 101, SCALING_RUNS),
    ("n-4", "n", "4", "n4", "5000x5000", 50, 101, SCALING_RUNS),
    ("n-8", "n", "8", "n8", "5000x5000", 50, 101, SCALING_RUNS),
    ("r-10", "r", "10", "e1-101", "5000x5000", 10, 101, SCALING_RUNS),
    ("r-25", "r", "25", "e1-101", "5000x5000", 25, 101, SCALING_RUNS),
    ("r-100", "r", "100", "e1-101", "5000x5000", 100, 101, SCALING_RUNS),
    ("r-200", "r", "200", "e1-101", "5000x5000", 200, 101, SCALING_RUNS),
    ("T-202", "T", "202", "t202", "5000x5000", 50, 101, SCALING_RUNS),
    ("T-404", "T", "404", "t404", "5000x5000", 50, 101, SCALING_RUNS),
    ("area-2500", "area", "2500x2500", "a2500", "2500x2500", 50, 101, SCALING_RUNS),
    ("area-5000", "area", "5000x5000", "a5000", "5000x5000", 50, 101, SCALING_RUNS),
    ("area-10000", "area", "10000x10000", "a10000", "10000x10000", 50, 101, SCALING_RUNS),
)

# trace name -> (width, length, duration, devices, y_cm of the first device). The area series
# uses the E1 line at y_m = 1250 (not 2500) so that the disks are not clipped at the far edge
# when the area is 2500 x 2500; the marking work of the three area points is then the same.
TRACES = {
    "e1-101": (5000, 5000, 101, 1, 250_000),
    "a2500": (2500, 2500, 101, 1, 125_000),
    "a5000": (5000, 5000, 101, 1, 125_000),
    "a10000": (10000, 10000, 101, 1, 125_000),
    "n2": (5000, 5000, 101, 2, 250_000),
    "n4": (5000, 5000, 101, 4, 250_000),
    "n8": (5000, 5000, 101, 8, 250_000),
    "t202": (5000, 5000, 202, 1, 250_000),
    "t404": (5000, 5000, 404, 1, 250_000),
}


def run_timed(argv: list):
    """Runs [argv]; returns (exit, wall_s, peak_rss_kb, stderr) with the child's ru_maxrss (KiB)."""
    with tempfile.TemporaryFile() as out, tempfile.TemporaryFile() as err:
        start = time.monotonic()
        proc = subprocess.Popen(argv, stdout=out, stderr=err, cwd=str(hc.ROOT))
        _, status, usage = os.wait4(proc.pid, 0)
        wall = time.monotonic() - start
        proc.returncode = os.waitstatus_to_exitcode(status)
        err.seek(0)
        text = err.read().decode("utf-8", "replace").strip()
    return proc.returncode, round(wall, 3), int(usage.ru_maxrss), text


def commands(engine: str, rattle: str, trace: str, area: str, radius: int, history: int, out: str) -> list:
    common = ["--trace", trace, "--area", area, "--range", "disk", "--radius-m", str(radius),
              "--history", str(history), "--out", out]
    if engine == "kotlin":
        return [hc.java_bin(), "-cp", hc.kotlin_classpath(), hc.KOTLIN_MAIN] + common
    return [rattle] + common


def main(argv) -> int:
    parser = argparse.ArgumentParser(prog="s15_timing.py", description=__doc__.splitlines()[0])
    parser.add_argument("--out", default=str(HARNESS / "results" / "timing"))
    parser.add_argument("--rattle", default=str(HARNESS / "rattle-bin" / "kcorebin"))
    parser.add_argument("--max-wait", type=float, default=600.0,
                        help="seconds to wait for a 1-minute load average below 4 before a run")
    args = parser.parse_args(argv)

    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    traces_dir = out_dir / "traces"
    traces_dir.mkdir(parents=True, exist_ok=True)
    for name, (width, length, duration, devices, y_cm) in TRACES.items():
        write_trace(traces_dir / ("%s.kvt" % name), width, length, duration, devices, y_cm)

    # conditions
    cpu = ""
    for line in Path("/proc/cpuinfo").read_text().splitlines():
        if line.startswith("model name"):
            cpu = line.split(":", 1)[1].strip()
            break
    jvm = subprocess.run([hc.java_bin(), "-version"], capture_output=True, text=True).stderr.strip()
    flags = subprocess.run([hc.java_bin(), "-XX:+PrintFlagsFinal", "-version"],
                           capture_output=True, text=True)
    heap = [line.strip() for line in flags.stdout.splitlines()
            if "MaxHeapSize" in line or "InitialHeapSize" in line or "UseG1GC" in line]
    rattle_sha = hc.sha256_file(args.rattle)
    conditions = [
        "date_utc=%s" % time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "machine=%s" % platform.platform(),
        "cpu_model=%s" % cpu,
        "cpus=%d" % os.cpu_count(),
        "load_average_at_start=%s" % Path("/proc/loadavg").read_text().strip(),
        "load_limit=%s (a run starts only when the 1-minute load average is below it)" % LOAD_LIMIT,
        "jvm_version=%s" % " | ".join(jvm.splitlines()),
        "jvm_flags=none; java -cp <build/classes/kotlin/main>:<resources>:<kotlin-stdlib-2.1.20.jar> "
        "io.github.maxamiri.CoreKt (default ergonomics)",
        "jvm_flags_reported=%s" % " | ".join(heap),
        "rattle_binary=%s sha256=%s" % (args.rattle, rattle_sha),
        "python=%s" % sys.version.split()[0],
        "runs: baseline %d, scaling %d, one engine at a time" % (BASELINE_RUNS, SCALING_RUNS),
        "expected cost: marking about n*T*pi*r^2 cell tests; memory 4*W*L + 8*(T+1) bytes",
    ]
    (out_dir / "conditions.txt").write_text("\n".join(conditions) + "\n", encoding="utf-8")
    print("\n".join(conditions))

    rows = []
    for point, factor, value, trace_name, area, radius, history, runs in POINTS:
        width, length = (int(side) for side in area.split("x"))
        duration = TRACES[trace_name][2]
        devices = TRACES[trace_name][3]
        trace = str(traces_dir / ("%s.kvt" % trace_name))
        mark_ops = devices * duration * math.pi * radius * radius
        mem_model = 4 * width * length + 8 * (duration + 1)
        for engine in ("kotlin", "rattle"):
            for run in range(1, runs + 1):
                load, waited, exceeded = wait_for_load(args.max_wait)
                prefix = str(traces_dir / ("out-%s-%s-%d" % (point, engine, run)))
                argv_run = commands(engine, args.rattle, trace, area, radius, history, prefix)
                exit_code, wall, rss, stderr = run_timed(argv_run)
                rows.append({
                    "point": point, "factor": factor, "value": value, "engine": engine,
                    "run": run, "exit": exit_code, "wall_s": wall, "peak_rss_kb": rss,
                    "load1": load, "waited_s": waited, "load_exceeded": int(exceeded),
                    "trace": trace_name, "area": area, "radius_m": radius, "history": history,
                    "mark_ops": round(mark_ops), "mem_model": mem_model,
                })
                print("%-13s %-6s run %d  exit %d  wall %8.3f s  rss %9d KiB  load %.2f  waited %.0f s%s" % (
                    point, engine, run, exit_code, wall, rss, load, waited,
                    "  (LOAD EXCEEDED)" if exceeded else ""))
                if exit_code != 0:
                    print("    FAILED: %s" % stderr)

    columns = ["point", "factor", "value", "engine", "run", "exit", "wall_s", "peak_rss_kb",
               "load1", "waited_s", "load_exceeded", "trace", "area", "radius_m", "history",
               "mark_ops", "mem_model"]
    with open(out_dir / "raw.tsv", "w", encoding="utf-8", newline="") as handle:
        handle.write("\t".join(columns) + "\n")
        for row in rows:
            handle.write("\t".join(str(row[column]) for column in columns) + "\n")

    summary = ["point\tfactor\tvalue\tengine\tengine_runs\twall_median_s\twall_min_s\twall_max_s\t"
               "rss_median_kb\trss_min_kb\trss_max_kb\tmark_ops\tmem_model_bytes"]
    keys = []
    for row in rows:
        key = (row["point"], row["engine"])
        if key not in keys:
            keys.append(key)
    for point, engine in keys:
        subset = [row for row in rows if row["point"] == point and row["engine"] == engine]
        walls = [row["wall_s"] for row in subset]
        rss = [row["peak_rss_kb"] for row in subset]
        summary.append("%s\t%s\t%s\t%s\t%d\t%.3f\t%.3f\t%.3f\t%d\t%d\t%d\t%s\t%s" % (
            point, subset[0]["factor"], subset[0]["value"], engine, len(subset),
            statistics.median(walls), min(walls), max(walls),
            statistics.median(rss), min(rss), max(rss),
            subset[0]["mark_ops"], subset[0]["mem_model"]))
    (out_dir / "summary.tsv").write_text("\n".join(summary) + "\n", encoding="utf-8")
    print("\n".join(summary))
    print("s15_timing: %d runs, raw.tsv and summary.tsv in %s" % (len(rows), out_dir))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
