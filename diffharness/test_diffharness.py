#!/usr/bin/env python3
"""Tests of the differential harness itself (conformance.md §3.3, §4).

    python3 -m unittest discover -s diffharness -p 'test_*.py'

H4  corpus completeness: `corpus.json` and `corpus.tsv` against the class table,
    every trace present with its recorded sha256, every expected file present.
H5  oracle agreement: 300 random small cases (W, H <= 12, r <= 4, T <= 6, N <= 3,
    K in {-1, 0, 1, 2, T}, seed 2026): `brute.py` against the Kotlin core.
H2  harness determinism: two runs of the same command give identical `report.json` bytes.
H3  the `--rattle` path and the detection of a difference (the `--stub-flip` stub).
Plus unit tests of the oracle against the vectors of `conformance.md` §2 and M4.
"""

from __future__ import annotations

import concurrent.futures
import json
import os
import random
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

HARNESS = Path(__file__).resolve().parent
ROOT = HARNESS.parent
sys.path.insert(0, str(HARNESS))
sys.path.insert(0, str(ROOT / "tools"))

import brute  # noqa: E402
import harness_common as hc  # noqa: E402
import kvtrace_io as kt  # noqa: E402


def hand_trace(path: Path, width: int, height: int, duration: int, devices: int, rows):
    """A `kvtrace 1` hand trace; rows is the list of (t, id, x_cm, y_cm)."""
    line = "%d,%d,%d,%d,0,hand,0,0,0,none,-1," % (devices, width, height, duration)
    meta = kt.TraceMeta(area_x=width, area_y=height, config_sha256=kt.config_sha256(line),
                        devices=devices, duration=duration, generator="hand",
                        generator_version="1", params="", seed="none")
    kt.write(path, meta, [kt.Row(t, i, x, y) for t, i, x, y in rows])


class OracleVectors(unittest.TestCase):
    """brute.py against the published vectors (conformance.md §2, M4, TC-6, TC-10)."""

    def run_oracle(self, width, height, duration, devices, rows, radius, history):
        with tempfile.TemporaryDirectory() as tmp:
            trace = Path(tmp) / "t.kvt"
            hand_trace(trace, width, height, duration, devices, rows)
            return brute.oracle(str(trace), width, height, history, "disk", radius)

    def test_golden_trace(self):
        result = brute.oracle(str(ROOT / "kotlin/src/test/resources/formats/golden.kvt"), 10, 10, -1,
                              "disk", 1)
        self.assertEqual([(1, 5, 5), (2, 5, 8)], result["series"])
        self.assertEqual((800, 100), (result["percent_num"], result["percent_den"]))
        self.assertEqual("union", result["mode"])
        result = brute.oracle(str(ROOT / "kotlin/src/test/resources/formats/golden.kvt"), 10, 10, 1,
                              "disk", 1)
        self.assertEqual([(1, 5, 5), (2, 5, 5)], result["series"])
        self.assertEqual((1000, 200), (result["percent_num"], result["percent_den"]))
        result = brute.oracle(str(ROOT / "kotlin/src/test/resources/formats/golden.kvt"), 10, 10, 2,
                              "disk", 1)
        self.assertEqual([(1, 5, 5), (2, 5, 8)], result["series"])
        self.assertEqual((800, 100), (result["percent_num"], result["percent_den"]))

    def test_boundary_anchors_tc6(self):
        # TC-6: 10x10, r = 1, one row each: 1, 4, 5, 0, 3 cells.
        for x, y, expect in ((1000, 550, 1), (999, 550, 4), (100, 550, 5), (1000, 1000, 0),
                             (0, 0, 3)):
            result = self.run_oracle(10, 10, 1, 1, [(1, 0, x, y)], 1, -1)
            self.assertEqual(expect, result["series"][0][1], "anchor (%d,%d)" % (x, y))

    def test_strip_window_tc10(self):
        # TC-10: 5x1 strip, r = 0, rows (0,50), (100,50), (200,50).
        rows = [(1, 0, 0, 50), (2, 0, 100, 50), (3, 0, 200, 50)]
        for history, cells, window_sum, count in ((1, [1, 1, 1], 3, 3), (2, [1, 2, 2], 4, 2),
                                                  (3, [1, 2, 3], 3, 1), (-1, [1, 2, 3], 3, 1)):
            result = self.run_oracle(5, 1, 3, 1, rows, 0, history)
            self.assertEqual(cells, [row[2] for row in result["series"]], "K = %d" % history)
            self.assertEqual(window_sum, result["window_sum"], "K = %d" % history)
            self.assertEqual(count, result["window_count"], "K = %d" % history)

    def test_reach_example(self):
        # conformance.md §2.1: I(1) = 9, I(2) = 1, u(2) = 9.
        result = brute.oracle(str(ROOT / "kotlin/src/test/resources/formats/golden-reach.kvt"), 10, 10,
                              -1, "reach")
        self.assertEqual([(1, 9, 9), (2, 1, 9)], result["series"])


