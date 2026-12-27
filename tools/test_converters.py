#!/usr/bin/env python3
"""Tests of the converter tools: CV1–CV6, the test
cases TC-55…TC-60 of `spec/conformance.md` §3.2.

    TC-55 / CV1  BonnMotion round trip                       tools/bonnmotion2trace.py, trace2bm.py
    TC-56 / CV2  BonnMotion interpolation vectors            tools/bonnmotion2trace.py
    TC-57 / CV3  the ONE round trip                         tools/one2trace.py, trace2one.py
    TC-58 / CV4  the BonnMotion `.one` file                 tools/one2trace.py
    TC-59 / CV5  real trajectories, two input forms          tools/real2trace.py
    TC-60 / CV6  real trajectories, rejected inputs          tools/real2trace.py

Fixtures: `src/test/resources/converters/` (synthetic, written by `make_fixtures.py`; the
SHA-256 of every one is in `SHA256SUMS` and checked by `FixturesTest`). No BonnMotion and no
the ONE installation is needed: only the fixture text files are read.

Run from the repository root:
    python3 -m unittest discover -s tools -p 'test_*.py'
"""

import gzip
import hashlib
import random
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import kvtrace_io as kt
import kvconvert as kc

ROOT = Path(__file__).resolve().parent.parent
TOOLS = ROOT / "tools"
FIX = ROOT / "kotlin" / "src" / "test" / "resources" / "converters"
NOT_FIXTURES = {"SHA256SUMS", "README.md", "make_fixtures.py"}


def run_tool(name, *args):
    """Run tools/<name> with [args]; returns the CompletedProcess (text)."""
    return subprocess.run(
        [sys.executable, str(TOOLS / name)] + [str(a) for a in args],
        cwd=str(ROOT), capture_output=True, text=True,
    )


def sha256(path):
    with open(path, "rb") as fh:
        return hashlib.sha256(fh.read()).hexdigest()


class FixturesTest(unittest.TestCase):
    """The fixtures are synthetic and their SHA-256 are recorded (task acceptance)."""

    def test_sha256sums_cover_and_match_every_fixture(self):
        listed = {}
        for line in (FIX / "SHA256SUMS").read_text(encoding="ascii").splitlines():
            digest, name = line.split("  ", 1)
            listed[name] = digest
        on_disk = {
            path.relative_to(FIX).as_posix()
            for path in FIX.rglob("*")
            if path.is_file() and path.relative_to(FIX).as_posix() not in NOT_FIXTURES
        }
        self.assertEqual(on_disk, set(listed))
        for name, digest in listed.items():
            self.assertEqual(digest, sha256(FIX / name), name)
        self.assertEqual(15, len(listed))
        print("fixtures: 15 files, SHA256SUMS matches every one")

    def test_fixture_shapes(self):
        movements = gzip.decompress((FIX / "bm_rwp5_60.movements.gz").read_bytes()).decode("ascii")
        lines = movements.splitlines()
        self.assertEqual(5, len(lines))
        for line in lines:
            fields = line.split()
            self.assertEqual(61 * 3, len(fields))
            self.assertEqual(["0", "1", "60"], [fields[0], fields[3], fields[-3]])
        one_rows = (FIX / "one_5nodes_60s.txt").read_text(encoding="ascii").splitlines()
        self.assertEqual("0 60 0 500 0 500", one_rows[0])
        self.assertEqual(1 + 61 * 5, len(one_rows))
        bm_one_rows = (FIX / "bm_rwp5_60.one").read_text(encoding="ascii").splitlines()
        self.assertEqual("0.0 60.0 0.0 500.0 0.0 500.0", bm_one_rows[0])
        self.assertEqual(1 + 60 * 5, len(bm_one_rows))
        print("fixtures: bm movements 5 nodes x 61 waypoints; one file 61 samples x 5 ids; "
              ".one file 60 samples x 5 ids")


