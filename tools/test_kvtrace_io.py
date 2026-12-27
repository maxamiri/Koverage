#!/usr/bin/env python3
"""Tests of tools/kvtrace_io.py: trace-format.md §1–§8 and conformance.md §2.

The test ids are TR1–TR5 and conformance.md (TC-15,
TC-16, TC-17, TC-19, TC-22, TC-27, TC-28, TC-69). The corpus and its manifest `errors.tsv` in
kotlin/src/test/resources/formats are shared with the Kotlin KvTraceTest.

Run from the repository root:
    python3 -m unittest discover -s tools -p 'test_*.py'
"""

import math
import random
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import kvtrace_io as kt

ROOT = Path(__file__).resolve().parent.parent
FORMATS = ROOT / "kotlin" / "src" / "test" / "resources" / "formats"

GOLDEN_SHA = "508412c019fc9c5af646842c7e18f47bad046f892e505324265979808282f4d9"
GOLDEN_REACH_SHA = "f19bb2ff7347e12ad068ce834c76183990acc3db86d1e533dda298453eb1f8f3"
HAND_CONFIG_SHA = "427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b"
HAND_LINE = "1,10,10,2,0,hand,0,0,0,none,-1,"

GOLDEN_TEXT = (
    "kvtrace 1\n"
    "area=10x10\n"
    "config_sha256=%s\n" % HAND_CONFIG_SHA +
    "devices=1\n"
    "dt=1\n"
    "duration=2\n"
    "generator=hand\n"
    "generator_version=1\n"
    "params=\n"
    "seed=none\n"
    "t,id,x_cm,y_cm\n"
    "1,0,250,550\n"
    "2,0,300,600\n"
)

GOLDEN_REACH_TEXT = (
    "kvtrace 2\n"
    "area=10x10\n"
    "config_sha256=%s\n" % HAND_CONFIG_SHA +
    "devices=1\n"
    "dt=1\n"
    "duration=2\n"
    "generator=hand\n"
    "generator_version=1\n"
    "params=\n"
    "reach_model=LogDistance\n"
    "seed=none\n"
    "t,id,x_cm,y_cm,reach_cm\n"
    "1,0,250,550,150\n"
    "2,0,300,600,0\n"
)


def golden_meta():
    return kt.TraceMeta(
        area_x=10, area_y=10, config_sha256=HAND_CONFIG_SHA, devices=1, duration=2,
        generator="hand", generator_version="1", params="", seed="none",
    )


def golden_rows():
    return [kt.Row(1, 0, 250, 550), kt.Row(2, 0, 300, 600)]


def golden_reach_meta():
    return kt.TraceMeta(
        area_x=10, area_y=10, config_sha256=HAND_CONFIG_SHA, devices=1, duration=2,
        generator="hand", generator_version="1", params="", seed="none",
        version=2, reach_model="LogDistance",
    )


def golden_reach_rows():
    return [kt.Row(1, 0, 250, 550, 150), kt.Row(2, 0, 300, 600, 0)]


def corpus(name):
    return (FORMATS / name).read_bytes()


def error_manifest():
    cases = []
    for line in (FORMATS / "errors.tsv").read_text(encoding="ascii").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        name, code, lineno = line.split("\t")
        cases.append((name, code, int(lineno)))
    return cases


class GoldenTraceTest(unittest.TestCase):
    def test_tr1_golden_trace_from_fields(self):
        text = kt.render(golden_meta(), golden_rows())
        self.assertEqual(GOLDEN_TEXT, text)
        data = text.encode("ascii")
        self.assertEqual(218, len(data))
        self.assertEqual(GOLDEN_SHA, kt.sha256_hex(data))
        self.assertEqual(HAND_CONFIG_SHA, kt.config_sha256(HAND_LINE))
        self.assertEqual(GOLDEN_TEXT.encode("ascii"), corpus("golden.kvt"))

    def test_tr1_golden_trace_round_trip(self):
        meta, rows = kt.read(FORMATS / "golden.kvt")
        self.assertEqual(golden_meta(), meta)
        self.assertEqual(golden_rows(), rows)
        self.assertEqual(corpus("golden.kvt"), kt.render(meta, rows).encode("ascii"))
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "golden.kvt"
            kt.write(out, meta, rows)
            self.assertEqual(corpus("golden.kvt"), out.read_bytes())

    def test_tr1_kvtrace2_example(self):
        text = kt.render(golden_reach_meta(), golden_reach_rows())
        self.assertEqual(GOLDEN_REACH_TEXT, text)
        data = text.encode("ascii")
        self.assertEqual(257, len(data))
        self.assertEqual(GOLDEN_REACH_SHA, kt.sha256_hex(data))
        self.assertEqual(data, corpus("golden-reach.kvt"))
        meta, rows = kt.read(FORMATS / "golden-reach.kvt")
        self.assertEqual(golden_reach_meta(), meta)
        self.assertEqual(golden_reach_rows(), rows)

    def test_tr1_valid_corpus_round_trip(self):
        files = sorted((FORMATS / "valid").glob("*.kvt"))
        self.assertGreaterEqual(len(files), 10)
        for path in files:
            data = path.read_bytes()
            meta, rows = kt.parse_bytes(data)
            self.assertEqual(meta.devices * meta.duration, len(rows), path.name)
            self.assertEqual(data, kt.render(meta, rows).encode("ascii"), path.name)
            for row in rows:
                if meta.version == 1:
                    self.assertIsNone(row.reach_cm, path.name)
                else:
                    self.assertIsNotNone(row.reach_cm, path.name)


