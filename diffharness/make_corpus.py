#!/usr/bin/env python3
"""Builds the agreement corpus of the differential harness (spec conformance.md §4).

Classes built here (the manifest `corpus.json` is written next to this file):

    A   the six Kotlin generators × two configurations × seeds {42, 1001, 1002} (36 cases)
        plus a small variant (N = 1, T = 1, area 200×200) per generator and seed (18)     54
    A′  IKTM: the 10-trace fixture pool, N ∈ {1, 5}, seeds {42, 1001, 1002} (6) and three
        cases on the 20 000-trace pool, which is not in the repository (declared, optional) 9
    A″  converted sources: BonnMotion fixture, the ONE fixture, the `.one` fixture, the
        BonnMotion interpolation fixture, a GeoLife-like CSV and the Koverage log of TC-36  6
    B   hand-made edge traces                                                              25
    C   settings sweep on one trace (history, radius, an area mismatch)                    15
    D   maximum sizes (generated on demand with --with-d, not committed)                    4
    E   malformed files, one per parser error code and the named extras                     18
    F   `kvtrace 2` and the reach model                                                     7
    R   uniform random integers of the harness (`random.Random(seed)`)                     50

The golden examples of `conformance.md` §2 (trace, three settings) are built into
`diffharness/golden/` and are cases of class G in the manifest (3 cases).

Use
    python3 diffharness/make_corpus.py                build every committed class into diffharness/
    python3 diffharness/make_corpus.py --with-d       also build class D (about 28 MB of traces)
    python3 diffharness/make_corpus.py --check        rebuild into a temp dir, compare every
                                                      trace sha256 with the manifest (no writes)

The corpus is synthetic: no recorded vehicle data is read, no real or confidential data is
used. The only inputs copied in are the repository's own synthetic fixtures
(`kotlin/src/test/resources/converters/`, `kotlin/src/test/resources/formats/`).
"""

from __future__ import annotations

import argparse
import json
import random
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

HARNESS = Path(__file__).resolve().parent
ROOT = HARNESS.parent
sys.path.insert(0, str(HARNESS))
sys.path.insert(0, str(ROOT / "tools"))

import harness_common as hc  # noqa: E402
import kvtrace_io as kt  # noqa: E402
import kvconvert as kc  # noqa: E402

MODELS = (
    ("rwp", "RandomWaypoint"),
    ("rd", "RandomDirection"),
    ("ent", "Enterprise"),
    ("gm", "GaussMarkov"),
    ("bs", "Boundless"),
    ("sr", "SmoothRandom"),
)
SEEDS = (42, 1001, 1002)

# The default reference line of each generator (the reference configuration of its chapter;
# conformance.md §7).
REFERENCE = {
    "rwp": "5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,",
    "rd": "5,5000,5000,600,50,RandomDirection,5,15,0,42,-1,",
    "ent": "5,5000,5000,600,50,Enterprise,5,15,0,42,-1,",
    "gm": "5,5000,5000,600,50,GaussMarkov,5,15,0,42,-1,,alpha=0.75;meanSpeed=10;velocityStdDev=2",
    "bs": "5,5000,5000,600,50,Boundless,5,15,0,42,-1,,maxAccel=1.5;maxTurn=1.5707963267948966",
    "sr": ("5,5000,5000,600,50,SmoothRandom,5,15,0,42,-1,,prefSpeeds=5:0.25|10:0.25|15:0.25"
           ";maxAccel=1;minAccel=-1;speedChangeRate=0.016666666666666666"
           ";directionChangeRate=0.016666666666666666;curveTimeMin=2;curveTimeMax=10"),
}
# The second configuration per generator. It is a configuration of this corpus, chosen to differ from the reference line in N, area, duration,
# speed range and wait time and to stay inside every parameter constraint of the chapters.
ALTERNATE = {
    "rwp": "3,2000,1000,120,25,RandomWaypoint,2,8,3,42,-1,",
    "rd": "3,2000,1000,120,25,RandomDirection,2,8,0,42,-1,",
    "ent": "3,2000,1000,120,25,Enterprise,2,8,0,42,-1,",
    "gm": "3,2000,1000,120,25,GaussMarkov,2,8,0,42,-1,,alpha=0.5;meanSpeed=5;velocityStdDev=1",
    "bs": "3,2000,1000,120,25,Boundless,2,8,0,42,-1,,maxAccel=0.5;maxTurn=0.7853981633974483",
    "sr": "3,2000,1000,120,25,SmoothRandom,2,8,0,42,-1,,prefSpeeds=2:0.5|8:0.5;maxAccel=0.5"
          ";minAccel=-0.5;curveTimeMin=1;curveTimeMax=5",
}
SMALL_PARAMS = {
    "gm": "alpha=0.75;meanSpeed=10;velocityStdDev=2",
    "bs": "maxAccel=1.5;maxTurn=1.5707963267948966",
    "sr": "prefSpeeds=5:0.25|10:0.25|15:0.25",
}

