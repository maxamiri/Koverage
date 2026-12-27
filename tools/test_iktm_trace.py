#!/usr/bin/env python3
"""Tests of the IKTM generator `tools/iktm_trace.py` (`spec/generators/iktm.md`;
the conformance rows of `spec/conformance.md` §3.2):

    TC-43  metadata of the IKTM trace: generator, generator_version 1.2, source (CPython + libc),
           rng xoshiro256starstar-1.0, pool_sha256, params, config_sha256 — exact
    TC-53  replay accuracy on the 10-trace fixture: each step length before quantisation equals
           the trace's v_t to 1e-9 (midpoint rule); after quantisation
           |step_cm - 100 v_t| <= 2*sqrt(2) cm
    TC-54  determinism (same pool, same seed, twice -> identical bytes); the reflection rate
           (printed, <= 0.5 %, the prior 0.137 %); a wrong poolSha256 token (exit 2,
           E_IKTM_POOL_SHA, no output file)

and the rules of the chapter: IKTM-1..IKTM-7 (trip chaining, two draws per trip start and none
per replay step, the BOS row, the last row replayed, the initial position drawn from the
device's stream), the pool validator (line number on every violation), the line validator, the
specular reflection, and empty traces (REQ-T-8).

Fixtures: `src/test/resources/iktm/` (synthetic, written by `make_fixtures.py`; the SHA-256 of
every file is in `SHA256SUMS` and checked by `FixturesTest`).

Run from the repository root:
    python3 -m unittest discover -s tools -p 'test_*.py'
"""

import hashlib
import math
import platform
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import iktm_trace as it
import kvtrace_io as kt
import prng

ROOT = Path(__file__).resolve().parent.parent
TOOLS = ROOT / "tools"
FIX = ROOT / "kotlin" / "src" / "test" / "resources" / "iktm"
POOL = FIX / "iktm_fixture_10.csv"
EXPECTED = FIX / "iktm_fixture_10_expected.csv"
POOL_REL = "src/test/resources/iktm/iktm_fixture_10.csv"
NOT_FIXTURES = {"SHA256SUMS", "README.md", "make_fixtures.py"}

# a small valid pool, for the unit tests (2 traces: T = 2 and T = 1)
SMALL_POOL = (
    "trace_id,step,v_mps,dtheta_rad,stop,target_duration_s\n"
    "0,0,0.000000,0.000000000,0,3\n"
    "0,1,3.500000,0.100000000,0,3\n"
    "0,2,4.000000,0.000000000,1,3\n"
    "1,0,0.000000,0.000000000,0,1\n"
    "1,1,2.000000,0.000000000,1,1\n"
)


def sha256(path):
    with open(path, "rb") as fh:
        return hashlib.sha256(fh.read()).hexdigest()


POOL_SHA = sha256(POOL)


def run_tool(*args):
    """Run tools/iktm_trace.py with [args] from the repository root."""
    return subprocess.run(
        [sys.executable, str(TOOLS / "iktm_trace.py")] + [str(a) for a in args],
        cwd=str(ROOT / "kotlin"), capture_output=True, text=True,
    )


def make_line(devices=5, width=5000, length=5000, duration=600, seed=42, pool=POOL_REL,
              pool_sha=None, model_params=None):
    """An IKTM generator line (13 fields) for the fixture pool."""
    if pool_sha is None:
        pool_sha = POOL_SHA
    if model_params is None:
        model_params = "poolFile=%s;poolSha256=%s" % (pool, pool_sha)
    return "%d,%d,%d,%d,50,IKTM,0,15,0,%s,-1,,%s" % (
        devices, width, length, duration, seed, model_params)


def expected_source():
    """The `source` metadata this image must write (iktm.md §6, prng.md REQ-P-9)."""
    python = "CPython-%d.%d.%d" % sys.version_info[:3]
    name, version = platform.libc_ver()
    return "%s+%s-%s" % (python, name, version)


def read_expected():
    """(trace_id, step) -> (x_m, y_m, heading_rad) from the expected-positions fixture."""
    out = {}
    text = EXPECTED.read_text(encoding="ascii").splitlines()
    if text[0] != "trace_id,step,x_m,y_m,heading_rad":
        raise AssertionError("unexpected expected-file header %r" % text[0])
    for line in text[1:]:
        tid, step, x, y, h = line.split(",")
        out[(int(tid), int(step))] = (float(x), float(y), float(h))
    return out


def read_pool_rows(path):
    """[(trace_id, step, v, dtheta, stop, target)] of a pool file (plain parse, no checks)."""
    rows = []
    for line in Path(path).read_text(encoding="ascii").splitlines()[1:]:
        tid, step, v, dtheta, stop, target = line.split(",")
        rows.append((int(tid), int(step), float(v), float(dtheta), int(stop), int(target)))
    return rows


def write_pool(tmp_dir, text, name="pool.csv"):
    path = Path(tmp_dir) / name
    path.write_text(text, encoding="ascii", newline="")
    return path