class ToCmTest(unittest.TestCase):
    def test_tr3_to_cm_vectors_and_random_doubles(self):
        vectors = [
            (0.0, 0), (0.999, 99), (1.0, 100), (9.999, 999), (12.345678, 1234),
            (4999.999999, 499999), (1.5, 150), (2.0, 200), (10.0, 1000),
            (5000.0, 500000), (21474836.0, 2147483600),
        ]
        for x, expected in vectors:
            self.assertEqual(expected, kt.to_cm(x), repr(x))
        rng = random.Random(20261220)
        for _ in range(1_000_000):
            x = rng.random() * 5000.0
            q = kt.to_cm(x)
            self.assertEqual(math.floor(x), q // 100)
            residual = 100.0 * x - q
            self.assertTrue(0.0 <= residual < 1.0 + 1e-9, (x, q, residual))

    def test_tc86_to_cm_refuses_values_outside_its_domain(self):
        for x in (-0.001, 21474837.0):
            with self.assertRaises(ValueError, msg=repr(x)):
                kt.to_cm(x)
        print("TC-86: to_cm(-0.001) and to_cm(21474837.0) are refused")


class ConfigVectorsTest(unittest.TestCase):
    def test_tr2_config_sha256_and_params_vectors(self):
        vectors = [
            (HAND_LINE,
             "427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b",
             ""),
            ("5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,",
             "eef5f10b76c47af4d6bd540ddfc0ab505649132a2075c352374278635f284431",
             "maxSpeed=15;minSpeed=5;waitTime=0"),
            ("6,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,",
             "fcc7b0f3868804229682c4aa88baae0799148f7eae4a13a15168987d4a8ef1d5",
             "maxSpeed=15;minSpeed=5;waitTime=0"),
            ("5,5000,5000,600,50,GaussMarkov,5,15,0,42,-1,,alpha=0.75;meanSpeed=10;velocityStdDev=2",
             "2423948af21ea504632c9b4588207d5483074a6124d3985708a2110de9e6c6e8",
             "alpha=0.75;maxSpeed=15;meanSpeed=10;minSpeed=5;velocityStdDev=2;waitTime=0"),
            ("5,5000,5000,600,50,SmoothRandom,5,15,0,42,-1,,"
             "prefSpeeds=5:0.25|10:0.25|15:0.25;maxAccel=1;minAccel=-1;"
             "speedChangeRate=0.016666666666666666;directionChangeRate=0.016666666666666666;"
             "curveTimeMin=2;curveTimeMax=10",
             "8ec176c6b73a7b090315e8cce6506d5a3b45651f766b4b1beacb1e9f7d5abbcd",
             "curveTimeMax=10;curveTimeMin=2;directionChangeRate=0.016666666666666666;maxAccel=1;"
             "maxSpeed=15;minAccel=-1;minSpeed=5;prefSpeeds=5:0.25|10:0.25|15:0.25;"
             "speedChangeRate=0.016666666666666666;waitTime=0"),
        ]
        for line, sha, params in vectors:
            self.assertEqual(sha, kt.config_sha256(line), line)
            self.assertEqual(params, kt.params_string(line), line)
        # REQ-T-5: the merge is not applied when generator is `hand`; the REQ-T-11
        # table and the golden trace of conformance.md §2 have params = "".
        self.assertEqual("", kt.params_string(HAND_LINE))
        self.assertEqual(
            "koverage-generator-config v1\nareaX=10\nareaY=10\ncarCount=1\nduration=2\nmaxSpeed=0\n"
            "minSpeed=0\nmobility=hand\nmodelParams=\nseed=none\nwaitTime=0\n",
            kt.canonical_config_text(HAND_LINE),
        )


class ErrorCorpusTest(unittest.TestCase):
    def test_tr4_error_corpus_codes_and_lines(self):
        cases = error_manifest()
        self.assertGreaterEqual(len(cases), 100)
        seen = set()
        for name, code, lineno in cases:
            with self.assertRaises(kt.KvTraceError, msg=name) as ctx:
                kt.parse_bytes((FORMATS / "errors" / name).read_bytes())
            self.assertEqual(code, ctx.exception.code, name)
            self.assertEqual(lineno, ctx.exception.line, name)
            self.assertEqual("kvtrace: %s line %d: %s" % (code, lineno, ctx.exception.detail),
                             str(ctx.exception), name)
            seen.add(ctx.exception.code)
        self.assertEqual({"E%02d" % n for n in range(1, 14)}, seen)

    def test_tc15_parser_rejections(self):
        cases = [
            ("e01-crlf-line4.kvt", "E01", 4), ("e02-kvtrace-3.kvt", "E02", 1),
            ("e03-unknown-key.kvt", "E03", 11), ("e03-out-of-order.kvt", "E03", 6),
            ("e05-dt-2.kvt", "E05", 5), ("e04-missing-seed.kvt", "E04", 10),
            ("e06-header-names.kvt", "E06", 11), ("e07-leading-zero.kvt", "E07", 12),
            ("e08-t-zero.kvt", "E08", 12), ("e08-duplicate-row.kvt", "E08", 13),
            ("e10-id-one-device.kvt", "E10", 12), ("e11-x-too-big.kvt", "E11", 12),
            ("e12-extra-row.kvt", "E12", 14), ("e13-reach-too-big.kvt", "E13", 13),
        ]
        for name, code, lineno in cases:
            with self.assertRaises(kt.KvTraceError, msg=name) as ctx:
                kt.parse_bytes((FORMATS / "errors" / name).read_bytes())
            self.assertEqual((code, lineno), (ctx.exception.code, ctx.exception.line), name)

    def test_tc22_parser_precedence(self):
        with self.assertRaises(kt.KvTraceError) as ctx:
            kt.parse_bytes(corpus("errors/precedence-e05-line3-before-line7.kvt"))
        self.assertEqual(("E05", 3), (ctx.exception.code, ctx.exception.line))

    def test_tc27_encoding_errors(self):
        for name in ("e01-crlf-line4.kvt", "e01-bom.kvt", "e01-no-final-lf.kvt",
                     "e01-tab.kvt", "e01-utf8.kvt"):
            with self.assertRaises(kt.KvTraceError, msg=name) as ctx:
                kt.parse_bytes((FORMATS / "errors" / name).read_bytes())
            self.assertEqual("E01", ctx.exception.code, name)

    def test_tc28_metadata_grammar_errors(self):
        cases = [("e05-dt-2.kvt", "E05"), ("e04-missing-seed.kvt", "E04"),
                 ("e05-seed-plus.kvt", "E05"), ("e05-area-zero.kvt", "E05")]
        for name, code in cases:
            with self.assertRaises(kt.KvTraceError, msg=name) as ctx:
                kt.parse_bytes((FORMATS / "errors" / name).read_bytes())
            self.assertEqual(code, ctx.exception.code, name)

    def test_tc69_kvtrace2_parser(self):
        meta, rows = kt.read(FORMATS / "golden-reach.kvt")
        self.assertEqual(2, len(rows))
        rejected = [
            ("e13-reach-too-big.kvt", "E13", 13), ("e04-missing-reach-model.kvt", "E04", 11),
            ("e05-reach-model-unknown.kvt", "E05", 10), ("e06-header-v1-in-v2.kvt", "E06", 12),
            ("e07-four-fields-in-v2.kvt", "E07", 13), ("e03-reach-model-in-v1.kvt", "E03", 10),
        ]
        for name, code, lineno in rejected:
            with self.assertRaises(kt.KvTraceError, msg=name) as ctx:
                kt.parse_bytes((FORMATS / "errors" / name).read_bytes())
            self.assertEqual((code, lineno), (ctx.exception.code, ctx.exception.line), name)

    def test_parse_text_non_ascii_is_e01(self):
        with self.assertRaises(kt.KvTraceError) as ctx:
            kt.parse_text(GOLDEN_TEXT.replace("generator=hand\n", "generator=hand\u00e9\n"))
        self.assertEqual(("E01", 7), (ctx.exception.code, ctx.exception.line))


class MetadataAndWriterTest(unittest.TestCase):
    def test_tc19_metadata_of_a_generator_trace(self):
        line = "5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,"
        meta = kt.TraceMeta(
            area_x=5000, area_y=5000, config_sha256=kt.config_sha256(line), devices=5,
            duration=600, generator="RandomWaypoint", generator_version="2.1.0",
            params=kt.params_string(line), seed="42", rng="xoshiro256starstar-1.0",
        )
        self.assertEqual(
            ["area=5000x5000",
             "config_sha256=eef5f10b76c47af4d6bd540ddfc0ab505649132a2075c352374278635f284431",
             "devices=5", "dt=1", "duration=600", "generator=RandomWaypoint",
             "generator_version=2.1.0", "params=maxSpeed=15;minSpeed=5;waitTime=0",
             "rng=xoshiro256starstar-1.0", "seed=42"],
            kt.metadata_lines(meta),
        )
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "g3.kvt"
            with kt.TraceWriter(out, meta) as writer:
                for t in range(1, meta.duration + 1):
                    for rid in range(meta.devices):
                        writer.row(t, rid, rid * 100, t * 10)
            parsed_meta, rows = kt.read(out)
            self.assertEqual(meta, parsed_meta)
            self.assertEqual(3000, len(rows))
            self.assertTrue(out.read_bytes().startswith(
                ("kvtrace 1\n" + "\n".join(kt.metadata_lines(meta)) + "\n").encode("ascii")))

    def test_writer_rejects_invalid_use(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            self.assertEqual(golden_meta(), golden_meta())  # frozen dataclass
            with self.assertRaises(ValueError):
                kt.check_meta(kt.TraceMeta(
                    area_x=10, area_y=10, config_sha256=HAND_CONFIG_SHA, devices=1, duration=2,
                    generator="hand", generator_version="1", params="", seed="none",
                    reach_model="LogDistance"))
            with self.assertRaises(ValueError):
                kt.check_meta(kt.TraceMeta(
                    area_x=10, area_y=10, config_sha256=HAND_CONFIG_SHA, devices=1, duration=2,
                    generator="hand", generator_version="1", params="", seed="none",
                    version=2))
            with self.assertRaises(ValueError):
                kt.check_meta(kt.TraceMeta(
                    area_x=10, area_y=10, config_sha256="ABC", devices=1, duration=2,
                    generator="hand", generator_version="1", params="", seed="none"))

            def rejected(meta, *row):
                writer = kt.TraceWriter(out, meta)
                try:
                    with self.assertRaises(ValueError):
                        writer.row(*row)
                finally:
                    with self.assertRaises(ValueError):
                        writer.close()  # the rejected row was not counted

            rejected(golden_meta(), 2, 0, 250, 550)        # out of canonical order
            rejected(golden_meta(), 1, 0, 250, 550, 150)   # reach_cm on a kvtrace 1 row
            rejected(golden_meta(), 1, 0, 1001, 550)       # outside the area
            rejected(golden_reach_meta(), 1, 0, 250, 550)  # reach_cm missing in kvtrace 2

            writer = kt.TraceWriter(out, golden_meta())
            writer.row(1, 0, 250, 550)
            with self.assertRaises(ValueError):
                writer.close()  # one row of two

    def test_empty_traces(self):
        for name in ("empty-n0-t0.kvt", "n0-t3.kvt", "n1-t0.kvt", "reach-empty.kvt"):
            meta, rows = kt.read(FORMATS / "valid" / name)
            self.assertEqual(0, len(rows), name)
        with self.assertRaises(kt.KvTraceError) as ctx:
            kt.parse_bytes(corpus("errors/e12-extra-row-zero-devices.kvt"))
        self.assertEqual(("E12", 12), (ctx.exception.code, ctx.exception.line))


class CliTest(unittest.TestCase):
    def run_cli(self, *args):
        return subprocess.run(
            [sys.executable, str(ROOT / "tools" / "kvtrace_io.py")] + list(args),
            cwd=str(ROOT), capture_output=True, text=True,
        )

    def test_check_rewrite_sha256(self):
        result = self.run_cli("check", str(FORMATS / "golden.kvt"))
        self.assertEqual(0, result.returncode)
        self.assertEqual("ok 218 bytes %s rows 2" % GOLDEN_SHA, result.stdout.strip())
        result = self.run_cli("sha256", str(FORMATS / "golden.kvt"))
        self.assertEqual(GOLDEN_SHA, result.stdout.strip())
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "out.kvt"
            result = self.run_cli("rewrite", str(FORMATS / "golden.kvt"), str(out))
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(corpus("golden.kvt"), out.read_bytes())
        result = self.run_cli("check", str(FORMATS / "errors" / "e13-reach-too-big.kvt"))
        self.assertEqual(2, result.returncode)
        self.assertTrue(result.stderr.startswith("kvtrace: E13 line 13: "), result.stderr)
        self.assertEqual("", result.stdout)


if __name__ == "__main__":
    unittest.main()