class H4CorpusCompleteness(unittest.TestCase):
    """H4: the manifest against the class table (conformance.md §4)."""

    EXPECTED_COUNTS = {"A": 54, "A2": 9, "A3": 6, "B": 25, "C": 15, "D": 4, "E": 18, "F": 7,
                       "G": 3, "R": 50}

    def setUp(self):
        self.manifest = json.loads(hc.CORPUS_JSON.read_text(encoding="utf-8"))

    def test_class_counts(self):
        counts = {}
        for case in self.manifest["cases"]:
            counts[case["class"]] = counts.get(case["class"], 0) + 1
        self.assertEqual(self.EXPECTED_COUNTS, counts)

    def test_every_trace_and_hash(self):
        for case in self.manifest["cases"]:
            path = HARNESS / case["trace"]
            if case.get("optional"):
                continue
            if case.get("generated") and not path.is_file():
                continue                      # class D: built on demand with --with-d
            self.assertTrue(path.is_file(), "missing trace %s" % case["trace"])
            if case.get("trace_sha256"):
                self.assertEqual(case["trace_sha256"], hc.sha256_file(path),
                                 "sha256 of %s" % case["trace"])

    def test_every_expected_output(self):
        index = {}
        for line in (hc.EXPECTED_DIR / "index.tsv").read_text(encoding="ascii").splitlines():
            if line and not line.startswith("#"):
                name, series, summary, _ = line.split("\t")
                index[name] = (series, summary)
        for case in self.manifest["cases"]:
            if case["expect"] != "ok" or case["class"] == "D" or case.get("optional"):
                continue
            directory = hc.GOLDEN_DIR if case["class"] == "G" else hc.EXPECTED_DIR
            series = directory / (case["name"] + ".series.csv")
            summary = directory / (case["name"] + ".summary.csv")
            self.assertTrue(series.is_file(), "missing %s" % series.name)
            self.assertTrue(summary.is_file(), "missing %s" % summary.name)
            if case["class"] != "G":
                self.assertEqual(index[case["name"]],
                                 (hc.sha256_file(series), hc.sha256_file(summary)))

    def test_corpus_tsv_agrees_with_json(self):
        lines = [line for line in (HARNESS / "corpus.tsv").read_text(encoding="ascii").splitlines()
                 if line and not line.startswith("#")]
        self.assertEqual(len(self.manifest["cases"]), len(lines))
        for case, line in zip(self.manifest["cases"], lines):
            self.assertEqual(case["name"], line.split("\t")[0])

    def test_s13_s14_expected_files_are_the_oracles(self):
        """The expected files of the case `B-radius-gt-min-wl` and of class R are brute.py's.

        The 50 class R traces are uniform random integers of the harness (`random.Random(seed)`,
        the seed recorded in the manifest); `brute.py` walks every cell and computes the expected
        files, and the committed files must be those bytes and those hashes of `index.tsv`.
        """
        index = {}
        for line in (hc.EXPECTED_DIR / "index.tsv").read_text(encoding="ascii").splitlines():
            if line and not line.startswith("#"):
                name, series, summary, _ = line.split("\t")
                index[name] = (series, summary)
        names = ["B-radius-gt-min-wl"] + [case["name"] for case in self.manifest["cases"]
                                          if case["class"] == "R"]
        cases = {case["name"]: case for case in self.manifest["cases"]}
        for name in names:
            case = cases[name]
            settings = case["settings"]
            width, length = (int(side) for side in settings["area"].split("x"))
            series, summary = brute.compute(
                str(HARNESS / case["trace"]), width, length, settings["history"], "disk",
                settings.get("radius_m"))
            series_file = hc.EXPECTED_DIR / (name + ".series.csv")
            summary_file = hc.EXPECTED_DIR / (name + ".summary.csv")
            self.assertEqual(series.encode("ascii"), series_file.read_bytes(), "%s series" % name)
            self.assertEqual(summary.encode("ascii"), summary_file.read_bytes(),
                             "%s summary" % name)
            self.assertEqual(index[name], (hc.sha256_file(series_file),
                                           hc.sha256_file(summary_file)), "%s index" % name)


