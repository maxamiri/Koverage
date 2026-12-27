#!/usr/bin/env python3
"""Convert a BonnMotion 3.0.1 native movements file to a `kvtrace 1` trace.

Normative definition: `spec/generators/bonnmotion-converter.md` (BMC-1..BMC-5),
`spec/trace-format.md` (REQ-T-1..REQ-T-14) and `spec/conformance.md` TC-55, TC-56.
BonnMotion is GPL-2.0-or-later: no code is copied; the documented file formats are read.

Command line
    tools/bonnmotion2trace.py --movements <file[.gz]> [--params <file>] [--duration <seconds>]
                               --area WxH --out <path> [--tag <name>]

Input
    --movements FILE[.gz]  a native movements file, plain or gzip (detected by the magic bytes
                           0x1f 0x8b). One line per node, node index = line number 0, 1, ...;
                           blank lines are ignored; a waypoint is the triple `t x y`, the
                           simulation time in seconds and the x, y coordinates in metres
                           (BonnMotion 3.0.1 README §7 p. 17: "one line for each node ... all
                           the waypoints"). A 3-D file (quadruples `t x y z`) is rejected,
                           exit 2. Waypoint times must be strictly increasing within a node.
    --params FILE          optional scenario `.params`: `key=value` lines, `#` comments. Used:
                           `x`, `y` (area check), `duration` (default for --duration),
                           `randomSeed` (the trace `seed`), `mobilityModel` (the `model=` token),
                           `minSpeed`, `maxSpeed`, `waitTime` (the canonical config only).
    --duration SECONDS     D = floor(seconds); the default is the params `duration`. D must
                           satisfy D <= seconds. Without either, exit 2.
    --area WxH             the simulation area (required); must equal the params `x`, `y`
                           (as numbers) when both are present.
    --tag NAME             optional name, written to `params` as `tag=NAME`.

Update rule (BMC-1..BMC-4)
    A position at every integer second t = 0, 1, ..., D. Between two consecutive waypoints
    (t1, x1, y1), (t2, x2, y2) the position at integer t in [t1, t2] is the linear interpolation
        x = x1 + (x2 - x1) * (t - t1) / (t2 - t1)
    and likewise y; the first position is held before the first waypoint, the last after the
    last. Sample t becomes row t + 1; the trace `duration` is D + 1. All arithmetic is in
    double (IEEE 754 binary64); `kvtrace_io.to_cm` (REQ-T-9) is applied per axis at the end.
    A sample outside the area is an error, exit 2.

Metadata (bonnmotion-converter.md §4)
    generator=bonnmotion   generator_version=3.0.1   source=bonnmotion-3.0.1
    params=format=native;interval_s=1;model=<mobilityModel or unknown>[;tag=<--tag>]
    seed=<params randomSeed> or none
    config_sha256 = SHA-256 (REQ-T-11) of the canonical text of this generator line:
        carCount=<nodes>,areaX=<W>,areaY=<H>,duration=<D+1>,radius=0,mobility=bonnmotion,
        minSpeed=<params minSpeed or 0>,maxSpeed=<params maxSpeed or 0>,
        waitTime=<params waitTime or 0>,seed=<seed>,history=-1,logFile=,
        modelParams=format=native;interval_s=1;model=<...>;source_sha256=<sha256>
    where `<sha256>` is the SHA-256 of the movements text, i.e. the decompressed bytes when
    the file is gzipped, so that a .movements.gz fixture and its plain re-emission pin the
    same movements content. (gzip is a container only; the spec's REQ-T-13 treats gz the same
    way for traces.) tokens are in ASCII key order (REQ-T-5).

Round trip (BMC-5, TC-55)
    `trace2bm.py` writes one waypoint per sample at time t - 1, at the midpoint of the
    quantisation interval of each position, (x_cm + 0.5) / 100 m, printed `%.3f`. Converting
    that file back with the same --params, --tag and --area and with --duration equal to the
    last sample time gives a byte-identical trace, provided the first movements file is in
    that canonical form (waypoints at every integer second, midpoint decimals) — which is how
    the synthetic fixture `bm_rwp5_60.movements.gz` is written.

Exit codes: 0 success; 2 on any input or usage error (one stderr line `bonnmotion2trace: ...`).
Python 3 standard library only; the trace bytes are written by tools/kvtrace_io.py.
"""