FIXTURES = "src/test/resources/converters"  # relative to kotlin/, where the tools run
FORMATS = "kotlin/src/test/resources/formats"
IKTM_POOL = "src/test/resources/iktm/iktm_fixture_10.csv"  # relative to kotlin/, as the traces record it

# Class E: 18 files of the parser error corpus of `kotlin/src/test/resources/formats/errors/`
# (`errors.tsv`): one per code E01–E12 plus a CR line, a leading zero, a non-digit, a duplicate
# row, a time past the duration, a missing id, a skipped id, an id equal to N, an id of 21
# digits, two coordinates out of range and an extra row.
CLASS_E_FILES = (
    "e01-crlf-line4.kvt",
    "e02-kvtrace-3.kvt",
    "e03-unknown-key.kvt",
    "e03-out-of-order.kvt",
    "e04-missing-seed.kvt",
    "e05-dt-2.kvt",
    "e06-header-names.kvt",
    "e07-leading-zero.kvt",
    "e07-non-digit.kvt",
    "e08-duplicate-row.kvt",
    "e08-t-too-big.kvt",
    "e09-missing-id-at-time-change.kvt",
    "e09-skip-id.kvt",
    "e10-id-eq-devices.kvt",
    "e10-id-huge.kvt",
    "e11-x-too-big.kvt",
    "e11-y-too-big.kvt",
    "e12-extra-row.kvt",
)

# The expected case counts of the class table (conformance.md §4).
CLASS_COUNTS = {"A": 54, "A2": 9, "A3": 6, "B": 25, "C": 15, "D": 4, "E": 18, "F": 7, "G": 3, "R": 50}
CLASS_NAMES = {
    "A": "A. generators x parameters x seeds",
    "A2": "A'. IKTM",
    "A3": "A''. converted sources",
    "B": "B. adversarial/edge traces (hand-made)",
    "C": "C. settings sweep on one trace",
    "D": "D. maximum sizes",
    "E": "E. malformed files (negative corpus)",
    "F": "F. kvtrace 2 and reach settings",
    "G": "G. golden examples (conformance.md §2)",
    "R": "R. uniform random integers, harness generator",
}

# Class R: 50 traces whose rows are uniform random integers drawn by Python's
# `random.Random(seed)` in this harness (no mobility model). The seeds are recorded here, in
# `corpus.json` (`seed` of every class R case) and in the trace metadata `seed=`. The draw of one
# case is `random_case(seed)`: the areas and counts come first (with the edge value 1 available
# for W, L, n, T and 0 for r, K), then `T * n` positions `rng.randint(0, 100*W)` /
# `rng.randint(0, 100*L)`. Every case stays inside the oracle's limits (W·L <= 800, T <= 40,
# limits), so `brute.py` gives the expected files.
R_SEEDS = tuple(20260101 + i for i in range(50))


# --------------------------------------------------------------------------------------------
# helpers


