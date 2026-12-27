#!/usr/bin/env python3
"""The `IKTM` generator of `spec/generators/iktm.md`: replay a trace pool as a
`kvtrace 1` trace.

IKTM (Amiri & Eyers 2026, arXiv:2609.22173) emits, at 1 Hz, a speed and a heading change and
no position (paper p. 10). This script therefore *replays* a finite pool of sequences into the
area: the pool is generated outside the repository and is treated as "the IKTM
generator". The pool CSV (`iktm.md` §2):

    trace_id,step,v_mps,dtheta_rad,stop,target_duration_s

Command line

    tools/iktm_trace.py --line '<12- or 13-field generator line, mobility=IKTM>' --out <path>
                        [--pool <path>]

    The line is the `simulation_configs.csv` grammar (trace-format.md REQ-T-10); its
    13th column `modelParams` MUST carry `poolFile=<path>` and `poolSha256=<64 hex>` (iktm.md
    §2). `--pool` is optional: it overrides the *location* that
    is read, and the bytes read must still hash to the line's `poolSha256`; `params` always
    records the line's `poolFile` token.

Rules (iktm.md §4, §5)
    * device k draws only from the stream `seed(seed64, k)` (prng.md REQ-P-1, REQ-P-2);
    * per device: the initial position, `x = W·u1`, `y = L·u2` (two successive `uniform01`
      draws, IKTM-7);
    * `move(car)`: if there is no trace or `step >= rows`, start a trip (IKTM-1): draw
      `u1`, `idx = floor(u1·pool.size)`, then `u2`, `heading0 = 6.283185307179586·u2` (IKTM-2:
      exactly two draws, in this order; no draw per replay step); replay row `step`:
      row 0 is the BOS/rest token (zero displacement, IKTM-3), row `step >= 1` moves `v`
      metres at the midpoint heading `theta_prev + dtheta/2` and then `theta <- theta_prev +
      dtheta` (IKTM-4); the last row (`stop = 1`) is replayed like any moving row and the next
      move starts a new trip at the current position (IKTM-5): a trip occupies `T + 1` steps;
    * the boundary is specular reflection (`iktm.md` §4): per axis, fold the coordinate into
      `[0, S]` and turn the heading by `pi - theta` (x wall) or `-theta` (y wall) when the
      number of wall crossings is odd; both axes are folded in sequence; `cos`/`sin` are
      Python's `math.cos`/`math.sin` (prng.md REQ-P-9).

Metadata (iktm.md §6): `generator = IKTM`, `generator_version = 1.2`, `pool_sha256` = the
SHA-256 of the pool file, `rng = xoshiro256starstar-1.0`, `seed` = the line's column 10,
`source = CPython-<major.minor.micro>+<libc>-<version>` (the Python and C-library versions of
this image, REQ-P-9), `params` = the line's `params` string (REQ-T-5; it contains `poolFile`
and `poolSha256`), `config_sha256` per REQ-T-11. The positions are integrated in double and
quantised with `kvtrace_io.to_cm` only when a row is written (REQ-T-9).

Errors: exit 2, one stderr line `iktm_trace: [CODE: ]message`, no output file.
    E_IKTM_POOL_SHA   the pool file's SHA-256 is not the line's `poolSha256` (iktm.md §2)
    E_IKTM_POOL       a pool rule of iktm.md §2 is violated; the message names the line
    (other messages: the line, the arguments, an unreadable file)

Python 3 standard library only; the trace bytes are written by `tools/kvtrace_io.py`.
"""

from __future__ import annotations

import argparse
import collections
import dataclasses
import math
import os
import platform
import re
import sys
from typing import Dict, List, Optional, Sequence, Tuple

import kvtrace_io as kt
import prng

PROG = "iktm_trace"
GENERATOR = "IKTM"
GENERATOR_VERSION = "1.2"                           # iktm.md
RNG = "xoshiro256starstar-1.0"                      # prng.md REQ-P-3
POOL_HEADER = "trace_id,step,v_mps,dtheta_rad,stop,target_duration_s"
MAX_SPEED = 13.9                                    # m/s, iktm.md §2
TWO_PI = 6.283185307179586                          # iktm.md §4, startTrip
PI = 3.141592653589793                              # math.pi: the heading reflection
POOL_KEYS = ("poolFile", "poolSha256")

