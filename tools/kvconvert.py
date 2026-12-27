#!/usr/bin/env python3
"""Shared helpers of the converter tools (`spec/generators/*.md`).

Stdlib only. Every converter (`bonnmotion2trace.py`, `one2trace.py`, `real2trace.py`) reads an
external format, builds `kvtrace_io.Row`s and a `kvtrace_io.TraceMeta`, and writes the trace
through `tools/kvtrace_io.py` — the single writer of the kvtrace bytes (REQ-T-1..REQ-T-12).
Nothing in this module writes trace text itself.

Pieces
    ConvertError              a conversion error: `message`, optional `code`
    TraceError                a kvtrace parse error of an input trace: its message is the
                              REQ-T-15 line and is printed alone (as `kvb2kvt.py` does)
    parse_area(text)          `WxH` -> (W, H), both sides 1..21 474 836 (REQ-T-4)
    metres_text(x_cm)         the midpoint decimal of the quantisation interval of `x_cm`,
                              `(x_cm + 0.5) / 100`, as `%.3f` (see below)
    config_line(...)          the 13-field generator line of REQ-T-10 of a converter trace
    config_sha256(...)        REQ-T-11 SHA-256 of its canonical text
    run(prog, main, argv)     run a tool's `main(argv) -> int`, catching ConvertError

`metres_text` (the round trip)
    A trace position is `x_cm`; the source position it was quantised from is unknown. A
    trace-to-source writer (`trace2bm.py`, `trace2one.py`) writes the midpoint of the
    quantisation interval, `(x_cm + 0.5) / 100` metres, so that `to_cm` of the written decimal
    is exactly `x_cm` again: `100 * (v - floor(v))` is `(x_cm mod 100) + 0.5` within a few
    ulps, never within 0.5 of the next integer. (Writing `x_cm / 100` instead would not round
    trip: e.g. `to_cm(12.34) = 1233`, not 1234.) `tools/test_converters.py` checks the property
    for every `x_cm` in 0..100 000 and on a deterministic sample of the full domain.

`config_sha256`
    The canonical generator config text (REQ-T-11) of a converter trace is the eleven lines of
    `kvtrace_io.canonical_config_text` built from a 13-field line whose fields the converter
    fills from the trace it is writing: `carCount = devices`, `areaX/areaY` = the area,
    `duration` = the trace duration, `radius = 0`, `mobility` = the generator name,
    `minSpeed/maxSpeed/waitTime` = 0 unless the source names them, `seed` = the trace seed,
    `history = -1`, `logFile` empty, and `modelParams` = the converter's own tokens including
    `source_sha256` (or `file_sha256`) of the input. Each converter's docstring states its line.
"""

from __future__ import annotations

import sys

import kvtrace_io as kt


class ConvertError(Exception):
    """A conversion or input error: reported as `prog: [CODE: ]message`, exit code 2."""

    def __init__(self, message: str, code: str = None) -> None:
        self.message = message
        self.code = code
        super().__init__(message)


class TraceError(ConvertError):
    """A kvtrace parse error of an input trace: the message is already the REQ-T-15 line
    `kvtrace: E<nn> line <n>: <detail>`; reported alone, as `kvb2kvt.py` does (REQ-T-23)."""


def parse_area(text: str):
    """`WxH` -> (W, H), both sides integers in 1..21 474 836 (the `area` grammar of REQ-T-4)."""
    left, sep, right = text.partition("x")
    if not sep:
        raise ConvertError("--area must be WxH, was %r" % text)
    values = []
    for side in (left, right):
        digits = side[1:] if side.startswith("-") else side
        if not digits or not digits.isdigit():
            raise ConvertError("--area must be WxH with integer sides, was %r" % text)
        values.append(int(side))
    width, height = values
    if not (1 <= width <= kt.MAX_AREA_SIDE and 1 <= height <= kt.MAX_AREA_SIDE):
        raise ConvertError("--area sides must be in 1..%d, was %r" % (kt.MAX_AREA_SIDE, text))
    return width, height


def metres_text(x_cm: int, area: int = None) -> str:
    """The midpoint of the quantisation interval of `x_cm`, `(x_cm + 0.5) / 100` m, as `%.3f`.

    At the far edge of the area (`x_cm = 100 * area`) the midpoint lies `0.005` m beyond the
    area and outside the domain of `to_cm` when the area is the maximum side; the quantised
    value itself, `x_cm / 100 = area`, is written instead (`to_cm(area) = 100 * area`). The
    same guard applies when `area` is None and the midpoint exceeds `MAX_AREA_SIDE`.
    """
    limit = kt.MAX_AREA_SIDE if area is None else min(area, kt.MAX_AREA_SIDE)
    value = (x_cm + 0.5) / 100.0
    if value > limit:
        value = x_cm / 100.0
    return "%.3f" % value


def config_line(
    car_count: int,
    area_x: int,
    area_y: int,
    duration: int,
    mobility: str,
    min_speed: str,
    max_speed: str,
    wait_time: str,
    seed: str,
    model_params: str,
) -> str:
    """The 13-field generator line of REQ-T-10 for a converter trace (radius 0, history -1)."""
    fields = [
        str(car_count), str(area_x), str(area_y), str(duration), "0", mobility,
        min_speed, max_speed, wait_time, seed, "-1", "", model_params,
    ]
    return ",".join(fields)


def config_sha256(
    car_count: int,
    area_x: int,
    area_y: int,
    duration: int,
    mobility: str,
    min_speed: str,
    max_speed: str,
    wait_time: str,
    seed: str,
    model_params: str,
) -> str:
    """REQ-T-11: SHA-256 of the canonical text of the converter's generator line."""
    line = config_line(car_count, area_x, area_y, duration, mobility, min_speed, max_speed,
                       wait_time, seed, model_params)
    return kt.config_sha256(line)


def check_number(value: str, what: str) -> float:
    """`float(value)` or a ConvertError naming [what]."""
    try:
        return float(value)
    except (TypeError, ValueError):
        raise ConvertError("%s is not a number: %r" % (what, value))


def run(prog: str, main, argv) -> int:
    """Run `main(argv)`; report a ConvertError as `prog: [CODE: ]message` and return 2."""
    try:
        return main(argv)
    except TraceError as exc:
        print(exc.message, file=sys.stderr)
        return 2
    except ConvertError as exc:
        prefix = "%s: %s: " % (prog, exc.code) if exc.code else "%s: " % prog
        print(prefix + exc.message, file=sys.stderr)
        return 2
    except ValueError as exc:  # e.g. kvtrace_io.to_cm outside its domain, check_meta
        print("%s: %s" % (prog, exc), file=sys.stderr)
        return 2


def write_trace(path: str, meta: kt.TraceMeta, rows) -> None:
    """Write a canonical trace through `kvtrace_io.write` (never a second writer)."""
    kt.write(path, meta, rows)