class Builder:
    """Writes traces into [harness_dir]/corpus/... and collects the case records."""

    def __init__(self, harness_dir: Path, classpath: str):
        self.harness = harness_dir
        self.classpath = classpath
        self.cases = []
        self.lines = {}          # case name -> generator line or conversion command

    def out(self, rel: str) -> Path:
        path = self.harness / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        return path

    def add(self, name: str, cls: str, rel: str, settings: dict, expect="ok", optional=False,
            note=None, line=None, seed=None):
        if any(case["name"] == name for case in self.cases):
            raise SystemExit("make_corpus: duplicate case name %s" % name)
        record = {
            "name": name,
            "class": cls,
            "trace": rel,
            "settings": settings,
            "expect": expect,
        }
        if optional:
            record["optional"] = True
        if note:
            record["note"] = note
        if line is not None:
            record["line"] = line
        if seed is not None:
            record["seed"] = seed
        self.cases.append(record)

    # generated traces ------------------------------------------------------------------

    def trace_gen(self, line: str, rel: str):
        out = self.out(rel)
        argv = [hc.java_bin(), "-cp", self.classpath, "io.github.maxamiri.TraceGenKt",
                "--line", line, "--out", str(out)]
        proc = subprocess.run(argv, capture_output=True, text=True, cwd=str(ROOT))
        if proc.returncode != 0:
            raise SystemExit("make_corpus: traceGen failed for %r: %s" % (line, proc.stderr.strip()))
        return out

    def tool(self, script: str, *args):
        argv = [sys.executable, str(ROOT / "tools" / script)] + [str(arg) for arg in args]
        proc = subprocess.run(argv, capture_output=True, text=True, cwd=str(ROOT / "kotlin"))
        if proc.returncode != 0:
            raise SystemExit("make_corpus: %s failed: %s" % (script, proc.stderr.strip()))

    # hand-made traces ------------------------------------------------------------------

    def hand(self, rel: str, width: int, length: int, per_time, version: int = 1,
             reach_model: str = None, reach=None, devices: int = None, seed=None):
        """Writes a hand-made trace: per_time[t-1] is the list of (x_cm, y_cm) per device.

        [seed] (a decimal integer, default None = the `none` of a hand trace) is written to the
        trace metadata `seed=` and to the pseudo-line's seed field, so the `config_sha256` of a
        seeded trace is the hash of `<N>,<W>,<L>,<T>,0,hand,0,0,0,<seed>,-1,` (the convention of
        `conformance.md` §2 with the seed field; class R).
        """
        if devices is None:
            devices = len(per_time[0]) if per_time else 0
        duration = len(per_time)
        seed_text = "none" if seed is None else str(seed)
        line = "%d,%d,%d,%d,0,hand,0,0,0,%s,-1," % (devices, width, length, duration, seed_text)
        meta = kt.TraceMeta(
            area_x=width, area_y=length, config_sha256=kt.config_sha256(line), devices=devices,
            duration=duration, generator="hand", generator_version="1", params="", seed=seed_text,
            version=version, reach_model=reach_model)
        rows = []
        for t, positions in enumerate(per_time, 1):
            if len(positions) != devices:
                raise SystemExit("make_corpus: %s: time %d has %d rows, expected %d"
                                 % (rel, t, len(positions), devices))
            for device, (x_cm, y_cm) in enumerate(positions):
                reach_cm = None if reach is None else reach[t - 1][device]
                rows.append(kt.Row(t, device, x_cm, y_cm, reach_cm))
        kt.write(self.out(rel), meta, rows)
        return meta


def with_seed(line: str, seed: int) -> str:
    """The generator line with column 10 (seed) replaced."""
    fields = line.split(",")
    if len(fields) not in (12, 13):
        raise SystemExit("not a generator line: %r" % line)
    fields[9] = str(seed)
    return ",".join(fields)


def line_settings(line: str) -> dict:
    """The core settings of a generator line: the area, the radius and the history on it."""
    fields = line.split(",")
    return {
        "area": "%sx%s" % (fields[1], fields[2]),
        "range": "disk",
        "radius_m": int(fields[4]),
        "history": int(fields[10]),
    }


def disk(radius: int, history=-1, area=None) -> dict:
    settings = {"area": area, "range": "disk", "radius_m": radius, "history": history}
    return settings


def reach(history: int, area: str = "10x10") -> dict:
    return {"area": area, "range": "reach", "history": history}


# --------------------------------------------------------------------------------------------
# class A — Kotlin generators


def class_a(b: Builder):
    for key, model in MODELS:
        for kind, lines in (("ref", REFERENCE), ("alt", ALTERNATE)):
            for seed in SEEDS:
                line = with_seed(lines[key], seed)
                name = "A-%s-%s-s%d" % (key, kind, seed)
                rel = "corpus/A/%s.kvt" % name
                b.trace_gen(line, rel)
                b.add(name, "A", rel, line_settings(line), line=line)
        for seed in SEEDS:
            params = SMALL_PARAMS.get(key)
            line = "1,200,200,1,50,%s,5,15,0,%d,-1," % (model, seed)
            if params:
                line += params
            name = "A-%s-small-s%d" % (key, seed)
            rel = "corpus/A/%s.kvt" % name
            b.trace_gen(line, rel)
            b.add(name, "A", rel, line_settings(line), line=line)


# --------------------------------------------------------------------------------------------
# class A' — IKTM (the 10-trace fixture; the 20 000-trace pool is not in the repository)


def class_a2(b: Builder):
    pool_sha = hc.sha256_file(ROOT / "kotlin" / IKTM_POOL)
    for devices in (1, 5):
        for seed in SEEDS:
            name = "A2-iktm-n%d-s%d" % (devices, seed)
            line = ("%d,5000,5000,600,50,IKTM,0,15,0,%d,-1,,poolFile=%s;poolSha256=%s"
                    % (devices, seed, IKTM_POOL, pool_sha))
            rel = "corpus/A2/%s.kvt" % name
            b.tool("iktm_trace.py", "--line", line, "--out", b.out(rel))
            b.add(name, "A2", rel, line_settings(line), line=line)
    for seed in SEEDS:
        name = "A2-iktm-pool20k-n5-s%d" % seed
        line = ("5,5000,5000,600,50,IKTM,0,15,0,%d,-1,,poolFile=pool20000.csv;poolSha256=%s"
                % (seed, "0" * 64))
        b.add(name, "A2", "corpus/A2/%s.kvt" % name, line_settings(line), optional=True,
              note="needs the 20 000-trace pool, which is not in the repository",
              line=line)