class FixturesTest(unittest.TestCase):
    """The fixtures are synthetic, their SHA-256 are recorded (task acceptance)."""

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
        self.assertEqual(2, len(listed))
        self.assertEqual(POOL_SHA, listed["iktm_fixture_10.csv"])
        print("fixtures: 2 files, SHA256SUMS matches; pool sha256 %s" % POOL_SHA)

    def test_pool_shape(self):
        lines = POOL.read_text(encoding="ascii").splitlines()
        self.assertEqual("trace_id,step,v_mps,dtheta_rad,stop,target_duration_s", lines[0])
        rows = read_pool_rows(POOL)
        self.assertEqual(902, len(rows))
        self.assertEqual(list(range(10)), sorted({r[0] for r in rows}))
        pool = it.load_pool(POOL)
        self.assertEqual(10, pool.size)
        self.assertEqual([2, 12, 35, 60, 78, 90, 105, 130, 160, 220],
                         [t.steps - 1 for t in pool.traces])
        for trace in pool.traces:
            self.assertEqual(0.0, trace.v[0])
            self.assertEqual(0.0, trace.dtheta[0])
            self.assertEqual(0, trace.stop[0])
            self.assertEqual(1, trace.stop[-1])
            self.assertEqual(0, sum(trace.stop[:-1]))
            self.assertGreaterEqual(trace.target_duration, trace.steps - 1)
            for v in trace.v:
                self.assertTrue(0.0 <= v <= 13.9)
            for d in trace.dtheta:
                self.assertTrue(-math.pi < d <= math.pi)
        early = [t.target_duration - (t.steps - 1) for t in pool.traces]
        self.assertEqual([0, 0, 7, 0, 0, 12, 0, 0, 20, 0], early)
        print("fixtures: 10 traces, 902 rows, T = %s, early-stop offsets %s"
              % ([t.steps - 1 for t in pool.traces], early))

    def test_expected_positions_shape(self):
        expected = read_expected()
        self.assertEqual(902, len(expected))
        self.assertEqual((0.0, 0.0, 0.0), expected[(0, 0)])
        print("fixtures: expected positions 902 rows (origin (0,0), heading 0)")