_V_TEXT = re.compile(r"\A[0-9]+\.[0-9]{6}\Z")             # v_mps: 6 decimals
_DTHETA_TEXT = re.compile(r"\A-?[0-9]+\.[0-9]{9}\Z")      # dtheta_rad: 9 decimals
_INT_TEXT = re.compile(r"\A-?(?:0|[1-9][0-9]*)\Z")        # canonical decimal integer
_HEX64 = re.compile(r"\A[0-9a-f]{64}\Z")


class IktmError(Exception):
    """An input error of the generator: `message`, optional `code`; exit 2."""

    def __init__(self, message: str, code: Optional[str] = None) -> None:
        self.message = message
        self.code = code
        super().__init__(message)


# ---------------------------------------------------------------------------------------------
# The pool (iktm.md §2)

@dataclasses.dataclass(frozen=True)
class Trace:
    """One pool trace: the arrays of §3, rows 0..T (`steps = T + 1`)."""

    v: Tuple[float, ...]
    dtheta: Tuple[float, ...]
    stop: Tuple[int, ...]
    target_duration: int

    @property
    def steps(self) -> int:
        """The number of rows, `T + 1`."""
        return len(self.v)


@dataclasses.dataclass(frozen=True)
class Pool:
    """The traces of a pool file; `size` traces, indexed `0..size-1`."""

    traces: Tuple[Trace, ...]

    @property
    def size(self) -> int:
        return len(self.traces)


def _pool_error(lineno: int, detail: str) -> IktmError:
    return IktmError("pool line %d: %s" % (lineno, detail), "E_IKTM_POOL")


def _canonical_int(field: str) -> Optional[int]:
    """The value of a canonical decimal integer field (no sign, no leading zero), or None."""
    if not _INT_TEXT.match(field):
        return None
    return int(field)