# --------------------------------------------------------------------------------------------
# class A'' — converted sources


def class_a3(b: Builder):
    inputs = b.harness / "corpus" / "A3" / "inputs"
    inputs.mkdir(parents=True, exist_ok=True)

    rel = "corpus/A3/A3-bm.kvt"
    b.tool("bonnmotion2trace.py", "--movements", FIXTURES + "/bm_rwp5_60.movements.gz",
           "--params", FIXTURES + "/bm_rwp5_60.params", "--duration", "60", "--area", "500x500",
           "--out", b.out(rel))
    b.add("A3-bm", "A3", rel, disk(50, -1, "500x500"),
          line="bonnmotion2trace bm_rwp5_60.movements.gz --params bm_rwp5_60.params --duration 60 --area 500x500")

    rel = "corpus/A3/A3-one.kvt"
    b.tool("one2trace.py", "--file", FIXTURES + "/one_5nodes_60s.txt", "--out", b.out(rel))
    b.add("A3-one", "A3", rel, disk(50, -1, "500x500"),
          line="one2trace one_5nodes_60s.txt")

    rel = "corpus/A3/A3-bm-one.kvt"
    b.tool("one2trace.py", "--file", FIXTURES + "/bm_rwp5_60.one", "--out", b.out(rel))
    b.add("A3-bm-one", "A3", rel, disk(50, -1, "500x500"),
          line="one2trace bm_rwp5_60.one")

    rel = "corpus/A3/A3-bm-interp.kvt"
    b.tool("bonnmotion2trace.py", "--movements", FIXTURES + "/bm_interp_1node.movements",
           "--duration", "20", "--area", "100x100", "--out", b.out(rel))
    b.add("A3-bm-interp", "A3", rel, disk(10, -1, "100x100"),
          line="bonnmotion2trace bm_interp_1node.movements --duration 20 --area 100x100")

    # a GeoLife-like CSV: three synthetic devices, 20 steps, a seeded walk in metres
    csv_path = inputs / "geolife_like.csv"
    lines = ["id,t,x_m,y_m"]
    state = [10.0, 50.0, 80.0, 20.0, 30.0, 90.0]
    for t in range(1, 21):
        for device in range(3):
            x = state[2 * device] + 1.5 * device + 0.25 * t
            y = state[2 * device + 1] + 0.5 * t
            x = min(x, 499.0)
            y = min(y, 499.0)
            lines.append("%d,%d,%.3f,%.3f" % (device, t, x, y))
    csv_path.write_text("\n".join(lines) + "\n", encoding="ascii")
    rel = "corpus/A3/A3-geolife-csv.kvt"
    b.tool("real2trace.py", "--format", "csv", "--file", csv_path, "--area", "500x500",
           "--out", b.out(rel), "--tag", "geolife-like")
    b.add("A3-geolife-csv", "A3", rel, disk(25, -1, "500x500"),
          line="real2trace --format csv geolife_like.csv --area 500x500 --tag geolife-like")

    # a recorded Koverage position log (id,t,x,y, metres): a fixed input, not generated here
    log_path = inputs / "koverage_log.csv"
    recorded = HARNESS / "corpus" / "A3" / "inputs" / log_path.name
    if log_path != recorded:
        shutil.copyfile(recorded, log_path)
    rel = "corpus/A3/A3-koverage-log.kvt"
    b.tool("real2trace.py", "--format", "koverage-log", "--file", log_path, "--area", "5000x5000",
           "--out", b.out(rel), "--tag", "tc36-koverage-log")
    b.add("A3-koverage-log", "A3", rel, disk(50, -1, "5000x5000"),
          line="real2trace --format koverage-log koverage_log.csv --area 5000x5000")


# --------------------------------------------------------------------------------------------
# class B — adversarial / edge traces (hand-made)


