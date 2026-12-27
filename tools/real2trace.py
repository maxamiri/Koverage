#!/usr/bin/env python3
"""Convert a recorded trajectory (a position log) to a `kvtrace 1` trace.

Normative definition: `spec/generators/recorded-trajectories.md` (REC-1..REC-4),
`spec/trace-format.md` (REQ-T-1..REQ-T-14) and `spec/conformance.md` TC-59, TC-60.
No dataset is distributed with the repository; the formats are read as described below.

Command line
    tools/real2trace.py --format <csv|koverage-log> --file <path> [--no-header]
                        --area WxH --out <path> [--tag <name>]

Formats
    koverage-log   the position log: header line `id,t,x,y`; rows for t = 1..T, one per
                   id and step; positions in metres as printed doubles. Row (id, t) becomes
                   trace row (t, id); the ids MUST be exactly 0..N-1. No re-indexing.
    csv            header `id,t,x_m,y_m` (without --no-header; with it the first line is data);
                   t is an integer number of seconds at 1-s spacing; positions are metres in a
                   local Cartesian frame (no projection); the set of ids is re-indexed to
                   0..N-1 in ascending numeric order; the first time is normalised to row 1
                   (row t = time t_first + t - 1).
    Positions are converted with `kvtrace_io.to_cm` (REC-4 / REQ-T-9). No interpolation.

Rejections (exit 2; REC-2 and REC-3, CV6). The spec names `E_REAL_GAP`; the other three codes
are named here in the same pattern for the conditions REC-3 names without a code:
    E_REAL_GAP    an id has no row at a time, or the times are not consecutive integers (a gap
                  of more than 1 s)
    E_REAL_DUP    a duplicate (id, t)
    E_REAL_COORD  a negative coordinate (or a non-finite one)
    E_REAL_ID     (koverage-log only) the ids are not exactly 0..N-1
    Other input errors (missing header, a non-integer t or id, a position outside --area) are
    reported without a code. The message line is `real2trace: [CODE: ]<detail>`.

Metadata (recorded-trajectories.md §4)
    generator=real   generator_version=1.0
    source=<--tag>            (the optional key; omitted when --tag is not given)
    params=file_sha256=<sha256 of the input file>;format=<csv|koverage-log>
           (ASCII key order, REQ-T-5: file_sha256 before format)
    seed=none
    config_sha256 = SHA-256 (REQ-T-11) of the canonical text of
        carCount=<N>,areaX=<W>,areaY=<H>,duration=<T>,radius=0,mobility=real,
        minSpeed=0,maxSpeed=0,waitTime=0,seed=none,history=-1,logFile=,
        modelParams=file_sha256=<sha256>;format=<csv|koverage-log>

Coded command line errors: any input error exits 2 with one line on stderr.
Python 3 standard library only; the trace bytes are written by tools/kvtrace_io.py.
"""

from __future__ import annotations

import argparse
import math
import sys

import kvtrace_io as kt
import kvconvert as kc

PROG = "real2trace"

CODES = ("E_REAL_GAP", "E_REAL_DUP", "E_REAL_COORD", "E_REAL_ID")


def _is_integer(text: str) -> bool:
    digits = text[1:] if text.startswith(("+", "-")) else text
    return bool(digits) and digits.isdigit()


def _read_records(path: str, fmt: str, no_header: bool):
    """Rows (id, t, x, y) of the input in file order; header and field errors are exit 2."""
    try:
        with open(path, "r", encoding="utf-8") as fh:
            text = fh.read()
    except OSError as exc:
        raise kc.ConvertError("cannot read --file %s: %s" % (path, exc))
    lines = [raw.strip() for raw in text.split("\n") if raw.strip()]
    if not lines:
        raise kc.ConvertError("%s is empty" % path)
    if fmt == "koverage-log":
        expected = ["id", "t", "x", "y"]
        if no_header:
            raise kc.ConvertError("--no-header is an option of --format csv only")
        first = 1
    else:
        expected = ["id", "t", "x_m", "y_m"]
        first = 0 if no_header else 1
    if not no_header:
        header = [field.strip() for field in lines[0].split(",")]
        if header != expected:
            raise kc.ConvertError(
                "the header must be %r, was %r" % (",".join(expected), lines[0]))
    records = []
    seen = set()
    for lineno, line in enumerate(lines[first:], first + 1):
        fields = [field.strip() for field in line.split(",")]
        if len(fields) != 4:
            raise kc.ConvertError("line %d is not 4 comma-separated fields: %r" % (lineno, line))
        if not _is_integer(fields[0]):
            raise kc.ConvertError("line %d: id %r is not an integer" % (lineno, fields[0]))
        if not _is_integer(fields[1]):
            raise kc.ConvertError("line %d: t %r is not an integer number of seconds"
                                  % (lineno, fields[1]))
        record_id = int(fields[0])
        t = int(fields[1])
        x = kc.check_number(fields[2], "line %d x" % lineno)
        y = kc.check_number(fields[3], "line %d y" % lineno)
        if not (math.isfinite(x) and math.isfinite(y)):
            raise kc.ConvertError("line %d has a non-finite coordinate" % lineno, "E_REAL_COORD")
        if x < 0 or y < 0:
            raise kc.ConvertError("line %d has a negative coordinate (%r, %r)" % (lineno, x, y),
                                  "E_REAL_COORD")
        key = (record_id, t)
        if key in seen:
            raise kc.ConvertError("line %d repeats (id, t) = (%d, %d)" % (lineno, record_id, t),
                                  "E_REAL_DUP")
        seen.add(key)
        records.append((record_id, t, x, y))
    if not records:
        raise kc.ConvertError("%s has no data row" % path)
    return records