def parse_pool(text: str) -> Pool:
    """Parse and validate the pool text (iktm.md §2); raise IktmError with the line number."""
    if text.startswith("\ufeff"):
        raise _pool_error(1, "the pool starts with a byte-order mark")
    lines = text.split("\n")
    if lines and lines[-1] == "":
        lines.pop()
    if not lines:
        raise _pool_error(1, "the pool is empty: no header")
    if lines[0] != POOL_HEADER:
        raise _pool_error(1, "the header must be %r, was %r" % (POOL_HEADER, lines[0]))

    traces: List[Trace] = []
    current: Optional[Dict[str, list]] = None      # the trace being read
    last_row_line = 0
    previous_trace_id = -1

    def finish(line_no: int) -> None:
        """Check the end of a trace: `stop = 1` on the last row, `target` equal and >= T."""
        trace = current
        if trace is None:
            return
        if trace["stop"][-1] != 1:
            raise _pool_error(line_no, "the last row of trace_id %d has stop = 0 (stop = 1 is "
                              "required there)" % trace["trace_id"])
        stop_line = trace["stop_line"]
        if stop_line is not None and stop_line != line_no:
            index = trace["stop"].index(1)
            raise _pool_error(stop_line, "stop = 1 at step %d of trace_id %d, which is not its "
                              "last row (step %d)" % (trace["step"][index], trace["trace_id"],
                                                      trace["step"][-1]))
        if trace["target"] < trace["step"][-1]:
            raise _pool_error(line_no, "target_duration_s %d of trace_id %d is less than its "
                              "last step %d" % (trace["target"], trace["trace_id"],
                                                trace["step"][-1]))
        traces.append(Trace(v=tuple(trace["v"]), dtheta=tuple(trace["dtheta"]),
                            stop=tuple(trace["stop"]), target_duration=trace["target"]))

    for lineno, line in enumerate(lines[1:], 2):
        fields = line.split(",")
        if len(fields) != 6:
            raise _pool_error(lineno, "a pool row has 6 comma-separated fields, found %d: %r"
                              % (len(fields), line))
        trace_id = _canonical_int(fields[0])
        step = _canonical_int(fields[1])
        stop = _canonical_int(fields[4])
        target = _canonical_int(fields[5])
        if trace_id is None or trace_id < 0:
            raise _pool_error(lineno, "trace_id %r is not a non-negative integer" % fields[0])
        if step is None or step < 0:
            raise _pool_error(lineno, "step %r is not a non-negative integer" % fields[1])
        if not _V_TEXT.match(fields[2]):
            raise _pool_error(lineno, "v_mps %r is not written with 6 decimals" % fields[2])
        if not _DTHETA_TEXT.match(fields[3]):
            raise _pool_error(lineno, "dtheta_rad %r is not written with 9 decimals" % fields[3])
        if stop is None or stop not in (0, 1):
            raise _pool_error(lineno, "stop %r is not 0 or 1" % fields[4])
        if target is None or target < 0:
            raise _pool_error(lineno, "target_duration_s %r is not a non-negative integer"
                              % fields[5])
        v = float(fields[2])
        dtheta = float(fields[3])

        if trace_id < previous_trace_id:
            raise _pool_error(lineno, "rows are not sorted by (trace_id, step): trace_id %d "
                              "after %d" % (trace_id, previous_trace_id))
        if trace_id != previous_trace_id:
            finish(last_row_line)
            if trace_id != previous_trace_id + 1:
                raise _pool_error(lineno, "trace_id %d follows trace_id %d (trace_id is 0..n-1 in "
                                  "ascending order)" % (trace_id, previous_trace_id))
            current = {"trace_id": trace_id, "v": [], "dtheta": [], "stop": [], "step": [],
                       "target": target, "stop_line": None}
            previous_trace_id = trace_id
            expected_step = 0
        else:
            expected_step = current["step"][-1] + 1

        if step != expected_step:
            raise _pool_error(lineno, "step %d of trace_id %d is not %d (the steps of a trace "
                              "are 0..T contiguous from 0)" % (step, trace_id, expected_step))
        if not 0.0 <= v <= MAX_SPEED:
            raise _pool_error(lineno, "v_mps %r is outside [0, %s]" % (fields[2], MAX_SPEED))
        if not -PI < dtheta <= PI:
            raise _pool_error(lineno, "dtheta_rad %r is outside (-pi, pi]" % fields[3])
        if step == 0:
            if v != 0.0 or dtheta != 0.0 or stop != 0:
                raise _pool_error(lineno, "row 0 of trace_id %d must have v = 0, dtheta = 0, "
                                  "stop = 0" % trace_id)
        if stop == 1 and current["stop_line"] is None:
            current["stop_line"] = lineno
        if step >= 1 and target != current["target"]:
            raise _pool_error(lineno, "target_duration_s %d differs from %d of the earlier rows "
                              "of trace_id %d" % (target, current["target"], trace_id))
        current["v"].append(v)
        current["dtheta"].append(dtheta)
        current["stop"].append(stop)
        current["step"].append(step)
        last_row_line = lineno

    finish(last_row_line)
    if not traces:
        raise _pool_error(1, "the pool has no trace rows")
    return Pool(traces=tuple(traces))


def load_pool(path) -> Pool:
    """Read and validate the pool file at [path]."""
    try:
        with open(path, "rb") as fh:
            data = fh.read()
    except OSError as exc:
        raise IktmError("cannot read the pool %s: %s" % (path, exc))
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as exc:
        raise IktmError("the pool %s is not UTF-8 text: %s" % (path, exc))
    return parse_pool(text)


# ---------------------------------------------------------------------------------------------
# The generator line (trace-format.md REQ-T-10, iktm.md §2, §6)

@dataclasses.dataclass(frozen=True)
class Config:
    """A parsed IKTM generator line."""

    line: str
    devices: int
    area_x: int
    area_y: int
    duration: int
    seed: int
    pool_file: str
    pool_sha256: str
    params: str
    config_sha256: str


def _integer(text: str, what: str) -> int:
    value = _canonical_int(text)
    if value is None:
        raise IktmError("%s %r is not an integer" % (what, text))
    return value


def _number(text: str, what: str) -> float:
    try:
        value = float(text)
    except ValueError:
        raise IktmError("%s %r is not a number" % (what, text))
    if not math.isfinite(value):
        raise IktmError("%s %r is not finite" % (what, text))
    return value