def class_b(b: Builder):
    def add(name: str, rel: str, area: str, radius: int, history: int = -1):
        b.add(name, "B", rel, disk(radius, history, area))

    # 1–4: empty inputs (T13, C6)
    b.hand("corpus/B/b-empty.kvt", 10, 10, [])
    add("B-empty-n0-t0", "corpus/B/b-empty.kvt", "10x10", 1)
    b.hand("corpus/B/b-n0-t3.kvt", 10, 10, [[], [], []])
    add("B-n0-t3", "corpus/B/b-n0-t3.kvt", "10x10", 1)
    b.hand("corpus/B/b-n1-t0.kvt", 10, 10, [], devices=1)
    add("B-n1-t0", "corpus/B/b-n1-t0.kvt", "10x10", 1)
    b.hand("corpus/B/b-n1-t1.kvt", 10, 10, [[(250, 550)]])
    add("B-n1-t1", "corpus/B/b-n1-t1.kvt", "10x10", 1)

    # 5–7: one device, a straight line across a 100 x 100 area at 1 m/s, r = 0, 1, 50
    line_trace = [[(100 * t, 5000)] for t in range(1, 61)]
    b.hand("corpus/B/b-line.kvt", 100, 100, line_trace)
    for radius in (0, 1, 50):
        add("B-line-r%d" % radius, "corpus/B/b-line.kvt", "100x100", radius)

    # 8: boundary positions, 49 devices, T = 1 (x and y in {0, 1, 99, 100, 101, 999, 1000})
    edges = (0, 1, 99, 100, 101, 999, 1000)
    grid = [(x, y) for x in edges for y in edges]
    b.hand("corpus/B/b-boundary-49.kvt", 10, 10, [grid])
    add("B-boundary-49", "corpus/B/b-boundary-49.kvt", "10x10", 1)

    # 9: coincident devices (T7)
    b.hand("corpus/B/b-coincident-3.kvt", 10, 10, [[(250, 550)] * 3, [(250, 550)] * 3])
    add("B-coincident-3", "corpus/B/b-coincident-3.kvt", "10x10", 1)

    # 10: devices swapped in id order
    b.hand("corpus/B/b-swapped-ids.kvt", 10, 10,
           [[(250, 550), (750, 250)], [(750, 250), (250, 550)], [(250, 550), (750, 250)]])
    add("B-swapped-ids", "corpus/B/b-swapped-ids.kvt", "10x10", 1)

    # 11: T = 2, K = 2 (the golden rows)
    b.hand("corpus/B/b-t2-k2.kvt", 10, 10, [[(250, 550)], [(300, 600)]])
    add("B-t2-k2", "corpus/B/b-t2-k2.kvt", "10x10", 1, history=2)

    # 12: the 5 x 1 strip with the window of M4 (r = 0, one cell per step)
    b.hand("corpus/B/b-strip-5x1.kvt", 5, 1, [[(0, 50)], [(100, 50)], [(200, 50)]])
    add("B-strip-5x1", "corpus/B/b-strip-5x1.kvt", "5x1", 0, history=2)

    # 13: the 1 x 5000 strip
    b.hand("corpus/B/b-strip-1x5000.kvt", 1, 5000, [[(50, 0)], [(50, 100000)], [(50, 200000)]])
    add("B-strip-1x5000", "corpus/B/b-strip-1x5000.kvt", "1x5000", 1)

    # 14–16: radius 0, radius 1, radius = W = L on the anchor pair (250,550), (300,600)
    b.hand("corpus/B/b-anchor-pair.kvt", 10, 10, [[(250, 550)], [(300, 600)]])
    add("B-radius-0", "corpus/B/b-anchor-pair.kvt", "10x10", 0)
    add("B-radius-1", "corpus/B/b-anchor-pair.kvt", "10x10", 1)
    add("B-radius-w-eq-l", "corpus/B/b-anchor-pair.kvt", "10x10", 10)

    # 17: anchor on the far edge (T5): (1000, 550) on 10 x 10, r = 1 -> 1 cell
    b.hand("corpus/B/b-far-edge.kvt", 10, 10, [[(1000, 550)]])
    add("B-far-edge", "corpus/B/b-far-edge.kvt", "10x10", 1)

    # 18: anchor on the far corner (T14): (1000, 1000), r = 1 -> 0 cells
    b.hand("corpus/B/b-corner.kvt", 10, 10, [[(1000, 1000)]])
    add("B-corner", "corpus/B/b-corner.kvt", "10x10", 1)

    # 19–20: S_t gains one cell per step, 20 steps, K = 2 and K = 5
    b.hand("corpus/B/b-one-cell-per-step.kvt", 20, 1, [[(100 * t, 50)] for t in range(1, 21)])
    add("B-window-k2", "corpus/B/b-one-cell-per-step.kvt", "20x1", 0, history=2)
    add("B-window-k5", "corpus/B/b-one-cell-per-step.kvt", "20x1", 0, history=5)

    # 21–24: four further edge traces (these bring class B to
    # its stated count of 24, see the report)
    b.hand("corpus/B/b-diagonal.kvt", 10, 10, [[(100 * t, 100 * t)] for t in range(1, 11)])
    add("B-diagonal", "corpus/B/b-diagonal.kvt", "10x10", 1)

    b.hand("corpus/B/b-coincident-split.kvt", 10, 10,
           [[(250, 550), (250, 550)], [(250, 550), (300, 600)]])
    add("B-coincident-split", "corpus/B/b-coincident-split.kvt", "10x10", 1)

    b.hand("corpus/B/b-t3-k3.kvt", 10, 10, [[(250, 550)], [(300, 600)], [(350, 650)]])
    add("B-t3-k3", "corpus/B/b-t3-k3.kvt", "10x10", 1, history=3)

    b.hand("corpus/B/b-far-y.kvt", 10, 10, [[(555, 1000)]])
    add("B-anchor-far-y", "corpus/B/b-far-y.kvt", "10x10", 2)

    # 25: r > min(W, L) — r = 20 on the 10 x 10 anchor pair covers every cell
    # (the farthest cell from either anchor is < sqrt(8^2 + 8^2) = 11.32 < 20 away)
    add("B-radius-gt-min-wl", "corpus/B/b-anchor-pair.kvt", "10x10", 20)