def convert(args) -> None:
    """Read the log and write the trace to `args.out`."""
    if args.tag is not None and kt.value_error("source", args.tag, 1) is not None:
        raise kc.ConvertError("--tag must match the `source` grammar: %s" % args.tag)
    area_x, area_y = kc.parse_area(args.area)
    records = _read_records(args.file, args.format, args.no_header)

    ids = sorted({record[0] for record in records})
    times = sorted({record[1] for record in records})
    devices = len(ids)

    if args.format == "koverage-log":
        if ids != list(range(devices)):
            raise kc.ConvertError(
                "the koverage-log ids must be exactly 0..%d, found %s" % (devices - 1, ids),
                "E_REAL_ID")
        if times[0] != 1:
            raise kc.ConvertError("koverage-log rows must start at t = 1, found t = %d" % times[0])
        first_time = 1
    else:
        first_time = times[0]

    for previous, following in zip(times, times[1:]):
        if following != previous + 1:
            raise kc.ConvertError(
                "the times are not at 1-s spacing: %d then %d (no interpolation is done)"
                % (previous, following), "E_REAL_GAP")

    table = {}
    for record_id, t, x, y in records:
        table[(record_id, t)] = (x, y)
    for record_id in ids:
        for t in times:
            if (record_id, t) not in table:
                raise kc.ConvertError("id %d has no row at t = %d" % (record_id, t),
                                      "E_REAL_GAP")

    duration = len(times)
    rows = []
    for index, t in enumerate(times):
        for dense_id, record_id in enumerate(ids):
            x, y = table[(record_id, t)]
            if x > area_x or y > area_y:
                raise kc.ConvertError(
                    "id %d at t = %d is at (%r, %r), outside the area %dx%d"
                    % (record_id, t, x, y, area_x, area_y))
            rows.append(kt.Row(index + 1, dense_id, kt.to_cm(x), kt.to_cm(y)))

    with open(args.file, "rb") as fh:
        file_sha = kt.sha256_hex(fh.read())
    params_value = "file_sha256=%s;format=%s" % (file_sha, args.format)
    config_sha = kc.config_sha256(devices, area_x, area_y, duration, "real",
                                  "0", "0", "0", "none", params_value)
    meta = kt.TraceMeta(
        area_x=area_x,
        area_y=area_y,
        config_sha256=config_sha,
        devices=devices,
        duration=duration,
        generator="real",
        generator_version="1.0",
        params=params_value,
        seed="none",
        source=args.tag,
    )
    kc.write_trace(args.out, meta, rows)


def main(argv) -> int:
    parser = argparse.ArgumentParser(
        prog="real2trace.py",
        description="Convert a recorded trajectory log to a kvtrace 1 trace.")
    parser.add_argument("--format", required=True, choices=("csv", "koverage-log"),
                        help="the input format")
    parser.add_argument("--file", required=True, help="the position log")
    parser.add_argument("--no-header", action="store_true",
                        help="for csv: the first line is data")
    parser.add_argument("--area", required=True, help="simulation area WxH in metres")
    parser.add_argument("--out", required=True, help="trace to write")
    parser.add_argument("--tag", help="optional provenance name, written to source")
    args = parser.parse_args(argv[1:])
    convert(args)
    return 0


if __name__ == "__main__":
    sys.exit(kc.run(PROG, main, sys.argv))
