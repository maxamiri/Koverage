#!/usr/bin/env python3
"""Convert the ONE external-movement file to a `kvtrace 1` trace.

Normative definition: `spec/generators/one-converter.md` (ONEC-1..ONEC-8),
`spec/trace-format.md` (REQ-T-1..REQ-T-14) and `spec/conformance.md` TC-57, TC-58.
The converter reproduces what the ONE's `ExternalMovementReader` does (the ONE master
`c973bfb`, Keränen, Ott & Kärkkäinen 2009, DOI 10.4108/ICST.SIMUTOOLS2009.5674): read the
samples, normalise by the header minimum values, 1-s interval, `#` lines are comments. No code
is copied (the ONE is GPL).

Command line
    tools/one2trace.py --file <path> --out <path> [--area WxH]

Input
    <minTime maxTime minX maxX minY maxY [minZ maxZ]>   header, the first non-comment line
    <time id xPos yPos [z]>                             one line per sample
    A line whose first non-blank character is `#` is a comment; blank lines are ignored.
    The samples are sorted by time. The header's z values (and a sample's z) are ignored.
    `--area` is the area; without it the area is (maxX - minX, maxY - minY) of the header.

Rules (ONEC-1..ONEC-7)
    * the converter subtracts minTime, minX and minY (like the reader with normalize = true);
    * sample times must be `minTime + i` for i = 0, 1, ..., S - 1: an interval other than
      exactly 1 s (including a hole in the times) is exit 2 with `E_ONE_INTERVAL`;
    * ids must be integers (exit 2 `E_ONE_ID`), mapped to dense 0..N - 1 in ascending
      numeric order; every id must have a sample at every time (a missing sample is exit 2);
    * sample i (0-based, time minTime + i) becomes trace row t = i + 1; the trace `duration`
      is the number of samples S and `devices` the number of ids;
    * positions are metres -> `kvtrace_io.to_cm` (ONEC-6); a position outside the area is an
      error, exit 2;
    * `.one` files of BonnMotion's `TheONEFile` (header `0.0 <duration> 0.0 <x> 0.0 <y>`,
      then `t i x y` for t = 0 .. duration - 1) are read unchanged (ONEC-7).

Metadata (one-converter.md §4)
    generator=one   generator_version=1.6.0   source=the-one-c973bfb
    params=format=external-movement;interval_s=1   seed=none
    config_sha256 = SHA-256 (REQ-T-11) of the canonical text of
        carCount=<N>,areaX=<W>,areaY=<H>,duration=<S>,radius=0,mobility=one,
        minSpeed=0,maxSpeed=0,waitTime=0,seed=none,history=-1,logFile=,
        modelParams=format=external-movement;interval_s=1;source_sha256=<sha256 of the file>

Round trip (ONEC-8, TC-57)
    `trace2one.py` writes the canonical external-movement text: the header
    `0 <S-1> 0 <W> 0 <H>` and, for each sample, `<i> <id> <x> <y>` with the positions at the
    midpoint of their quantisation interval, (x_cm + 0.5) / 100 m, printed `%.3f`, so that
    `to_cm` reads the trace's `x_cm` back exactly. `one2trace` of that file reproduces the
    metadata (its `source_sha256` is the same) and the trace, byte for byte, when the first
    input file is in that canonical form — which is how the synthetic fixture
    `one_5nodes_60s.txt` is written.

Exit codes: 0 success; 2 on any input error (one stderr line `one2trace: [CODE: ]...`).
Python 3 standard library only; the trace bytes are written by tools/kvtrace_io.py.
"""

from __future__ import annotations

import argparse
import math
import sys

import kvtrace_io as kt
import kvconvert as kc

PROG = "one2trace"


def _read_lines(path: str):
    """The non-blank, non-comment lines of [path]."""
    try:
        with open(path, "r", encoding="utf-8") as fh:
            text = fh.read()
    except OSError as exc:
        raise kc.ConvertError("cannot read --file %s: %s" % (path, exc))
    except UnicodeDecodeError as exc:
        raise kc.ConvertError("%s is not UTF-8 text: %s" % (path, exc))
    lines = []
    for raw in text.split("\n"):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        lines.append(line)
    if not lines:
        raise kc.ConvertError("%s has no header line" % path)
    return lines


def _is_integer(text: str) -> bool:
    digits = text[1:] if text.startswith(("+", "-")) else text
    return bool(digits) and digits.isdigit()