def parse_line(line: str) -> Config:
    """Parse a 12- or 13-field generator line whose mobility is `IKTM`."""
    try:
        f = kt.config_fields(line)
    except ValueError as exc:
        raise IktmError(str(exc))
    if f[5] != GENERATOR:
        raise IktmError("the line's mobility is %r, not IKTM" % f[5])
    devices = _integer(f[0], "carCount")
    area_x = _integer(f[1], "areaX")
    area_y = _integer(f[2], "areaY")
    duration = _integer(f[3], "duration")
    _number(f[4], "radius")
    _number(f[6], "minSpeed")        # columns 7-9 are validated and in `params`; not used
    _number(f[7], "maxSpeed")
    _integer(f[8], "waitTime")
    seed = _integer(f[9], "seed")
    _integer(f[10], "history")
    if not 0 <= devices <= kt.MAX_COUNT:
        raise IktmError("carCount %d is outside 0..%d" % (devices, kt.MAX_COUNT))
    if not 1 <= area_x <= kt.MAX_AREA_SIDE or not 1 <= area_y <= kt.MAX_AREA_SIDE:
        raise IktmError("the area %dx%d is outside 1..%d on a side"
                        % (area_x, area_y, kt.MAX_AREA_SIDE))
    if not 0 <= duration <= kt.MAX_COUNT:
        raise IktmError("duration %d is outside 0..%d" % (duration, kt.MAX_COUNT))

    model_params = f[12] if len(f) > 12 else ""
    if model_params == "":
        raise IktmError("the line has no modelParams: poolFile and poolSha256 are required")
    tokens: Dict[str, str] = {}
    for token in model_params.split(";"):
        if "=" not in token:
            raise IktmError("modelParams token %r has no '='" % token)
        key, _, value = token.partition("=")
        if key not in POOL_KEYS:
            raise IktmError("unknown modelParams key %r (IKTM takes %s)"
                            % (key, " and ".join(POOL_KEYS)))
        if key in tokens:
            raise IktmError("duplicate modelParams key %r" % key)
        if value == "":
            raise IktmError("modelParams token %r has an empty value" % key)
        tokens[key] = value
    for key in POOL_KEYS:
        if key not in tokens:
            raise IktmError("modelParams has no %s" % key)
    if not _HEX64.match(tokens["poolSha256"]):
        raise IktmError("poolSha256 must be 64 lower-case hex digits, was %r"
                        % tokens["poolSha256"])
    try:
        params = kt.params_string(line)
    except ValueError as exc:
        raise IktmError(str(exc))
    return Config(
        line=line,
        devices=devices,
        area_x=area_x,
        area_y=area_y,
        duration=duration,
        seed=seed,
        pool_file=tokens["poolFile"],
        pool_sha256=tokens["poolSha256"],
        params=params,
        config_sha256=kt.config_sha256(line),
    )


def source_string() -> str:
    """`CPython-<major.minor.micro>+<libc>-<version>` of this image (iktm.md §6, REQ-P-9)."""
    python = "CPython-%d.%d.%d" % sys.version_info[:3]
    libc_name, libc_version = platform.libc_ver()
    if not libc_name or not libc_version:
        raise IktmError("cannot determine the C library version (platform.libc_ver() = %r): the "
                        "`source` metadata must be CPython-<version>+<libc>-<version>"
                        % (platform.libc_ver(),))
    return "%s+%s-%s" % (python, libc_name, libc_version)


# ---------------------------------------------------------------------------------------------
# The replay (iktm.md §4, §5)

def fold_position(u: float, side: float) -> Tuple[float, int]:
    """The specular fold of one axis (iktm.md §4): the folded coordinate and the crossing count.

    `m = ((u mod 2S) + 2S) mod 2S`; folded `m` if `m <= S` else `2S - m`; `k` is 0 for
    `u` in `[0, S]`, `ceil(|u|/S)` for `u < 0` and `ceil((u - S)/S)` for `u > S`.
    """
    two_s = 2.0 * side
    m = ((u % two_s) + two_s) % two_s
    folded = m if m <= side else two_s - m
    if u < 0.0:
        k = math.ceil(-u / side)
    elif u > side:
        k = math.ceil((u - side) / side)
    else:
        k = 0
    return folded, k