# --------------------------------------------------------------------------------------------
# class C — settings sweep on one trace


def class_c(b: Builder):
    trace = "corpus/A/A-rwp-ref-s42.kvt"
    area = "5000x5000"
    for history in (-1000, -1, 0, 1, 2, 3, 599, 600):
        b.add("C-k-%d" % history, "C", trace, disk(50, history=history, area=area))
    b.add("C-k-601", "C", trace, disk(50, history=601, area=area),
          expect={"exit": 2, "code": "E22"})
    for radius in (0, 1, 5, 50, 200):
        b.add("C-r-%d" % radius, "C", trace, disk(radius, -1, area))
    b.add("C-area-mismatch", "C", trace, disk(50, -1, "10x11"),
          expect={"exit": 2, "code": "E20"})


# --------------------------------------------------------------------------------------------
# class D — maximum sizes (generated, not committed)


def class_d(b: Builder, build: bool):
    cases = (
        ("D-rwp-4000x300", "4000,5000,5000,300,50,RandomWaypoint,5,15,0,42,-1,", 50, -1),
        ("D-grid10000", "1,10000,10000,3,50,RandomWaypoint,5,15,0,42,-1,", 2000, -1),
        ("D-n2000-t1", "2000,5000,5000,1,50,RandomWaypoint,5,15,0,42,-1,", 50, -1),
        ("D-t5000-k100", "1,5000,5000,5000,50,RandomWaypoint,5,15,0,42,-1,", 50, 100),
    )
    for name, line, radius, history in cases:
        rel = "corpus/D/%s.kvt" % name
        if build:
            b.trace_gen(line, rel)
        settings = line_settings(line)
        settings["radius_m"] = radius
        settings["history"] = history
        case = b.add(name, "D", rel, settings, line=line,
                     note="generated on demand: python3 diffharness/make_corpus.py --with-d")
        for record in b.cases:
            if record["name"] == name:
                record["generated"] = True


# --------------------------------------------------------------------------------------------
# class E — malformed files


def _header_area(path: Path) -> str:
    """The `area=` value of a malformed trace's metadata block (fallback 10x10)."""
    data = path.read_bytes()
    for line in data.split(b"\n"):
        if line.startswith(b"area="):
            value = line[5:].decode("ascii", "replace").strip()
            if re.fullmatch(r"[1-9][0-9]{0,7}x[1-9][0-9]{0,7}", value):
                return value
    return "10x10"


def class_e(b: Builder):
    codes = {}
    for line in (ROOT / FORMATS / "errors.tsv").read_text(encoding="ascii").splitlines():
        if not line or line.startswith("#"):
            continue
        name, code, lineno = line.split("\t")
        codes[name] = (code, int(lineno))
    for filename in CLASS_E_FILES:
        source = ROOT / FORMATS / "errors" / filename
        code, lineno = codes[filename]
        rel = "corpus/E/%s" % filename
        target = b.out(rel)
        shutil.copyfile(source, target)
        area = _header_area(source)
        b.add("E-%s" % filename[:-4], "E", rel, disk(1, -1, area),
              expect={"exit": 2, "code": code},
              note="kotlin/src/test/resources/formats/errors/%s, expected %s line %d" % (filename, code, lineno))


# --------------------------------------------------------------------------------------------
# class F — kvtrace 2 and reach settings