class H5OracleAgreement(unittest.TestCase):
    """H5 (TC-21): 300 random small cases, brute.py against the Kotlin core, seed 2026."""

    COUNT = 300

    @staticmethod
    def random_cases():
        rng = random.Random(2026)
        cases = []
        for index in range(H5OracleAgreement.COUNT):
            width = rng.randint(1, 12)
            height = rng.randint(1, 12)
            radius = rng.randint(0, 4)
            duration = rng.randint(1, 6)
            devices = rng.randint(1, 3)
            choices = [-1, 0] + [k for k in (1, 2) if k <= duration] + [duration]
            history = rng.choice(choices)
            rows = []
            for t in range(1, duration + 1):
                for device in range(devices):
                    rows.append((t, device, rng.randint(0, 100 * width),
                                 rng.randint(0, 100 * height)))
            cases.append({"index": index, "width": width, "height": height, "radius": radius,
                          "duration": duration, "devices": devices, "history": history,
                          "rows": rows})
        return cases

    @staticmethod
    def one(case):
        with tempfile.TemporaryDirectory() as tmp:
            trace = Path(tmp) / "t.kvt"
            hand_trace(trace, case["width"], case["height"], case["duration"], case["devices"],
                       case["rows"])
            settings = {"area": "%dx%d" % (case["width"], case["height"]), "range": "disk",
                        "radius_m": case["radius"], "history": case["history"]}
            template = hc.default_core_template()
            values = hc.case_values({"settings": settings}, str(trace), os.path.join(tmp, "out"))
            proc = subprocess.run(hc.substitute(template, values), capture_output=True, text=True,
                                  timeout=120)
            if proc.returncode != 0:
                return case["index"], "core exit %d: %s" % (proc.returncode,
                                                            hc.first_line(proc.stderr))
            oracle_series, oracle_summary = brute.compute(
                str(trace), case["width"], case["height"], case["history"], "disk",
                case["radius"])
            with open(os.path.join(tmp, "out.series.csv"), "rb") as handle:
                core_series = handle.read()
            with open(os.path.join(tmp, "out.summary.csv"), "rb") as handle:
                core_summary = handle.read()
            if core_series != oracle_series.encode("ascii"):
                return case["index"], "series differ"
            if core_summary != oracle_summary.encode("ascii"):
                return case["index"], "summary differ"
            return case["index"], ""

    def test_300_random_small_cases(self):
        cases = self.random_cases()
        failures = []
        with concurrent.futures.ThreadPoolExecutor(max_workers=12) as pool:
            for index, problem in pool.map(H5OracleAgreement.one, cases):
                if problem:
                    failures.append((index, problem))
        self.assertEqual([], failures, "%d of %d cases disagree" % (len(failures), self.COUNT))