def reflect(x: float, y: float, theta: float, width: float, length: float):
    """Specular reflection at the walls (iktm.md §4): the x axis first, then the y axis.

    Returns `(x, y, theta, kx, ky)`: the folded position, the reflected heading, and the two
    crossing counts (a heading turns by `pi - theta` at an odd x wall and by `-theta` at an odd
    y wall; both are applied in sequence, so a corner reflection is the path reflected in it).
    """
    x, kx = fold_position(x, width)
    if kx % 2:
        theta = PI - theta
    y, ky = fold_position(y, length)
    if ky % 2:
        theta = -theta
    return x, y, theta, kx, ky


class Device:
    """The state of one car (iktm.md §3): `trace`, `step`, `heading`, position, stream."""

    __slots__ = ("id", "x", "y", "heading", "heading0", "stream", "trace_index", "step",
                 "trips_started", "reflected_steps")

    def __init__(self, device_id: int, x: float, y: float, stream) -> None:
        self.id = device_id
        self.x = x
        self.y = y
        self.heading = 0.0           # set by the first start_trip (row 0 does not move)
        self.heading0 = 0.0
        self.stream = stream
        self.trace_index: Optional[int] = None
        self.step = 0
        self.trips_started = 0
        self.reflected_steps = 0


Step = collections.namedtuple("Step", "id x y trace_index row_index kx ky")


class Replayer:
    """The replay of iktm.md §4, §5 on the streams of prng.md REQ-P-1.

    The constructor draws the initial positions (IKTM-7: per device, `x = W·u`, `y = L·u` from
    the device's stream); `advance()` calls `move` for every device in id order and returns the
    `Step`s `(id, x, y, trace_index, row_index, kx, ky)` just replayed (doubles; not quantised),
    `kx` and `ky` the wall-crossing counts of the step (0 when the step does not move).
    """

    def __init__(self, cfg: Config, pool: Pool) -> None:
        self.cfg = cfg
        self.pool = pool
        self.trip_starts = 0
        self.reflected_steps = 0
        self.devices: List[Device] = []
        for k in range(cfg.devices):
            stream = prng.seed(cfg.seed, k)
            x = cfg.area_x * stream.uniform01()
            y = cfg.area_y * stream.uniform01()
            self.devices.append(Device(k, float(x), float(y), stream))

    def advance(self) -> List[Step]:
        """Move every device one simulation step (id order); return the steps replayed."""
        out = []
        for device in self.devices:
            kx, ky = self._move(device)
            out.append(Step(device.id, device.x, device.y, device.trace_index,
                            device.step - 1, kx, ky))
        return out

    def _start_trip(self, device: Device) -> None:
        """iktm.md §4: two `uniform01` draws, index then heading (IKTM-2)."""
        u1 = device.stream.uniform01()
        index = math.floor(u1 * self.pool.size)
        u2 = device.stream.uniform01()
        device.trace_index = index
        device.step = 0
        device.heading = TWO_PI * u2
        device.heading0 = device.heading
        device.trips_started += 1
        self.trip_starts += 1

    def _move(self, device: Device) -> Tuple[int, int]:
        """Replay the next row of the device's trace (iktm.md §4); the wall crossings (kx, ky)."""
        trace = None if device.trace_index is None else self.pool.traces[device.trace_index]
        if trace is None or device.step >= trace.steps:
            self._start_trip(device)
            trace = self.pool.traces[device.trace_index]
        row = device.step
        kx = ky = 0
        if row >= 1:                               # row 0 is the BOS/rest token (IKTM-3)
            v = trace.v[row]
            dtheta = trace.dtheta[row]
            theta_prev = device.heading
            theta_mid = theta_prev + dtheta / 2.0  # IKTM-4: the midpoint rule
            nx = device.x + v * math.cos(theta_mid)
            ny = device.y + v * math.sin(theta_mid)
            theta_new = theta_prev + dtheta
            nx, ny, theta_new, kx, ky = reflect(nx, ny, theta_new,
                                                float(self.cfg.area_x), float(self.cfg.area_y))
            if kx % 2 or ky % 2:                   # the heading was reflected (k odd on an axis)
                self.reflected_steps += 1
                device.reflected_steps += 1
            device.heading = theta_new
            device.x = nx
            device.y = ny
        device.step = row + 1
        return kx, ky