def convert(args) -> None:
    """Read the ONE file and write the trace to `args.out`."""
    lines = _read_lines(args.file)
    header = lines[0].split()
    if len(header) not in (6, 8):
        raise kc.ConvertError(
            "the header must be `minTime maxTime minX maxX minY maxY [minZ maxZ]`, was %r"
            % lines[0])
    header_values = [kc.check_number(field, "header field") for field in header]
    if not all(math.isfinite(v) for v in header_values):
        raise kc.ConvertError("the header has a non-finite number: %r" % lines[0])
    min_time, _max_time, min_x, max_x, min_y, max_y = header_values[:6]

    samples = []  # (index, id, x, y)
    ids = set()
    for offset, line in enumerate(lines[1:], 2):
        fields = line.split()
        if len(fields) not in (4, 5):
            raise kc.ConvertError(
                "line %d of the file is not `time id xPos yPos [z]`: %r" % (offset, line))
        time = kc.check_number(fields[0], "line %d time" % offset)
        if not math.isfinite(time):
            raise kc.ConvertError("line %d has a non-finite time" % offset)
        if not _is_integer(fields[1]):
            raise kc.ConvertError("id %r is not an integer" % fields[1], "E_ONE_ID")
        sample_id = int(fields[1])
        x = kc.check_number(fields[2], "line %d xPos" % offset)
        y = kc.check_number(fields[3], "line %d yPos" % offset)
        if not (math.isfinite(x) and math.isfinite(y)):
            raise kc.ConvertError("line %d has a non-finite position" % offset)
        step = time - min_time
        index = round(step)
        if abs(step - index) > 1e-9 or index < 0:
            raise kc.ConvertError(
                "sample time %r is not minTime + i for an integer i (minTime = %r): the sampling "
                "interval must be constant and exactly 1 s" % (time, min_time), "E_ONE_INTERVAL")
        samples.append((index, sample_id, x, y))
        ids.add(sample_id)

    if not samples:
        raise kc.ConvertError("%s has no samples" % args.file)
    indices = sorted({s[0] for s in samples})
    if indices != list(range(len(indices))):
        raise kc.ConvertError(
            "the sample times are not minTime + i for i = 0..S-1 at a constant interval of "
            "exactly 1 s (missing or skipped times %s)"
            % [i for i in range(indices[-1] + 1) if i not in set(indices)], "E_ONE_INTERVAL")
    sample_count = len(indices)

    # every id must have a sample at every time index 0..S-1, once (ONEC-4)
    seen = {}
    for index, sample_id, x, y in samples:
        key = (sample_id, index)
        if key in seen:
            raise kc.ConvertError("duplicate sample for id %d at time index %d"
                                  % (sample_id, index))
        seen[key] = (x, y)
    for sample_id in sorted(ids):
        for index in range(sample_count):
            if (sample_id, index) not in seen:
                raise kc.ConvertError("id %d has no sample at time index %d" % (sample_id, index))

    # ids -> dense 0..N-1 in ascending numeric order (ONEC-4)
    ordered_ids = sorted(ids)
    dense = {sample_id: k for k, sample_id in enumerate(ordered_ids)}
    devices = len(ordered_ids)

    if args.area is not None:
        area_x, area_y = kc.parse_area(args.area)
    else:
        span_x = max_x - min_x
        span_y = max_y - min_y
        if abs(span_x - round(span_x)) > 1e-9 or abs(span_y - round(span_y)) > 1e-9:
            raise kc.ConvertError(
                "the header area (maxX - minX, maxY - minY) = (%r, %r) is not an integer area; "
                "give --area" % (span_x, span_y))
        area_x = int(round(span_x))
        area_y = int(round(span_y))
        if not (1 <= area_x <= kt.MAX_AREA_SIDE and 1 <= area_y <= kt.MAX_AREA_SIDE):
            raise kc.ConvertError("the header area %dx%d is not a valid area" % (area_x, area_y))

    rows = []
    for index in range(sample_count):
        for sample_id in ordered_ids:
            x, y = seen[(sample_id, index)]
            x_m = x - min_x
            y_m = y - min_y
            if x_m < 0 or y_m < 0:
                raise kc.ConvertError(
                    "id %d at time index %d is at (%r, %r), before the header minimum (%r, %r)"
                    % (sample_id, index, x, y, min_x, min_y))
            if x_m > area_x or y_m > area_y:
                raise kc.ConvertError(
                    "id %d at time index %d is at (%r, %r), outside the area %dx%d"
                    % (sample_id, index, x_m, y_m, area_x, area_y))
            rows.append(kt.Row(index + 1, dense[sample_id], kt.to_cm(x_m), kt.to_cm(y_m)))

    with open(args.file, "rb") as fh:
        file_sha = kt.sha256_hex(fh.read())
    model_params = "format=external-movement;interval_s=1;source_sha256=%s" % file_sha
    config_sha = kc.config_sha256(devices, area_x, area_y, sample_count, "one",
                                  "0", "0", "0", "none", model_params)

    meta = kt.TraceMeta(
        area_x=area_x,
        area_y=area_y,
        config_sha256=config_sha,
        devices=devices,
        duration=sample_count,
        generator="one",
        generator_version="1.6.0",
        params="format=external-movement;interval_s=1",
        seed="none",
        source="the-one-c973bfb",
    )
    kc.write_trace(args.out, meta, rows)


def main(argv) -> int:
    parser = argparse.ArgumentParser(
        prog="one2trace.py",
        description="Convert a the ONE external-movement file to a kvtrace 1 trace.")
    parser.add_argument("--file", required=True, help="the ONE external-movement text file")
    parser.add_argument("--out", required=True, help="trace to write")
    parser.add_argument("--area", help="simulation area WxH; default: from the header")
    args = parser.parse_args(argv[1:])
    convert(args)
    return 0


if __name__ == "__main__":
    sys.exit(kc.run(PROG, main, sys.argv))