class BonnMotionConverterTest(unittest.TestCase):
    """CV1, CV2 and the 3-D rejection (bonnmotion-converter.md §5)."""

    def test_tc56_interpolation_vectors(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "interp.kvt"
            result = run_tool("bonnmotion2trace.py", "--movements", FIX / "bm_interp_1node.movements",
                              "--area", "100x100", "--duration", "20", "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            meta, rows = kt.read(out)
            self.assertEqual((100, 100, 1, 21), (meta.area_x, meta.area_y, meta.devices, meta.duration))
            self.assertEqual("bonnmotion", meta.generator)
            self.assertEqual("3.0.1", meta.generator_version)
            self.assertEqual("bonnmotion-3.0.1", meta.source)
            self.assertEqual("format=native;interval_s=1;model=unknown", meta.params)
            self.assertEqual("none", meta.seed)
            by_key = {(row.t, row.id): (row.x_cm, row.y_cm) for row in rows}
            self.assertEqual((5000, 0), by_key[(6, 0)])        # sample t = 5
            self.assertEqual((10000, 2500), by_key[(16, 0)])   # sample t = 15
            self.assertEqual((10000, 5000), by_key[(21, 0)])   # sample t = 20
            self.assertEqual(21, len(rows))
            print("TC-56/CV2: t=6 (5000,0), t=16 (10000,2500), t=21 (10000,5000) exact cm")

    def test_tc55_round_trip_byte_identical(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            first = tmp / "t1.kvt"
            movements = tmp / "back.movements"
            second = tmp / "t2.kvt"
            common = ["--params", FIX / "bm_rwp5_60.params", "--duration", "60", "--area", "500x500"]
            result = run_tool("bonnmotion2trace.py", "--movements", FIX / "bm_rwp5_60.movements.gz",
                              *common, "--out", first)
            self.assertEqual(0, result.returncode, result.stderr)
            result = run_tool("trace2bm.py", "--trace", first, "--out", movements)
            self.assertEqual(0, result.returncode, result.stderr)
            original = gzip.decompress((FIX / "bm_rwp5_60.movements.gz").read_bytes())
            self.assertEqual(original, movements.read_bytes())
            result = run_tool("bonnmotion2trace.py", "--movements", movements, *common,
                              "--out", second)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(first.read_bytes(), second.read_bytes())
            meta, rows = kt.read(first)
            self.assertEqual((500, 500, 5, 61), (meta.area_x, meta.area_y, meta.devices, meta.duration))
            self.assertEqual(305, len(rows))
            self.assertEqual("42", meta.seed)
            self.assertEqual("format=native;interval_s=1;model=RandomWaypoint", meta.params)
            print("TC-55/CV1: 5 nodes, T=61, trace2bm reproduces the movements text; "
                  "the two traces are byte-identical (%d bytes, sha256 %s)"
                  % (len(first.read_bytes()), sha256(first)))

    def test_tc55_metadata_and_config_sha256(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "t.kvt"
            result = run_tool("bonnmotion2trace.py", "--movements", FIX / "bm_rwp5_60.movements.gz",
                              "--params", FIX / "bm_rwp5_60.params", "--duration", "60",
                              "--area", "500x500", "--tag", "synth", "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            meta = kt.read(out)[0]
            self.assertEqual("format=native;interval_s=1;model=RandomWaypoint;tag=synth",
                             meta.params)
            content_sha = hashlib.sha256(
                gzip.decompress((FIX / "bm_rwp5_60.movements.gz").read_bytes())).hexdigest()
            line = ("5,500,500,61,0,bonnmotion,1,5,0,42,-1,,"
                    "format=native;interval_s=1;model=RandomWaypoint;source_sha256=%s"
                    % content_sha)
            self.assertEqual(kt.config_sha256(line), meta.config_sha256)
            self.assertTrue(kt.params_valid(meta.params))
            print("CV1 metadata: seed=42, model=RandomWaypoint, config_sha256 pins the movements "
                  "content (%s...)" % content_sha[:12])

    def test_duration_defaults_to_the_params_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            explicit = tmp / "explicit.kvt"
            default = tmp / "default.kvt"
            args = ["--movements", FIX / "bm_rwp5_60.movements.gz",
                    "--params", FIX / "bm_rwp5_60.params", "--area", "500x500"]
            self.assertEqual(0, run_tool("bonnmotion2trace.py", *args, "--duration", "60",
                                         "--out", explicit).returncode)
            result = run_tool("bonnmotion2trace.py", *args, "--out", default)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(explicit.read_bytes(), default.read_bytes())

    def test_a_3d_movements_file_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("bonnmotion2trace.py", "--movements", FIX / "errors" / "bm_3d.movements",
                              "--area", "100x100", "--duration", "20", "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("3-D", result.stderr)
            self.assertFalse(out.exists())

    def test_area_must_equal_the_params_area(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("bonnmotion2trace.py", "--movements", FIX / "bm_rwp5_60.movements.gz",
                              "--params", FIX / "bm_rwp5_60.params", "--duration", "60",
                              "--area", "400x500", "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("does not equal the params", result.stderr)
            self.assertFalse(out.exists())

    def test_tag_must_be_a_params_value(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("bonnmotion2trace.py", "--movements", FIX / "bm_rwp5_60.movements.gz",
                              "--params", FIX / "bm_rwp5_60.params", "--duration", "60",
                              "--area", "500x500", "--tag", "a b", "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("--tag", result.stderr)

    def test_trace2bm_reports_a_malformed_trace(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.movements"
            bad = ROOT / "kotlin" / "src" / "test" / "resources" / "formats" / "errors" / "e05-dt-2.kvt"
            result = run_tool("trace2bm.py", "--trace", bad, "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertTrue(result.stderr.startswith("kvtrace: E05 line 5: "), result.stderr)
            self.assertFalse(out.exists())


class OneConverterTest(unittest.TestCase):
    """CV3, CV4 and the ONEC-3/ONEC-4 rejections (one-converter.md §5)."""

    def test_tc57_round_trip_byte_identical(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            first = tmp / "t1.kvt"
            back = tmp / "back.txt"
            second = tmp / "t2.kvt"
            result = run_tool("one2trace.py", "--file", FIX / "one_5nodes_60s.txt", "--out", first)
            self.assertEqual(0, result.returncode, result.stderr)
            result = run_tool("trace2one.py", "--trace", first, "--out", back)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual((FIX / "one_5nodes_60s.txt").read_bytes(), back.read_bytes())
            result = run_tool("one2trace.py", "--file", back, "--out", second)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(first.read_bytes(), second.read_bytes())
            meta, rows = kt.read(first)
            self.assertEqual((500, 500, 5, 61), (meta.area_x, meta.area_y, meta.devices, meta.duration))
            self.assertEqual("one", meta.generator)
            self.assertEqual("1.6.0", meta.generator_version)
            self.assertEqual("the-one-c973bfb", meta.source)
            self.assertEqual("format=external-movement;interval_s=1", meta.params)
            self.assertEqual("none", meta.seed)
            self.assertEqual(305, len(rows))
            print("TC-57/CV3: T=61, trace2one reproduces the ONE file; the two traces are "
                  "byte-identical (%d bytes, sha256 %s)" % (len(first.read_bytes()), sha256(first)))

    def test_tc58_bonn_motion_one_file(self):
        source = {}
        for line in (FIX / "bm_rwp5_60.one").read_text(encoding="ascii").splitlines()[1:]:
            t, i, x, y = line.split()
            source[(int(t), int(i))] = (float(x), float(y))
        self.assertEqual(60 * 5, len(source))
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "bmone.kvt"
            result = run_tool("one2trace.py", "--file", FIX / "bm_rwp5_60.one", "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            meta, rows = kt.read(out)
            self.assertEqual((500, 500, 5, 60), (meta.area_x, meta.area_y, meta.devices, meta.duration))
            self.assertEqual(300, len(rows))
            for row in rows:
                x, y = source[(row.t - 1, row.id)]  # row t <-> source time t - 1
                self.assertLess(abs(row.x_cm - 100.0 * x), 1.0)
                self.assertLess(abs(row.y_cm - 100.0 * y), 1.0)
                self.assertEqual(int(x // 1), row.x_cm // 100)  # anchor = floor(x)
                self.assertEqual(int(y // 1), row.y_cm // 100)
            print("TC-58/CV4: T=60; row t <-> source time t-1; |x_cm - 100x| < 1; anchor = floor(x)")

    def test_a_2s_interval_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("one2trace.py", "--file", FIX / "errors" / "one_gap2s.txt",
                              "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("E_ONE_INTERVAL", result.stderr)
            self.assertFalse(out.exists())

    def test_a_non_integer_id_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("one2trace.py", "--file", FIX / "errors" / "one_badid.txt",
                              "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("E_ONE_ID", result.stderr)
            self.assertFalse(out.exists())

    def test_metadata_and_config_sha256(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "t.kvt"
            result = run_tool("one2trace.py", "--file", FIX / "one_5nodes_60s.txt", "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            meta = kt.read(out)[0]
            file_sha = sha256(FIX / "one_5nodes_60s.txt")
            line = ("5,500,500,61,0,one,0,0,0,none,-1,,"
                    "format=external-movement;interval_s=1;source_sha256=%s" % file_sha)
            self.assertEqual(kt.config_sha256(line), meta.config_sha256)
            print("CV3 metadata: config_sha256 pins the input file (%s...)" % file_sha[:12])


class RealConverterTest(unittest.TestCase):
    """CV5 (two input forms), CV6 (rejections) and the metadata (recorded-trajectories.md §5)."""

    def _convert(self, fmt, fixture, out, area="400x400", *extra):
        args = ["--format", fmt, "--file", fixture, "--area", area, "--out", out] + list(extra)
        result = run_tool("real2trace.py", *args)
        self.assertEqual(0, result.returncode, result.stderr)
        return kt.read(out)

    def test_tc59_the_two_forms_give_the_same_rows(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            meta_csv, rows_csv = self._convert("csv", FIX / "real_cv5.csv", tmp / "csv.kvt")
            meta_log, rows_log = self._convert("koverage-log", FIX / "real_cv5.log",
                                               tmp / "log.kvt")
            self.assertEqual(rows_csv, rows_log)
            self.assertEqual(15, len(rows_csv))
            self.assertEqual((400, 400, 3, 5),
                             (meta_csv.area_x, meta_csv.area_y, meta_csv.devices, meta_csv.duration))
            self.assertEqual((meta_csv.area_x, meta_csv.area_y, meta_csv.devices,
                              meta_csv.duration),
                             (meta_log.area_x, meta_log.area_y, meta_log.devices,
                              meta_log.duration))
            self.assertEqual("real", meta_csv.generator)
            self.assertEqual("1.0", meta_csv.generator_version)
            self.assertEqual("real", meta_log.generator)
            self.assertEqual("none", meta_csv.seed)
            # the provenance differs by construction: `params` names the input format and the
            # input file's sha256, and config_sha256 pins it (recorded-trajectories.md §4)
            self.assertNotEqual(meta_csv.params, meta_log.params)
            self.assertEqual("file_sha256=%s;format=csv" % sha256(FIX / "real_cv5.csv"),
                             meta_csv.params)
            self.assertEqual("file_sha256=%s;format=koverage-log" % sha256(FIX / "real_cv5.log"),
                             meta_log.params)
            by_key = {(row.t, row.id): (row.x_cm, row.y_cm) for row in rows_log}
            self.assertEqual((1050, 2025), by_key[(1, 0)])      # row (id, t) = (0, 1)
            self.assertEqual((25475, 30450), by_key[(5, 2)])
            print("TC-59/CV5: csv and koverage-log give the same 15 rows (3 devices x 5 steps); "
                  "the metadata differs only in params/config_sha256 (input format and sha256)")

    def test_tc60_missing_row_is_e_real_gap(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("real2trace.py", "--format", "csv", "--file",
                              FIX / "errors" / "real_missing_row.csv", "--area", "400x400",
                              "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("E_REAL_GAP", result.stderr)
            self.assertIn("id 1 has no row at t = 3", result.stderr)
            self.assertFalse(out.exists())

    def test_tc60_non_1s_gap_is_e_real_gap(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("real2trace.py", "--format", "csv", "--file",
                              FIX / "errors" / "real_gap.csv", "--area", "400x400", "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("E_REAL_GAP", result.stderr)
            self.assertFalse(out.exists())

    def test_tc60_negative_coordinate_is_e_real_coord(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("real2trace.py", "--format", "csv", "--file",
                              FIX / "errors" / "real_neg.csv", "--area", "400x400", "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("E_REAL_COORD", result.stderr)
            self.assertFalse(out.exists())

    def test_tc60_id_not_0_to_n_minus_1_is_e_real_id(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("real2trace.py", "--format", "koverage-log", "--file",
                              FIX / "errors" / "real_badid.log", "--area", "400x400", "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("E_REAL_ID", result.stderr)
            self.assertFalse(out.exists())

    def test_tc60_duplicate_id_time_is_e_real_dup(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("real2trace.py", "--format", "csv", "--file",
                              FIX / "errors" / "real_dup.csv", "--area", "400x400", "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("E_REAL_DUP", result.stderr)
            self.assertFalse(out.exists())

    def test_tag_is_the_source_key_and_optional(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            tagged = tmp / "tagged.kvt"
            plain = tmp / "plain.kvt"
            meta, _ = self._convert("csv", FIX / "real_cv5.csv", tagged, "400x400",
                                    "--tag", "geolife-like")
            self.assertEqual("geolife-like", meta.source)
            meta, _ = self._convert("csv", FIX / "real_cv5.csv", plain)
            self.assertIsNone(meta.source)
            self.assertIn(b"\nsource=", tagged.read_bytes())
            self.assertNotIn(b"source=", plain.read_bytes())

    def test_csv_ids_are_reindexed_in_ascending_order(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            source = tmp / "ids.csv"
            source.write_text(
                "id,t,x_m,y_m\n"
                "9,10,1.0,2.0\n"
                "5,10,3.0,4.0\n"
                "7,10,5.0,6.0\n"
                "9,11,1.5,2.5\n"
                "5,11,3.5,4.5\n"
                "7,11,5.5,6.5\n", encoding="ascii")
            meta, rows = self._convert("csv", source, tmp / "ids.kvt")
            self.assertEqual((3, 2), (meta.devices, meta.duration))
            by_key = {(row.t, row.id): (row.x_cm, row.y_cm) for row in rows}
            self.assertEqual((300, 400), by_key[(1, 0)])   # id 5 -> 0
            self.assertEqual((500, 600), by_key[(1, 1)])   # id 7 -> 1
            self.assertEqual((100, 200), by_key[(1, 2)])   # id 9 -> 2
            self.assertEqual((350, 450), by_key[(2, 0)])

    def test_csv_without_header_and_time_normalisation(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            head = tmp / "head.csv"
            nohead = tmp / "nohead.csv"
            head.write_text("id,t,x_m,y_m\n0,100,1.5,2.5\n0,101,1.75,2.75\n", encoding="ascii")
            nohead.write_text("0,100,1.5,2.5\n0,101,1.75,2.75\n", encoding="ascii")
            meta_head, rows_head = self._convert("csv", head, tmp / "a.kvt")
            meta_no, rows_no = self._convert("csv", nohead, tmp / "b.kvt", "400x400", "--no-header")
            self.assertEqual(rows_head, rows_no)
            self.assertEqual((1, 2), (meta_head.devices, meta_head.duration))
            self.assertEqual([1, 2], [row.t for row in rows_no])  # first time -> row 1

    def test_no_header_is_rejected_for_koverage_log(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("real2trace.py", "--format", "koverage-log", "--file",
                              FIX / "real_cv5.log", "--area", "400x400", "--no-header",
                              "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("--no-header", result.stderr)


class EdgeTest(unittest.TestCase):
    """The quantisation-interval midpoint, and positions on the far edge of the area."""

    def test_metres_text_round_trips_through_to_cm(self):
        for x_cm in range(0, 100001):
            self.assertEqual(x_cm, kt.to_cm(float(kc.metres_text(x_cm))), x_cm)
        rnd = random.Random(2026)
        samples = [0, 1, 99, 100, 101, 1234, 49999, 50100, 123456789, 2147483599,
                   2147483600]
        samples += [rnd.randint(0, 2147483600) for _ in range(20000)]
        for x_cm in samples:
            self.assertEqual(x_cm, kt.to_cm(float(kc.metres_text(x_cm))), x_cm)
        # the far edge of an area writes the quantised value itself (100 * area would never
        # come back from the midpoint beyond the area)
        self.assertEqual("500.000", kc.metres_text(50000, 500))
        self.assertEqual(50000, kt.to_cm(float(kc.metres_text(50000, 500))))
        print("metres_text: to_cm(midpoint) == x_cm for 0..100000, the far-edge guard and 20011 "
              "sampled values to 2 147 483 600")

    def _far_edge_trace(self, path):
        meta = kt.TraceMeta(area_x=10, area_y=10, config_sha256="0" * 64, devices=1, duration=2,
                            generator="hand", generator_version="1", params="", seed="none")
        kt.write(path, meta, [kt.Row(1, 0, 1000, 1000), kt.Row(2, 0, 0, 0)])

    def test_far_edge_position_round_trips_through_bonnmotion(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            trace = tmp / "edge.kvt"
            self._far_edge_trace(trace)
            movements = tmp / "edge.movements"
            back = tmp / "edge2.kvt"
            self.assertEqual(0, run_tool("trace2bm.py", "--trace", trace,
                                         "--out", movements).returncode)
            self.assertIn(b"10.000", movements.read_bytes())
            result = run_tool("bonnmotion2trace.py", "--movements", movements, "--area", "10x10",
                              "--duration", "1", "--out", back)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(kt.read(trace)[1], kt.read(back)[1])

    def test_far_edge_position_round_trips_through_the_one(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            trace = tmp / "edge.kvt"
            self._far_edge_trace(trace)
            one = tmp / "edge.one"
            back = tmp / "edge2.kvt"
            self.assertEqual(0, run_tool("trace2one.py", "--trace", trace, "--out", one).returncode)
            result = run_tool("one2trace.py", "--file", one, "--out", back)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(kt.read(trace)[1], kt.read(back)[1])


if __name__ == "__main__":
    unittest.main()