def class_f(b: Builder):
    golden = (ROOT / FORMATS / "golden.kvt").read_text(encoding="ascii")
    example = (ROOT / FORMATS / "golden-reach.kvt").read_text(encoding="ascii")

    # 1: the kvtrace 2 example of conformance.md §2.1
    b.out("corpus/F/F-example.kvt").write_text(example, encoding="ascii")
    b.add("F-example", "F", "corpus/F/F-example.kvt", reach(-1))

    # 2: the golden trace as kvtrace 2 with reach_cm = 100 in both rows (the golden disk result)
    lines = golden.splitlines()
    if lines[9] != "seed=none" or lines[10] != "t,id,x_cm,y_cm":
        raise SystemExit("make_corpus: unexpected golden trace layout")
    lines[0] = "kvtrace 2"
    lines.insert(9, "reach_model=LogDistance")
    lines[11] = "t,id,x_cm,y_cm,reach_cm"
    lines[12] = lines[12] + ",100"
    lines[13] = lines[13] + ",100"
    b.out("corpus/F/F-golden-reach100.kvt").write_text("\n".join(lines) + "\n", encoding="ascii")
    b.add("F-golden-reach100", "F", "corpus/F/F-golden-reach100.kvt", reach(-1))

    def variant(name, reach_values):
        text_lines = example.splitlines()
        if text_lines[11] != "t,id,x_cm,y_cm,reach_cm":
            raise SystemExit("make_corpus: unexpected kvtrace 2 example layout")
        for index, value in zip((12, 13), reach_values):
            fields = text_lines[index].split(",")
            text_lines[index] = ",".join(fields[:4] + [str(value)])
        b.out("corpus/F/%s.kvt" % name).write_text("\n".join(text_lines) + "\n", encoding="ascii")
        return "corpus/F/%s.kvt" % name

    # 3: a reach that is not a multiple of 100, in both rows
    rel = variant("F-reach-150", (150, 150))
    b.add("F-reach-150", "F", rel, reach(-1))
    # 4: reach_cm = 0 in both rows
    rel = variant("F-reach-0", (0, 0))
    b.add("F-reach-0", "F", rel, reach(-1))
    # 5–6: a K sweep on a kvtrace 2 trace
    b.add("F-example-k1", "F", "corpus/F/F-example.kvt", reach(1))
    b.add("F-example-k2", "F", "corpus/F/F-example.kvt", reach(2))
    # 7: the malformed reach column (E13)
    rel = variant("F-reach-e13", (100000001, 0))
    b.add("F-reach-e13", "F", rel, reach(-1), expect={"exit": 2, "code": "E13"})


# --------------------------------------------------------------------------------------------
# class R — uniform random integers


def random_case(seed: int):
    """One class R case: (W, L, n, T, r, K, per_time) drawn by `random.Random(seed)`.

    The draw is exactly: the area sides, then `n`, `T`, `r` and `K` from the small lists below
    (the edge values: 1 for W, L, n, T; 0 and `> min(W, L)` for r; `K <= 0`, `K = 1` and
    `K = T`), then the `T * n` positions `rng.randint(0, 100*W)`, `rng.randint(0, 100*L)`.
    `K <= T` always holds: K is drawn from {-1, 0} and the values of {1, 2, 3, T} that fit.
    `W * L <= 800` and `T <= 40` always hold (the oracle's limits), so `brute.py` is the
    expected output of every case. Nothing here reads a mobility model.
    """
    rng = random.Random(seed)
    width = rng.choice((1, 2, 3, 5, 8, 10, 12))
    length = rng.choice((1, 2, 3, 5, 8, 10, 12))
    while width * length > 800:
        length = max(1, length // 2)
    devices = rng.choice((1, 2, 3, 4))
    duration = rng.choice((1, 2, 3, 4, 5, 6, 8, 10))
    radius = rng.choice((0, 1, 2, 3, 5, min(width, length), min(width, length) + 1,
                         max(width, length) + 2))
    history = rng.choice(sorted({-1, 0} | {k for k in (1, 2, 3, duration) if k <= duration}))
    per_time = []
    for _ in range(duration):
        per_time.append([(rng.randint(0, 100 * width), rng.randint(0, 100 * length))
                         for _ in range(devices)])
    return width, length, devices, duration, radius, history, per_time


def class_r(b: Builder):
    for seed in R_SEEDS:
        width, length, devices, duration, radius, history, per_time = random_case(seed)
        name = "R-uniform-s%d" % seed
        rel = "corpus/R/%s.kvt" % name
        b.hand(rel, width, length, per_time, seed=seed)
        b.add(name, "R", rel, disk(radius, history, "%dx%d" % (width, length)), seed=seed)


# --------------------------------------------------------------------------------------------
# class G — the golden examples of conformance.md §2


def class_g(b: Builder):
    golden_dir = b.harness / "golden"
    golden_dir.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / FORMATS / "golden.kvt", golden_dir / "trace.kvt")
    for name, history in (("G-golden-k-1", -1), ("G-golden-k1", 1), ("G-golden-k2", 2)):
        b.add(name, "G", "golden/trace.kvt", disk(1, history, "10x10"))


# --------------------------------------------------------------------------------------------