# ---------------------------------------------------------------------------------------------
# The trace (iktm.md §6)

def meta_for(cfg: Config, pool_sha256: str) -> kt.TraceMeta:
    """The metadata of the trace of [cfg] (iktm.md §6)."""
    return kt.TraceMeta(
        area_x=cfg.area_x,
        area_y=cfg.area_y,
        config_sha256=cfg.config_sha256,
        devices=cfg.devices,
        duration=cfg.duration,
        generator=GENERATOR,
        generator_version=GENERATOR_VERSION,
        params=cfg.params,
        seed=str(cfg.seed),
        pool_sha256=pool_sha256,
        rng=RNG,
        source=source_string(),
    )


def read_pool_bytes(path) -> Tuple[str, bytes]:
    """The bytes of the pool file at [path] and their SHA-256 hex."""
    try:
        with open(path, "rb") as fh:
            data = fh.read()
    except OSError as exc:
        raise IktmError("cannot read the pool %s: %s" % (path, exc))
    return kt.sha256_hex(data), data


def check_pool_sha(cfg: Config, digest: str) -> None:
    """iktm.md §2: reject a pool whose SHA-256 is not the line's `poolSha256` (E_IKTM_POOL_SHA)."""
    if digest != cfg.pool_sha256:
        raise IktmError("the pool's SHA-256 is %s, but the line's poolSha256 is %s"
                        % (digest, cfg.pool_sha256), "E_IKTM_POOL_SHA")


def generate(line: str, out_path, pool_path=None) -> kt.TraceMeta:
    """Write the trace of [line] to [out_path] (through `kvtrace_io.TraceWriter`); return its meta.

    The pool is read from [pool_path] when given, else from the line's `poolFile` token; its
    bytes must hash to the line's `poolSha256` in either case. The trace is written to
    `<out_path>.part` and renamed on success, so a failure leaves no output file.
    """
    cfg = parse_line(line)
    path = cfg.pool_file if pool_path is None else pool_path
    digest, data = read_pool_bytes(path)
    check_pool_sha(cfg, digest)
    try:
        pool = parse_pool(data.decode("utf-8"))
    except UnicodeDecodeError as exc:
        raise IktmError("the pool %s is not UTF-8 text: %s" % (path, exc))
    meta = meta_for(cfg, digest)
    replayer = Replayer(cfg, pool)
    part = str(out_path) + ".part"
    try:
        with kt.TraceWriter(part, meta) as writer:
            for t in range(1, cfg.duration + 1):
                for step in replayer.advance():
                    writer.row(t, step.id, kt.to_cm(step.x), kt.to_cm(step.y))
        os.replace(part, out_path)
    except BaseException:
        if os.path.exists(part):
            os.remove(part)
        raise
    return meta


# ---------------------------------------------------------------------------------------------
# Command line

def main(argv: Sequence[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="iktm_trace.py",
        description="Replay an IKTM trace pool as a kvtrace 1 trace (iktm.md).")
    parser.add_argument("--line", required=True,
                        help="the 12- or 13-field generator line (mobility=IKTM)")
    parser.add_argument("--out", required=True, help="trace to write")
    parser.add_argument("--pool", help="optional pool CSV; overrides the line's poolFile "
                                       "(the bytes must hash to the line's poolSha256)")
    args = parser.parse_args(argv[1:])
    meta = generate(args.line, args.out, args.pool)
    print("wrote %s rows=%d config_sha256=%s"
          % (args.out, meta.devices * meta.duration, meta.config_sha256))
    return 0


def run(prog: str, argv: Sequence[str]) -> int:
    """Run the CLI; report an IktmError as `prog: [CODE: ]message` and return 2."""
    try:
        return main(argv)
    except IktmError as exc:
        prefix = "%s: %s: " % (prog, exc.code) if exc.code else "%s: " % prog
        print(prefix + exc.message, file=sys.stderr)
        return 2
    except ValueError as exc:      # e.g. kvtrace_io.to_cm outside its domain
        print("%s: %s" % (prog, exc), file=sys.stderr)
        return 2
    except OSError as exc:
        print("%s: %s" % (prog, exc), file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(run(PROG, sys.argv))