class MetadataTest(unittest.TestCase):
    """TC-43: the metadata of the IKTM trace, exact."""

    def test_tc43_metadata_fields(self):
        line = make_line(devices=3, duration=25, seed=42)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "meta.kvt"
            result = run_tool("--line", line, "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(
                "wrote %s rows=75 config_sha256=%s\n" % (out, kt.config_sha256(line)),
                result.stdout)
            meta, rows = kt.read(out)
            self.assertEqual("IKTM", meta.generator)
            self.assertEqual("1.2", meta.generator_version)
            self.assertEqual("xoshiro256starstar-1.0", meta.rng)
            self.assertEqual(expected_source(), meta.source)
            self.assertEqual(POOL_SHA, meta.pool_sha256)
            self.assertEqual("42", meta.seed)
            self.assertEqual((5000, 5000, 3, 25), (meta.area_x, meta.area_y, meta.devices,
                                                   meta.duration))
            self.assertEqual("maxSpeed=15;minSpeed=0;poolFile=%s;poolSha256=%s;waitTime=0"
                             % (POOL_REL, POOL_SHA), meta.params)
            self.assertEqual(kt.params_string(line), meta.params)
            self.assertEqual(kt.config_sha256(line), meta.config_sha256)
            self.assertEqual(75, len(rows))
            text = out.read_text(encoding="ascii").split("\n")
            self.assertEqual("kvtrace 1", text[0])
            self.assertEqual([
                "area=5000x5000",
                "config_sha256=%s" % kt.config_sha256(line),
                "devices=3",
                "dt=1",
                "duration=25",
                "generator=IKTM",
                "generator_version=1.2",
                "params=maxSpeed=15;minSpeed=0;poolFile=%s;poolSha256=%s;waitTime=0"
                % (POOL_REL, POOL_SHA),
                "pool_sha256=%s" % POOL_SHA,
                "rng=xoshiro256starstar-1.0",
                "seed=42",
                "source=%s" % expected_source(),
                "t,id,x_cm,y_cm",
            ], text[1:14])
            print("TC-43: generator=IKTM 1.2, rng=xoshiro256starstar-1.0, "
                  "source=%s, pool_sha256=%s…, params/config_sha256 exact"
                  % (meta.source, POOL_SHA[:12]))

    def test_negative_seed_is_written_decimal(self):
        line = make_line(devices=1, duration=2, seed=-12345)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "neg.kvt"
            result = run_tool("--line", line, "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            meta, _rows = kt.read(out)
            self.assertEqual("-12345", meta.seed)
            print("metadata: seed=-12345 written (REQ-T-4 seed grammar)")


class ReplayAccuracyTest(unittest.TestCase):
    """TC-53: the midpoint rule, before and after quantisation; IKTM-4, IKTM-7."""

    def test_tc53_step_length_before_quantisation(self):
        line = make_line(devices=1, width=1000000, length=1000000, duration=300, seed=42)
        cfg = it.parse_line(line)
        pool = it.load_pool(POOL)
        rep = it.Replayer(cfg, pool)
        dev = rep.devices[0]
        prev = {d.id: (d.x, d.y, d.heading) for d in rep.devices}
        checked = 0
        for _t in range(300):
            for step in rep.advance():
                px, py, ptheta = prev[step.id]
                length = math.hypot(step.x - px, step.y - py)
                trace = pool.traces[step.trace_index]
                v = trace.v[step.row_index]
                dtheta = trace.dtheta[step.row_index]
                self.assertAlmostEqual(v, length, delta=1e-9,
                                       msg="t=%d id=%d row %d" % (_t + 1, step.id,
                                                                  step.row_index))
                if step.row_index == 0:
                    self.assertEqual(0.0, length)        # the BOS row: zero displacement
                    self.assertEqual(0.0, dtheta)
                    self.assertEqual(dev.heading0, rep.devices[step.id].heading)
                else:
                    checked += 1
                    self.assertAlmostEqual(ptheta + dtheta, rep.devices[step.id].heading,
                                           delta=1e-12)
                prev[step.id] = (step.x, step.y, rep.devices[step.id].heading)
        self.assertEqual(0, rep.reflected_steps)
        self.assertGreater(checked, 250)
        self.assertGreaterEqual(rep.trip_starts, 2)
        print("TC-53: %d moving steps, |step length - v_t| <= 1e-9 (1 device, 300 steps, "
              "area 10^6 x 10^6, no reflection; %d trips)" % (checked, rep.trip_starts))

    def test_tc53_step_length_after_quantisation(self):
        line = make_line(devices=2, width=1000000, length=1000000, duration=200, seed=42)
        cfg = it.parse_line(line)
        pool = it.load_pool(POOL)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "q.kvt"
            result = run_tool("--line", line, "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            _meta, rows = kt.read(out)
        by_key = {(row.t, row.id): (row.x_cm, row.y_cm) for row in rows}
        self.assertEqual(400, len(rows))
        rep = it.Replayer(cfg, pool)
        prev_cm = {d.id: (kt.to_cm(d.x), kt.to_cm(d.y)) for d in rep.devices}
        worst_before = 0.0
        worst_step = None
        moving = 0
        for t in range(1, 201):
            for step in rep.advance():
                x_cm, y_cm = by_key[(t, step.id)]
                px, py = prev_cm[step.id]
                step_cm = math.hypot(x_cm - px, y_cm - py)
                v = pool.traces[step.trace_index].v[step.row_index]
                error = abs(step_cm - 100.0 * v)
                if error > worst_before:
                    worst_before, worst_step = error, (t, step.id, step.row_index)
                if step.row_index == 0:
                    self.assertEqual(0.0, step_cm)
                else:
                    moving += 1
                self.assertLessEqual(error, 2.0 * math.sqrt(2.0) + 1e-9,
                                     msg="t=%d id=%d row %d: step_cm=%r, 100 v=%r"
                                     % (t, step.id, step.row_index, step_cm, 100.0 * v))
                prev_cm[step.id] = (x_cm, y_cm)
        self.assertGreater(moving, 300)
        # TC-53 holds on steps that do not cross a wall; this run has no reflection.
        self.assertEqual(0, rep.reflected_steps)
        print("TC-53: %d moving steps after quantisation, worst |step_cm - 100 v_t| = %.4f cm "
              "(bound 2*sqrt(2) = %.4f cm) at %s"
              % (moving, worst_before, 2.0 * math.sqrt(2.0), worst_step))

    def test_tc53_expected_positions_reference_integration(self):
        """The replay equals origin + R(heading0)·(M1 relative positions) of each drawn trace."""
        line = make_line(devices=1, width=1000000, length=1000000, duration=400, seed=42)
        cfg = it.parse_line(line)
        pool = it.load_pool(POOL)
        expected = read_expected()
        rep = it.Replayer(cfg, pool)
        dev = rep.devices[0]
        origin = (dev.x, dev.y)
        heading0 = 0.0
        trace_index = 0
        trips = 0
        for t in range(1, 401):
            before = (dev.x, dev.y)
            started = dev.trips_started
            step = rep.advance()[0]
            if dev.trips_started != started:
                origin, heading0, trace_index = before, dev.heading0, dev.trace_index
                trips += 1
                self.assertEqual(0, step.row_index)
                self.assertEqual(before[0], dev.x)    # the BOS row does not move the device
                self.assertEqual(before[1], dev.y)
            ex, ey, eheading = expected[(trace_index, step.row_index)]
            c, s = math.cos(heading0), math.sin(heading0)
            self.assertAlmostEqual(origin[0] + c * ex - s * ey, dev.x, delta=1e-6,
                                   msg="t=%d row %d" % (t, step.row_index))
            self.assertAlmostEqual(origin[1] + s * ex + c * ey, dev.y, delta=1e-6,
                                   msg="t=%d row %d" % (t, step.row_index))
            self.assertAlmostEqual(heading0 + eheading, dev.heading, delta=1e-9,
                                   msg="t=%d row %d" % (t, step.row_index))
        self.assertEqual(0, rep.reflected_steps)
        self.assertGreaterEqual(trips, 3)
        print("TC-53: %d trips, 400 steps: replay = origin + R(heading0)·expected(M1) to 1e-6 m, "
              "heading to 1e-9 rad" % trips)


class ChainingTest(unittest.TestCase):
    """IKTM-1, IKTM-3, IKTM-5: BOS rows, trip length T+1, chaining at the current position."""

    def test_trip_length_and_continuity(self):
        cfg = it.parse_line(make_line(devices=1, width=1000000, length=1000000, duration=60,
                                      seed=7))
        pool = it.parse_pool(SMALL_POOL)
        rep = it.Replayer(cfg, pool)
        dev = rep.devices[0]
        trip = None
        trips = []                      # (trace_index, length in steps, origin, end)
        for _t in range(1, 61):
            before = (dev.x, dev.y)
            started = dev.trips_started
            step = rep.advance()[0]
            if dev.trips_started != started:
                if trip is not None:
                    self.assertIsNotNone(trip[3])
                    self.assertEqual(trip[3], before)   # new origin = where the last trip ended
                    trips.append((trip[0], trip[1], trip[2], trip[3]))
                trip = [dev.trace_index, 0, before, None]
            trip[1] += 1
            if step.row_index == pool.traces[step.trace_index].steps - 1:
                trip[3] = (dev.x, dev.y)                 # after the last (stop = 1) row
            if step.row_index == 0:
                self.assertEqual(before[0], dev.x)    # BOS row: zero displacement
                self.assertEqual(before[1], dev.y)
        trips.append((trip[0], trip[1], trip[2], trip[3]))
        for index, length, _origin, _end in trips[:-1]:
            self.assertEqual(pool.traces[index].steps, length)
        self.assertGreaterEqual(len(trips), 5)
        print("chaining: %d trips in 60 steps of the 2-trace pool (T+1 = %s), BOS rows zero "
              "displacement, origins continuous"
              % (len(trips), [pool.traces[i].steps for i, _l, _o, _e in trips[:-1]]))
        # the 10-trace fixture: about 1 + 600/E[D+1] = 1 + 600/90.2 = 7.65 trips per sink
        cfg10 = it.parse_line(make_line(devices=5, duration=600, seed=42))
        rep10 = it.Replayer(cfg10, it.load_pool(POOL))
        for _t in range(600):
            rep10.advance()
        per_sink = rep10.trip_starts / 5.0
        self.assertTrue(5.0 <= per_sink <= 10.0, per_sink)
        print("chaining: fixture pool, 5 sinks x 600 s: %.2f trips started per sink "
              "(E[D+1] of the fixture = 90.2 s, 1 + 600/90.2 = 7.65)" % per_sink)

    def test_no_dwell_beyond_the_bos_row(self):
        """After the last row (stop = 1) the next move starts a new trip (no extra rest step)."""
        cfg = it.parse_line(make_line(devices=1, width=1000000, length=1000000, duration=12,
                                      seed=11))
        pool = it.parse_pool(SMALL_POOL)
        rep = it.Replayer(cfg, pool)
        dev = rep.devices[0]
        split = []
        drawn = []
        for _t in range(12):
            started = dev.trips_started
            step = rep.advance()[0]
            if dev.trips_started != started:
                split.append([])
                drawn.append(step.trace_index)
            split[-1].append(step.row_index)
        for k, trace_index in enumerate(drawn):
            self.assertEqual(list(range(len(split[k]))), split[k])
            if k < len(drawn) - 1:
                self.assertEqual(pool.traces[trace_index].steps, len(split[k]))
        print("no dwell: each trip replays rows 0..T back to back (%s)"
              % [len(s) for s in split])


class StreamTest(unittest.TestCase):
    """IKTM-2 and IKTM-7: the draws of the device stream, in order and in count."""

    def test_iktm7_initial_position_is_the_first_two_draws(self):
        cfg = it.parse_line(make_line(devices=3, width=1000, length=2000, duration=1, seed=42))
        pool = it.load_pool(POOL)
        rep = it.Replayer(cfg, pool)
        for k, dev in enumerate(rep.devices):
            stream = prng.seed(42, k)
            u1 = stream.uniform01()
            u2 = stream.uniform01()
            self.assertEqual(1000 * u1, dev.x)
            self.assertEqual(2000 * u2, dev.y)
            self.assertEqual(k, dev.id)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "pos.kvt"
            result = run_tool("--line", make_line(devices=3, width=1000, length=2000,
                                                  duration=1, seed=42), "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            _meta, rows = kt.read(out)
        for row in rows:
            dev = rep.devices[row.id]
            self.assertEqual(kt.to_cm(dev.x), row.x_cm)
            self.assertEqual(kt.to_cm(dev.y), row.y_cm)
        print("IKTM-7: initial position of device k = (W·u1, L·u2) of stream seed(42, k); "
              "row t=1 is that position (row 0 does not move)")

    def test_iktm2_two_draws_per_trip_start_and_none_per_step(self):
        cfg = it.parse_line(make_line(devices=1, width=1000, length=1000, duration=6, seed=5))
        pool = it.parse_pool(SMALL_POOL)
        rep = it.Replayer(cfg, pool)
        dev = rep.devices[0]
        stream = prng.seed(5, 0)
        u1 = stream.uniform01()                    # initial position
        u2 = stream.uniform01()
        self.assertEqual(stream.words(), dev.stream.words())

        # trip 1: draws 3 and 4 (index, heading), then 2 draws per further trip start
        pool_size = pool.size
        draws_used = 2
        trip_index = 0
        for t in range(1, 7):
            started = dev.trips_started
            step = rep.advance()[0]
            if dev.trips_started != started:
                trip_index += 1
                # the two draws of this trip start: the next two of the reference stream
                reference = prng.seed(5, 0)
                values = [reference.uniform01() for _ in range(draws_used + 2)]
                self.assertEqual(math.floor(values[draws_used] * pool_size), step.trace_index)
                self.assertEqual(it.TWO_PI * values[draws_used + 1], dev.heading0)
                draws_used += 2
                self.assertEqual(reference.words(), dev.stream.words())
            else:
                # no draw was made by a replay step: the stream state is unchanged
                reference = prng.seed(5, 0)
                for _ in range(draws_used):
                    reference.uniform01()
                self.assertEqual(reference.words(), dev.stream.words())
        self.assertGreaterEqual(trip_index, 2)
        self.assertEqual(2 + 2 * trip_index, draws_used)
        print("IKTM-2: %d trip starts, %d uniform01 draws = 2 (position) + 2 per trip start, "
              "0 per replay step" % (trip_index, draws_used))


class DeterminismTest(unittest.TestCase):
    """TC-54: same pool, same seed, twice -> identical bytes."""

    def test_tc54_determinism(self):
        line = make_line(devices=5, duration=600, seed=42)
        with tempfile.TemporaryDirectory() as tmp:
            first = Path(tmp) / "one.kvt"
            second = Path(tmp) / "two.kvt"
            r1 = run_tool("--line", line, "--out", first)
            r2 = run_tool("--line", line, "--out", second)
            self.assertEqual(0, r1.returncode, r1.stderr)
            self.assertEqual(0, r2.returncode, r2.stderr)
            self.assertEqual(first.read_bytes(), second.read_bytes())
            digest = sha256(first)
            print("TC-54: 5 devices x 600 steps, seed 42: identical bytes, sha256 %s" % digest)
            other = Path(tmp) / "seed43.kvt"
            r3 = run_tool("--line", make_line(devices=5, duration=600, seed=43), "--out", other)
            self.assertEqual(0, r3.returncode, r3.stderr)
            self.assertNotEqual(digest, sha256(other))


class ReflectionRateTest(unittest.TestCase):
    """TC-54: the reflection rate over a run, printed and <= 0.5 % (prior 0.137 %)."""

    def test_small_area_keeps_positions_in_the_box(self):
        """A tiny area (7 x 5 m): the fold keeps every position inside and the steps are v_t."""
        cfg = it.parse_line(make_line(devices=3, width=7, length=5, duration=500, seed=1234))
        pool = it.load_pool(POOL)
        rep = it.Replayer(cfg, pool)
        prev = {d.id: (d.x, d.y) for d in rep.devices}
        for _t in range(500):
            for step in rep.advance():
                self.assertTrue(0.0 <= step.x <= 7.0, step)
                self.assertTrue(0.0 <= step.y <= 5.0, step)
                px, py = prev[step.id]
                length = math.hypot(step.x - px, step.y - py)
                v = pool.traces[step.trace_index].v[step.row_index]
                if step.kx == 0 and step.ky == 0:
                    # the step did not cross a wall: its length is v_t
                    self.assertAlmostEqual(v, length, delta=1e-9,
                                           msg="t=%d id=%d" % (_t + 1, step.id))
                prev[step.id] = (step.x, step.y)
        self.assertGreater(rep.reflected_steps, 500)
        print("small area 7x5: 1500 device-steps, every position in the box, %d reflected steps "
              "(fold with k up to 3)" % rep.reflected_steps)

    def test_tc54_reflection_rate(self):
        pool = it.load_pool(POOL)
        seeds = [42 + 10 * i for i in range(20)]
        devices, duration = 5, 600
        reflected = 0
        steps = 0
        trips = 0
        for seed in seeds:
            cfg = it.parse_line(make_line(devices=devices, duration=duration, seed=seed))
            rep = it.Replayer(cfg, pool)
            for _t in range(duration):
                rep.advance()
            reflected += rep.reflected_steps
            steps += devices * duration
            trips += rep.trip_starts
        rate = reflected / float(steps)
        print("TC-54: reflection rate %d/%d = %.4f %% (threshold 0.5 %% = 300/60000, prior "
              "0.137 %%; %d trips, %.2f per sink)"
              % (reflected, steps, 100.0 * rate, trips, trips / (len(seeds) * devices)))
        self.assertLessEqual(rate, 0.005)
        self.assertGreater(rate, 0.0)
        self.assertEqual(60_000, steps)


class PoolShaTest(unittest.TestCase):
    """TC-54: a wrong poolSha256 token -> exit 2, E_IKTM_POOL_SHA, no output file."""

    def test_tc54_wrong_pool_sha256(self):
        wrong = ("0" if POOL_SHA[0] != "0" else "1") + POOL_SHA[1:]
        line = make_line(devices=2, duration=10, pool_sha=wrong)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "nosha.kvt"
            result = run_tool("--line", line, "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("E_IKTM_POOL_SHA", result.stderr)
            self.assertFalse(out.exists())
            self.assertFalse((Path(tmp) / "nosha.kvt.part").exists())
            print("TC-54: wrong poolSha256 -> exit 2, %s, no output file"
                  % result.stderr.strip().splitlines()[0][:110])

    def test_generate_raises_with_the_code(self):
        cfg_line = make_line(pool_sha="0" * 64)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            with self.assertRaises(it.IktmError) as caught:
                it.generate(cfg_line, out, str(POOL))
            self.assertEqual("E_IKTM_POOL_SHA", caught.exception.code)
            self.assertFalse(out.exists())

    def test_pool_override_still_checks_the_hash(self):
        with tempfile.TemporaryDirectory() as tmp:
            copy = Path(tmp) / "copy.csv"
            copy.write_bytes(POOL.read_bytes())
            line = make_line(devices=1, duration=5, seed=3, pool_sha="0" * 64)
            result = run_tool("--line", line, "--out", Path(tmp) / "y.kvt", "--pool", copy)
            self.assertEqual(2, result.returncode)
            self.assertIn("E_IKTM_POOL_SHA", result.stderr)

    def test_pool_override_reads_the_given_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            copy = Path(tmp) / "copy.csv"
            copy.write_bytes(POOL.read_bytes())
            line = make_line(devices=2, duration=40, seed=3)
            first = Path(tmp) / "direct.kvt"
            second = Path(tmp) / "override.kvt"
            r1 = run_tool("--line", line, "--out", first)
            r2 = run_tool("--line", line, "--out", second, "--pool", copy)
            self.assertEqual(0, r1.returncode, r1.stderr)
            self.assertEqual(0, r2.returncode, r2.stderr)
            self.assertEqual(first.read_bytes(), second.read_bytes())
            print("--pool: a copy of the pool (same bytes, same sha256) gives identical bytes")


class FoldTest(unittest.TestCase):
    """Specular reflection (iktm.md §4): the fold, k, and the heading."""

    def test_fold_position(self):
        cases = [
            (0.0, 5.0, 0.0, 0),
            (5.0, 5.0, 5.0, 0),
            (-1.0, 5.0, 1.0, 1),
            (6.0, 5.0, 4.0, 1),
            (11.0, 5.0, 1.0, 2),
            (18.9, 5.0, 1.1, 3),
            (9.999, 5.0, 0.001, 1),
            (-6.0, 5.0, 4.0, 2),
        ]
        for u, side, folded, k in cases:
            got, crossings = it.fold_position(u, side)
            self.assertAlmostEqual(folded, got, places=9, msg="u=%r side=%r" % (u, side))
            self.assertEqual(k, crossings, msg="u=%r side=%r" % (u, side))
        print("fold: 8 vectors of fold_position (x, k) exact")

    def test_reflect_heading(self):
        x, y, theta, kx, ky = it.reflect(6.0, 2.0, 0.0, 5.0, 5.0)
        self.assertAlmostEqual(4.0, x)
        self.assertAlmostEqual(2.0, y)
        self.assertAlmostEqual(math.pi, theta)
        self.assertEqual((1, 0), (kx, ky))
        x, y, theta, kx, ky = it.reflect(-1.0, 2.0, 0.5, 5.0, 5.0)
        self.assertAlmostEqual(1.0, x)
        self.assertAlmostEqual(math.pi - 0.5, theta)
        x, y, theta, kx, ky = it.reflect(2.0, 6.0, 0.5, 5.0, 5.0)
        self.assertAlmostEqual(4.0, y)
        self.assertAlmostEqual(-0.5, theta)
        # a corner: both axes fold, the x reflection first, then the y reflection
        x, y, theta, kx, ky = it.reflect(6.0, 6.0, 0.25, 5.0, 5.0)
        self.assertAlmostEqual(4.0, x)
        self.assertAlmostEqual(4.0, y)
        self.assertAlmostEqual((0.25 - math.pi), theta)
        self.assertEqual((1, 1), (kx, ky))
        # no crossing: the position and the heading are unchanged
        x, y, theta, kx, ky = it.reflect(2.5, 2.5, 1.25, 5.0, 5.0)
        self.assertEqual((2.5, 2.5, 1.25, 0, 0), (x, y, theta, kx, ky))
        print("reflect: heading pi-theta (x wall), -theta (y wall), corner both in sequence")


class PoolValidationTest(unittest.TestCase):
    """iktm.md §2: the loader validates the pool and rejects a violation with the line number."""

    def assertPoolRejected(self, text, line, needle=""):
        with self.assertRaises(it.IktmError) as caught:
            it.parse_pool(text)
        message = caught.exception.message
        self.assertIn("line %d" % line, message)
        if needle:
            self.assertIn(needle, message)
        return message

    def test_valid_small_pool(self):
        pool = it.parse_pool(SMALL_POOL)
        self.assertEqual(2, pool.size)
        self.assertEqual([3, 2], [t.steps for t in pool.traces])
        self.assertEqual((3.5, 4.0), pool.traces[0].v[1:])
        self.assertEqual((0.1, 0.0), pool.traces[0].dtheta[1:])
        self.assertEqual((0, 1), pool.traces[0].stop[1:])
        self.assertEqual(3, pool.traces[0].target_duration)

    def test_header_must_be_exact(self):
        text = SMALL_POOL.replace("dtheta_rad", "dtheta")
        self.assertPoolRejected(text, 1, "header")
        self.assertEqual(2, it.parse_pool(SMALL_POOL.strip()).size)  # no final newline: accepted
        self.assertPoolRejected(SMALL_POOL + "\n", 7, "6 comma-separated fields")  # blank line
        self.assertPoolRejected("", 1, "empty")

    def test_field_count_and_decimals(self):
        lines = SMALL_POOL.splitlines()
        lines[2] = lines[2][:-2]                                    # drop target_duration_s
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "6 comma-separated fields")
        lines = SMALL_POOL.splitlines()
        lines[2] = lines[2].replace("3.500000", "3.50")
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "v_mps")
        lines = SMALL_POOL.splitlines()
        lines[2] = lines[2].replace("0.100000000", "0.10000000")
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "dtheta_rad")
        lines = SMALL_POOL.splitlines()
        lines[2] = lines[2].replace(",0,3", ",2,3")                 # stop = 2
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "stop")

    def test_step_and_trace_id_rules(self):
        lines = SMALL_POOL.splitlines()
        lines[2] = "0,2,3.500000,0.100000000,0,3"                   # step 1 missing
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "step")
        lines = SMALL_POOL.splitlines()
        lines[4] = "2,0,0.000000,0.000000000,0,1"                   # trace_id 1 missing
        lines[5] = "2,1,2.000000,0.000000000,1,1"
        self.assertPoolRejected("\n".join(lines) + "\n", 5, "trace_id")
        lines = SMALL_POOL.splitlines()
        lines[2], lines[3] = lines[3], lines[2]                     # rows out of order
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "step")

    def test_row0_and_stop_rules(self):
        lines = SMALL_POOL.splitlines()
        lines[1] = "0,0,0.500000,0.000000000,0,3"                   # row 0 with v != 0
        self.assertPoolRejected("\n".join(lines) + "\n", 2, "row 0")
        lines = SMALL_POOL.splitlines()
        lines[1] = "0,0,0.000000,0.000000000,1,3"                   # row 0 with stop = 1
        self.assertPoolRejected("\n".join(lines) + "\n", 2, "row 0")
        lines = SMALL_POOL.splitlines()
        lines[2] = "0,1,3.500000,0.100000000,1,3"                   # stop = 1 mid-trace
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "stop = 1")
        lines = SMALL_POOL.splitlines()
        lines[3] = "0,2,4.000000,0.000000000,0,3"                   # last row stop = 0
        self.assertPoolRejected("\n".join(lines) + "\n", 4, "stop = 0")

    def test_v_and_dtheta_ranges(self):
        lines = SMALL_POOL.splitlines()
        lines[2] = "0,1,14.000000,0.100000000,0,3"
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "v_mps")
        lines = SMALL_POOL.splitlines()
        lines[2] = "0,1,-1.000000,0.100000000,0,3"
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "v_mps")
        lines = SMALL_POOL.splitlines()
        lines[2] = "0,1,3.500000,4.000000000,0,3"
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "dtheta_rad")
        lines = SMALL_POOL.splitlines()
        lines[2] = "0,1,3.500000,-3.141592654,0,3"                 # below -pi? no: -3.141592654 < -pi
        self.assertPoolRejected("\n".join(lines) + "\n", 3, "dtheta_rad")

    def test_target_duration_rules(self):
        lines = SMALL_POOL.splitlines()
        lines[3] = "0,2,4.000000,0.000000000,1,4"                   # differs from earlier rows
        self.assertPoolRejected("\n".join(lines) + "\n", 4, "target_duration_s")
        lines = SMALL_POOL.splitlines()
        lines[1] = "0,0,0.000000,0.000000000,0,1"
        lines[2] = "0,1,3.500000,0.100000000,0,1"
        lines[3] = "0,2,4.000000,0.000000000,1,1"                   # target 1 < last step 2
        self.assertPoolRejected("\n".join(lines) + "\n", 4, "target_duration_s")

    def test_pool_file_rules(self):
        self.assertPoolRejected("\ufeff" + SMALL_POOL, 1, "byte-order mark")
        self.assertPoolRejected(SMALL_POOL.replace("trace_id,step", "trace_id,step_x"), 1,
                                "header")
        text = SMALL_POOL.replace("1,1,2.000000,", "1,1,2.00000,")
        self.assertPoolRejected(text, 6, "v_mps")

    def test_through_the_tool(self):
        """A malformed pool gives exit 2, the line number in stderr and no output file."""
        lines = SMALL_POOL.splitlines()
        lines[2] = "0,1,14.000000,0.100000000,0,3"
        text = "\n".join(lines) + "\n"
        with tempfile.TemporaryDirectory() as tmp:
            pool = write_pool(tmp, text)
            sha = sha256(pool)
            out = Path(tmp) / "bad.kvt"
            line = make_line(devices=1, duration=5, pool=str(pool), pool_sha=sha)
            result = run_tool("--line", line, "--out", out)
            self.assertEqual(2, result.returncode)
            self.assertIn("line 3", result.stderr)
            self.assertIn("E_IKTM_POOL", result.stderr)
            self.assertFalse(out.exists())
            print("pool validation: exit 2, %s" % result.stderr.strip()[:110])