def rattle_binary() -> str:
    """The Rattle binary `kcorebin` copied out of `bazel-bin`, or '' when it is not built.

    `KOVERAGE_KCOREBIN` overrides the path. The regular `./gradlew build` must not need Bazel, so
    the tests that use it are skipped when the file is absent.
    """
    path = os.environ.get("KOVERAGE_KCOREBIN") or str(HARNESS / "rattle-bin" / "kcorebin")
    return path if Path(path).is_file() else ""


def run_harness(outdir: Path, extra: list):
    """Runs `run.py --no-oracle --jobs 4 --out <outdir> [extra...]`."""
    argv = [sys.executable, str(HARNESS / "run.py"), "--out", str(outdir), "--jobs", "4",
            "--no-oracle"] + extra
    return subprocess.run(argv, capture_output=True, text=True, timeout=600)


class HarnessBehaviour(unittest.TestCase):
    """H2 determinism and H3 detection through `run.py`."""

    def run_harness(self, outdir: Path, extra):
        return run_harness(outdir, extra)

    def test_h2_two_runs_same_report(self):
        subset = ["--only", "B-n1-t1", "--only", "B-far-edge", "--only", "G-golden-k1",
                  "--only", "F-example"]
        with tempfile.TemporaryDirectory() as tmp:
            first = Path(tmp) / "one"
            second = Path(tmp) / "two"
            proc1 = self.run_harness(first, subset)
            proc2 = self.run_harness(second, subset)
            self.assertEqual(0, proc1.returncode, proc1.stdout + proc1.stderr)
            self.assertEqual(0, proc2.returncode, proc2.stdout + proc2.stderr)
            self.assertEqual(hc.sha256_file(first / "report.json"),
                             hc.sha256_file(second / "report.json"))
            self.assertEqual((first / "report.json").read_bytes(),
                             (second / "report.json").read_bytes())

    def test_h3_a_difference_is_detected(self):
        stub = ("%s %s --stub-flip --trace {trace} --area {area} --range {range} {radius_opt}"
                " --history {history}{max_cells_opt} --out {out}" % (sys.executable,
                                                                     HARNESS / "rattle_stub.py"))
        with tempfile.TemporaryDirectory() as tmp:
            proc = self.run_harness(Path(tmp) / "flip",
                                    ["--only", "B-n1-t1", "--rattle", stub])
            self.assertEqual(1, proc.returncode, proc.stdout + proc.stderr)
            report = json.loads((Path(tmp) / "flip" / "report.json").read_text(encoding="utf-8"))
            record = report["records"][0]
            self.assertEqual("differ", record["verdict"])
            self.assertEqual("series", record["first_diff"]["kind"])
            self.assertEqual(1, record["first_diff"]["first_row"]["t"])

    def test_rattle_stub_agrees(self):
        stub = ("%s %s --trace {trace} --area {area} --range {range} {radius_opt}"
                " --history {history}{max_cells_opt} --out {out}" % (sys.executable,
                                                                     HARNESS / "rattle_stub.py"))
        with tempfile.TemporaryDirectory() as tmp:
            proc = self.run_harness(Path(tmp) / "agree",
                                    ["--only", "B-n1-t1", "--only", "G-golden-k-1",
                                     "--only", "F-example", "--rattle", stub])
            self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
            report = json.loads((Path(tmp) / "agree" / "report.json").read_text(encoding="utf-8"))
            self.assertEqual(3, report["agree"])
            self.assertEqual(0, report["differ"])

    def test_not_covered_is_neither_agreement_nor_difference(self):
        # a case the connected engine is declared unable to cover: the case is
        # still run and recorded, its verdict is `notcovered`, and the run is not green.
        stub = ("%s %s --trace {trace} --area {area} --range {range} {radius_opt}"
                " --history {history}{max_cells_opt} --out {out}" % (sys.executable,
                                                                     HARNESS / "rattle_stub.py"))
        with tempfile.TemporaryDirectory() as tmp:
            proc = self.run_harness(Path(tmp) / "nc",
                                    ["--only", "F-example", "--only", "B-n1-t1",
                                     "--rattle-not-covered", "F", "--rattle", stub])
            self.assertEqual(1, proc.returncode, proc.stdout + proc.stderr)
            report = json.loads((Path(tmp) / "nc" / "report.json").read_text(encoding="utf-8"))
            self.assertEqual(1, report["agree"])
            self.assertEqual(1, report["notcovered"])
            self.assertEqual(0, report["differ"])
            verdicts = {record["case"]: record["verdict"] for record in report["records"]}
            self.assertEqual({"F-example": "notcovered", "B-n1-t1": "agree"}, verdicts)