def build(harness_dir: Path, with_d: bool, classpath: str) -> dict:
    b = Builder(harness_dir, classpath)
    class_a(b)
    class_a2(b)
    class_a3(b)
    class_b(b)
    class_c(b)
    class_d(b, with_d)
    class_e(b)
    class_f(b)
    class_g(b)
    class_r(b)

    counts = {}
    for case in b.cases:
        counts[case["class"]] = counts.get(case["class"], 0) + 1
    expected = dict(CLASS_COUNTS)
    if not with_d:
        expected.pop("D")
        counts.pop("D", None)
    if counts != expected:
        raise SystemExit("make_corpus: class counts %r, expected %r" % (counts, expected))

    for case in b.cases:
        path = harness_dir / case["trace"]
        if path.is_file():
            case["trace_sha256"] = hc.sha256_file(path)
        elif not case.get("optional") and not case.get("generated"):
            raise SystemExit("make_corpus: missing trace %s for %s" % (path, case["name"]))
        case["trace_bytes"] = path.stat().st_size if path.is_file() else None

    manifest = {
        "spec": "1.0.0",
        "harness": "diffharness/make_corpus.py",
        "classes": [
            {"id": cls, "name": CLASS_NAMES[cls], "count": CLASS_COUNTS[cls]}
            for cls in ("A", "A2", "A3", "B", "C", "D", "E", "F", "G", "R")
        ],
        "cases": b.cases,
    }
    return manifest


def main(argv) -> int:
    parser = argparse.ArgumentParser(prog="make_corpus.py", description=__doc__.splitlines()[0])
    parser.add_argument("--with-d", action="store_true", help="also build class D (large)")
    parser.add_argument("--check", action="store_true",
                        help="rebuild into a temp dir and compare the trace sha256 with corpus.json")
    args = parser.parse_args(argv)
    classpath = hc.kotlin_classpath()

    if args.check:
        recorded = json.loads(hc.CORPUS_JSON.read_text(encoding="utf-8"))
        with tempfile.TemporaryDirectory(prefix="koverage-corpus-check-") as tmp:
            built_d = any(c["class"] == "D" and c.get("trace_sha256") for c in recorded["cases"])
            manifest = build(Path(tmp), with_d=built_d, classpath=classpath)
        old = {case["name"]: case for case in recorded["cases"]}
        new = {case["name"]: case for case in manifest["cases"]}
        problems = []
        for name in sorted(set(old) | set(new)):
            if name not in old or name not in new:
                problems.append("%s: only in %s" % (name, "rebuilt" if name in new else "manifest"))
            elif old[name].get("trace_sha256") is None:
                continue              # optional case (no trace in the repository) or class D
            elif old[name].get("trace_sha256") != new[name].get("trace_sha256"):
                problems.append("%s: sha256 %s -> %s" % (name, old[name].get("trace_sha256"),
                                                         new[name].get("trace_sha256")))
        if problems:
            print("corpus check: %d difference(s)" % len(problems))
            for problem in problems:
                print("  " + problem)
            return 1
        compared = sum(1 for case in new.values() if case.get("trace_sha256"))
        print("corpus check: %d cases, %d trace sha256 equal to the manifest" % (len(new), compared))
        return 0

    manifest = build(HARNESS, args.with_d, classpath)
    hc.CORPUS_JSON.write_text(json.dumps(manifest, indent=1, sort_keys=False) + "\n", encoding="utf-8")
    # A flat manifest for the Kotlin JUnit twin (`DifferentialCorpusTest`), one line per case:
    # name, class, trace, area, range, radius_m, history, expect (ok | error:<exit>:<code>)
    rows = ["# name\tclass\ttrace\tarea\trange\tradius_m\thistory\texpect"]
    for case in manifest["cases"]:
        settings = case["settings"]
        expect = "ok" if case["expect"] == "ok" else \
            "error:%d:%s" % (case["expect"]["exit"], case["expect"]["code"])
        rows.append("\t".join([
            case["name"], case["class"], case["trace"], settings["area"],
            settings.get("range", "disk"),
            "" if settings.get("radius_m") is None else str(settings["radius_m"]),
            str(settings["history"]), expect,
        ]))
    (HARNESS / "corpus.tsv").write_text("\n".join(rows) + "\n", encoding="ascii")
    counts = {}
    for case in manifest["cases"]:
        counts[case["class"]] = counts.get(case["class"], 0) + 1
    total_bytes = sum(case["trace_bytes"] or 0 for case in manifest["cases"])
    print("make_corpus: %d cases, %d trace bytes" % (len(manifest["cases"]), total_bytes))
    print("make_corpus: " + ", ".join("%s=%d" % (key, counts[key]) for key in sorted(counts)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