class LineValidationTest(unittest.TestCase):
    """The generator line: mobility, modelParams, seed, field count."""

    def assertLineRejected(self, line, needle=""):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "x.kvt"
            result = run_tool("--line", line, "--out", out)
            self.assertEqual(2, result.returncode, result.stdout)
            if needle:
                self.assertIn(needle, result.stderr)
            self.assertFalse(out.exists())
            return result.stderr

    def test_bad_lines(self):
        self.assertLineRejected(make_line().replace(",IKTM,", ",GaussMarkov,"), "mobility")
        self.assertLineRejected(",".join(make_line().split(",")[:12]), "modelParams")
        self.assertLineRejected(make_line(model_params="poolFile=%s" % POOL_REL), "poolSha256")
        self.assertLineRejected(make_line(model_params="poolSha256=%s" % POOL_SHA), "poolFile")
        self.assertLineRejected(make_line(model_params="poolFile=%s;poolSha256=%s;alpha=0.5"
                                          % (POOL_REL, POOL_SHA)), "unknown modelParams key")
        self.assertLineRejected(make_line(pool_sha="zz" * 32), "poolSha256")
        self.assertLineRejected(make_line(seed="none"), "seed")
        self.assertLineRejected(",".join(make_line().split(",")[:11]), "12 or 13")
        self.assertLineRejected(make_line() + ",extra", "12 or 13")
        self.assertLineRejected(make_line(duration=0).replace(",0,50,IKTM", ",x,50,IKTM"),
                                "duration")
        print("line validation: 10 bad lines rejected with exit 2 and no output file")

    def test_unknown_key_before_the_pool_is_read(self):
        """The line is validated before the pool file is opened (no poolFile is read)."""
        line = make_line(devices=1, duration=1, seed=2,
                         model_params="poolFile=/nonexistent/pool.csv;poolSha256=%s" % POOL_SHA)
        stderr = self.assertLineRejected(line.replace("poolFile=", "poolfil="), "unknown")
        self.assertNotIn("cannot read the pool", stderr)