class RattleNegativeChecks(unittest.TestCase):
    """With the Rattle binary connected, a perturbed output, a swapped file and a
    wrong exit code are each detected. Skipped when `kcorebin` is not built: the regular
    `./gradlew build` must not need Bazel (diffharness/README.md)."""

    BINARY = rattle_binary()

    def template(self, fault=None) -> str:
        command = ("%s --trace {trace} --area {area} --range {range} {radius_opt}"
                   " --history {history}{max_cells_opt} --out {out}" % self.BINARY)
        if fault is None:
            return command
        return "%s %s --fault %s -- %s" % (sys.executable, HARNESS / "faulty_engine.py", fault,
                                           command)

    def run_with(self, fault, extra):
        outdir = Path(self._tmp.name) / (fault or "real")
        rattle = self.template(fault)
        proc = run_harness(outdir, ["--rattle", rattle] + extra)
        report = json.loads((outdir / "report.json").read_text(encoding="utf-8"))
        return proc, report

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        if not self.BINARY:
            self.skipTest("kcorebin not built: diffharness/rattle-bin/kcorebin")

    def test_real_kcorebin_agrees(self):
        proc, report = self.run_with(None, ["--only", "G-golden-k-1", "--only", "G-golden-k1",
                                            "--only", "B-far-edge", "--only", "C-k-601"])
        self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
        self.assertEqual(4, report["agree"])
        self.assertEqual(0, report["differ"])

    def test_perturbed_output_detected(self):
        proc, report = self.run_with("series", ["--only", "B-n1-t1"])
        self.assertEqual(1, proc.returncode, proc.stdout + proc.stderr)
        record = report["records"][0]
        self.assertEqual("differ", record["verdict"])
        self.assertEqual("series", record["first_diff"]["kind"])
        self.assertEqual(1, record["first_diff"]["first_row"]["t"])
        self.assertEqual(1, record["first_diff"]["first_row"]["delta_covered"])

    def test_swapped_file_detected(self):
        proc, report = self.run_with("swap", ["--only", "B-n1-t1"])
        self.assertEqual(1, proc.returncode, proc.stdout + proc.stderr)
        record = report["records"][0]
        self.assertEqual("differ", record["verdict"])
        self.assertIn(record["first_diff"]["kind"], ("series", "summary"))

    def test_wrong_exit_code_detected(self):
        proc, report = self.run_with("exit", ["--only", "C-k-601"])
        self.assertEqual(1, proc.returncode, proc.stdout + proc.stderr)
        record = report["records"][0]
        self.assertEqual("differ", record["verdict"])
        self.assertEqual("error-handling", record["first_diff"]["kind"])
        self.assertEqual({"exit": 2, "code": "E22"}, record["first_diff"]["expected"])
        # the faulty engine refused with the right code but exited 0; the harness keeps the
        # error line only of a non-zero exit, so the recorded code is empty and the exit is the
        # discrepancy
        self.assertEqual(0, record["first_diff"]["rattle"]["exit"])
        self.assertEqual(2, record["kotlin"]["exit"])


if __name__ == "__main__":
    unittest.main()