from __future__ import annotations

import argparse
import gzip
import math
import sys

import kvtrace_io as kt
import kvconvert as kc

PROG = "bonnmotion2trace"
GZIP_MAGIC = b"\x1f\x8b"


def _read_movements(path: str) -> str:
    """The movements text of [path], decompressed when the file is gzip (magic bytes)."""
    try:
        with open(path, "rb") as fh:
            data = fh.read()
    except OSError as exc:
        raise kc.ConvertError("cannot read --movements %s: %s" % (path, exc))
    if data[:2] == GZIP_MAGIC:
        try:
            data = gzip.decompress(data)
        except (OSError, EOFError) as exc:
            raise kc.ConvertError("%s is not a valid gzip file: %s" % (path, exc))
    try:
        return data.decode("utf-8")
    except UnicodeDecodeError as exc:
        raise kc.ConvertError("%s is not UTF-8 text: %s" % (path, exc))


def _parse_params(path: str):
    """`key=value` lines of a .params file (comments `#`, blanks skipped) as a dict."""
    try:
        with open(path, "r", encoding="utf-8") as fh:
            text = fh.read()
    except OSError as exc:
        raise kc.ConvertError("cannot read --params %s: %s" % (path, exc))
    params = {}
    for lineno, raw in enumerate(text.split("\n"), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            raise kc.ConvertError("%s line %d is not key=value: %r" % (path, lineno, line))
        key, _, value = line.partition("=")
        params[key.strip()] = value.strip()
    return params


def _parse_movements(text: str):
    """A list of nodes; each node is a list of (t, x, y) waypoints in double."""
    nodes = []
    for lineno, raw in enumerate(text.split("\n"), 1):
        line = raw.strip()
        if not line:
            continue
        fields = line.split()
        if len(fields) % 4 == 0 and len(fields) % 3 != 0:
            raise kc.ConvertError(
                "a 3-D movements file (quadruples t x y z) is not supported: line %d has %d fields"
                % (lineno, len(fields)))
        if len(fields) % 3 != 0:
            raise kc.ConvertError(
                "line %d is not a sequence of (t, x, y) triples: %d fields" % (lineno, len(fields)))
        waypoints = []
        for k in range(0, len(fields), 3):
            t = kc.check_number(fields[k], "line %d time" % lineno)
            x = kc.check_number(fields[k + 1], "line %d x" % lineno)
            y = kc.check_number(fields[k + 2], "line %d y" % lineno)
            if not (math.isfinite(t) and math.isfinite(x) and math.isfinite(y)):
                raise kc.ConvertError("line %d has a non-finite number" % lineno)
            if waypoints and t <= waypoints[-1][0]:
                raise kc.ConvertError(
                    "line %d: waypoint times must be strictly increasing (%r after %r)"
                    % (lineno, t, waypoints[-1][0]))
            waypoints.append((t, x, y))
        if not waypoints:
            raise kc.ConvertError("line %d has no waypoints" % lineno)
        nodes.append(waypoints)
    if not nodes:
        raise kc.ConvertError("the movements file has no node line")
    return nodes


def _position(waypoints, t):
    """The position (x, y) at integer time [t], BMC-2 and BMC-3, in double."""
    if t <= waypoints[0][0]:
        return waypoints[0][1], waypoints[0][2]
    if t >= waypoints[-1][0]:
        return waypoints[-1][1], waypoints[-1][2]
    # the last waypoint with time <= t (times are strictly increasing)
    low, high = 0, len(waypoints) - 1
    while high - low > 1:
        mid = (low + high) // 2
        if waypoints[mid][0] <= t:
            low = mid
        else:
            high = mid
    t1, x1, y1 = waypoints[low]
    t2, x2, y2 = waypoints[low + 1]
    x = x1 + (x2 - x1) * (t - t1) / (t2 - t1)
    y = y1 + (y2 - y1) * (t - t1) / (t2 - t1)
    return x, y


def convert(args) -> None:
    """Read the movements file, sample it and write the trace to `args.out`."""
    if args.tag is not None:
        reason = kt.params_token_error("tag=" + args.tag)
        if reason is not None:
            raise kc.ConvertError("--tag cannot be a params value: %s" % reason)

    movements_text = _read_movements(args.movements)
    content_sha = kt.sha256_hex(movements_text.encode("utf-8"))
    nodes = _parse_movements(movements_text)
    params = _parse_params(args.params) if args.params else {}

    area_x, area_y = kc.parse_area(args.area)
    if "x" in params and "y" in params:
        px = kc.check_number(params["x"], "params x")
        py = kc.check_number(params["y"], "params y")
        if px != area_x or py != area_y:
            raise kc.ConvertError(
                "--area %dx%d does not equal the params x=%s, y=%s"
                % (area_x, area_y, params["x"], params["y"]))

    if args.duration is not None:
        duration_text = args.duration
    elif "duration" in params:
        duration_text = params["duration"]
    else:
        raise kc.ConvertError("no duration: give --duration or a --params with duration")
    duration = kc.check_number(duration_text, "duration")
    if not math.isfinite(duration) or duration < 0:
        raise kc.ConvertError("duration must be a finite number >= 0, was %r" % duration_text)
    d_last = int(math.floor(duration))
    if d_last > duration:  # floor, kept as a guard of the stated inequality
        raise kc.ConvertError("D = floor(duration) must satisfy D <= duration")

    model = params.get("mobilityModel", "unknown")
    if kt.params_token_error("model=" + model) is not None:
        raise kc.ConvertError("params mobilityModel %r cannot be a params value" % model)
    if "randomSeed" in params:
        seed_value = kc.check_number(params["randomSeed"], "params randomSeed")
        if not math.isfinite(seed_value) or seed_value != int(seed_value):
            raise kc.ConvertError("params randomSeed must be an integer, was %r"
                                  % params["randomSeed"])
        seed = str(int(seed_value))
    else:
        seed = "none"
    min_speed = params.get("minSpeed", "0")
    max_speed = params.get("maxSpeed", "0")
    wait_time = params.get("waitTime", "0")

    params_value = "format=native;interval_s=1;model=%s" % model
    if args.tag is not None:
        params_value += ";tag=%s" % args.tag
    model_params = "format=native;interval_s=1;model=%s;source_sha256=%s" % (model, content_sha)

    devices = len(nodes)
    duration_trace = d_last + 1
    config_sha = kc.config_sha256(devices, area_x, area_y, duration_trace, "bonnmotion",
                                  min_speed, max_speed, wait_time, seed, model_params)

    rows = []
    for t in range(0, d_last + 1):
        for node_id, waypoints in enumerate(nodes):
            x, y = _position(waypoints, t)
            if not (0.0 <= x <= area_x and 0.0 <= y <= area_y):
                raise kc.ConvertError(
                    "node %d at t=%d is at (%r, %r), outside the area %dx%d"
                    % (node_id, t, x, y, area_x, area_y))
            rows.append(kt.Row(t + 1, node_id, kt.to_cm(x), kt.to_cm(y)))

    meta = kt.TraceMeta(
        area_x=area_x,
        area_y=area_y,
        config_sha256=config_sha,
        devices=devices,
        duration=duration_trace,
        generator="bonnmotion",
        generator_version="3.0.1",
        params=params_value,
        seed=seed,
        source="bonnmotion-3.0.1",
    )
    kc.write_trace(args.out, meta, rows)


def main(argv) -> int:
    parser = argparse.ArgumentParser(
        prog="bonnmotion2trace.py",
        description="Convert a BonnMotion 3.0.1 native movements file to a kvtrace 1 trace.")
    parser.add_argument("--movements", required=True, help="native movements file, plain or .gz")
    parser.add_argument("--params", help="optional .params file (key=value lines)")
    parser.add_argument("--duration", help="duration in seconds; D = floor(duration)")
    parser.add_argument("--area", required=True, help="simulation area WxH in metres")
    parser.add_argument("--out", required=True, help="trace to write")
    parser.add_argument("--tag", help="optional name, written to params as tag=<name>")
    args = parser.parse_args(argv[1:])
    convert(args)
    return 0


if __name__ == "__main__":
    sys.exit(kc.run(PROG, main, sys.argv))