class EmptyTraceTest(unittest.TestCase):
    """REQ-T-8: devices = 0 or duration = 0 gives an empty data block."""

    def test_devices_zero(self):
        line = make_line(devices=0, duration=10)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "empty.kvt"
            result = run_tool("--line", line, "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertIn("rows=0", result.stdout)
            meta, rows = kt.read(out)
            self.assertEqual(0, meta.devices)
            self.assertEqual([], rows)

    def test_duration_zero(self):
        line = make_line(devices=2, duration=0)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "empty2.kvt"
            result = run_tool("--line", line, "--out", out)
            self.assertEqual(0, result.returncode, result.stderr)
            meta, rows = kt.read(out)
            self.assertEqual(0, meta.duration)
            self.assertEqual([], rows)
            print("REQ-T-8: devices=0 and duration=0 traces are valid and empty")


class SingleTracePoolTest(unittest.TestCase):
    """A pool of one trace: the index is always 0 and the trip is that trace, replayed."""
    def test_one_trace_pool(self):
        text = ("trace_id,step,v_mps,dtheta_rad,stop,target_duration_s\n"
                "0,0,0.000000,0.000000000,0,1\n"
                "0,1,10.000000,0.000000000,1,1\n")
        with tempfile.TemporaryDirectory() as tmp:
            pool = write_pool(tmp, text)
            line = make_line(devices=1, width=1000000, length=1000000, duration=4, seed=9,
                             pool=str(pool), pool_sha=sha256(pool))
            cfg = it.parse_line(line)
            rep = it.Replayer(cfg, it.load_pool(pool))
            dev = rep.devices[0]
            headings = []
            for _t in range(4):
                rep.advance()
                headings.append(dev.heading0)
            # trips of 2 steps: t=1,2 one trip; t=3,4 another; heading redrawn per trip
            self.assertEqual(2, rep.trip_starts)
            self.assertEqual(0, rep.reflected_steps)
            self.assertNotEqual(headings[0], headings[2])
            print("pool of one trace: 4 steps -> 2 trips (T+1 = 2), heading redrawn per trip")


if __name__ == "__main__":
    unittest.main()
