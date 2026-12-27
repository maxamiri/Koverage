#!/usr/bin/env python3
"""Reader, writer and hashing helpers for the trace formats kvtrace 1 and kvtrace 2.

Normative definition: `spec/trace-format.md` (§1–§7 kvtrace 1, §8 kvtrace 2) and
`spec/conformance.md` §2. Stdlib only. Byte-identical to the Kotlin `KvTrace.kt`
(io.github.maxamiri): the same metadata lines, the same rows, the same `to_cm`, the same
canonical generator config, the same `config_sha256` and the same parse errors (code and line).

Public API
    KvTraceError            a strict-parser error (REQ-T-15): code, line, detail
    TraceMeta, Row          the metadata block; one data row (reach_cm is None in kvtrace 1)
    to_cm(x)                REQ-T-9 quantisation of a position in metres to centimetres
    canonical_config_text, config_sha256, params_string   REQ-T-10, REQ-T-11, REQ-T-5
    sha256_hex(data)        lower-case hex SHA-256
    read(path), parse_bytes(data), parse_header(data)      strict reader (REQ-T-15)
    render(meta, rows), write(path, meta, rows), TraceWriter   canonical writer
    metadata_lines(meta), block_text(meta), header_line(version), check_meta(meta)

Command line
    python3 tools/kvtrace_io.py check FILE      validate; exit 0, or exit 2 with the E-line
    python3 tools/kvtrace_io.py sha256 FILE     print the SHA-256 of the file
    python3 tools/kvtrace_io.py rewrite IN OUT  read IN and write the canonical text to OUT
"""

from __future__ import annotations

import dataclasses
import hashlib
import math
import sys
from typing import Dict, Iterator, List, Optional, Sequence, Tuple

MAX_AREA_SIDE = 21474836
MAX_REACH_CM = 100_000_000
MAX_COUNT = 999_999_999
HEADER_V1 = "t,id,x_cm,y_cm"
HEADER_V2 = "t,id,x_cm,y_cm,reach_cm"
REACH_MODELS = frozenset(("QuasiUnitDisk", "LogDistance", "Fading", "Industrial24"))
NO_REACH = -1

_REQUIRED_V1 = (
    "area", "config_sha256", "devices", "dt", "duration",
    "generator", "generator_version", "params", "seed",
)
_REQUIRED_V2 = (
    "area", "config_sha256", "devices", "dt", "duration",
    "generator", "generator_version", "params", "reach_model", "seed",
)
_OPTIONAL = ("pool_sha256", "rng", "source")
_HEX_DIGITS = "0123456789abcdef"


class KvTraceError(Exception):
    """A strict-parser error of REQ-T-15: `E<nn>` [code] on 1-based [line], with [detail].

    `str(error)` is the stderr line `kvtrace: E<nn> line <n>: <detail>`.
    """

    def __init__(self, code: str, line: int, detail: str) -> None:
        self.code = code
        self.line = line
        self.detail = detail
        super().__init__("kvtrace: %s line %d: %s" % (code, line, detail))


@dataclasses.dataclass(frozen=True)
class TraceMeta:
    """The metadata block of a trace (trace-format.md §2, REQ-T-4).

    The nine required keys, the optional `pool_sha256`, `rng`, `source`, and `reach_model`,
    which is required in kvtrace 2 and forbidden in kvtrace 1 (REQ-T-21).
    """

    area_x: int
    area_y: int
    config_sha256: str
    devices: int
    duration: int
    generator: str
    generator_version: str
    params: str
    seed: str
    version: int = 1
    dt: int = 1
    pool_sha256: Optional[str] = None
    reach_model: Optional[str] = None
    rng: Optional[str] = None
    source: Optional[str] = None

    @property
    def area(self) -> str:
        """The `area` value `WxL`, in metres."""
        return "%dx%d" % (self.area_x, self.area_y)


@dataclasses.dataclass(frozen=True)
class Row:
    """One data row; `reach_cm` is None in kvtrace 1."""

    t: int
    id: int
    x_cm: int
    y_cm: int
    reach_cm: Optional[int] = None


# ---------------------------------------------------------------------------------------------
# Grammar (trace-format.md §2)


def _is_ascii_digits(value: str) -> bool:
    return bool(value) and all("0" <= c <= "9" for c in value)


def _is_area(value: str) -> bool:
    left, sep, right = value.partition("x")
    if not sep:
        return False
    for side in (left, right):
        if not _is_ascii_digits(side) or len(side) > 8 or side[0] == "0":
            return False
    return int(left) <= MAX_AREA_SIDE and int(right) <= MAX_AREA_SIDE


def _is_hex64(value: str) -> bool:
    return len(value) == 64 and all(c in _HEX_DIGITS for c in value)


def _is_count(value: str) -> bool:
    if value == "0":
        return True
    return 1 <= len(value) <= 9 and value[0] != "0" and _is_ascii_digits(value)


def _is_chars(value: str, allowed: str, max_len: int) -> bool:
    return 1 <= len(value) <= max_len and all(c in allowed for c in value)


_GENERATOR_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._-"
_VERSION_CHARS = _GENERATOR_CHARS + "+"
_SOURCE_CHARS = _GENERATOR_CHARS + ":+/"


def _is_seed(value: str) -> bool:
    if value == "none":
        return True
    digits = value[1:] if value.startswith("-") else value
    if digits == "0":
        return True
    return bool(digits) and digits[0] != "0" and _is_ascii_digits(digits)


def _is_params_key(key: str) -> bool:
    if not key or not key[0].isalpha() or not key[0].isascii():
        return False
    return all((c.isalnum() and c.isascii()) or c == "_" for c in key)


def params_token_error(token: str) -> Optional[str]:
    """None if [token] is a `key=value` token of the params grammar (REQ-T-5), else a reason."""
    if "=" not in token:
        return "params token %r has no '='" % token
    key, _, value = token.partition("=")
    if not key or not value:
        return "params token %r has an empty key or value" % token
    if not _is_params_key(key):
        return "params key %r does not match [A-Za-z][A-Za-z0-9_]*" % key
    for c in value:
        if not (0x21 <= ord(c) <= 0x7E) or c in ";=":
            return "params value of %r has a character outside printable ASCII, or ';' or '='" % key
    return None


def params_valid(params: str) -> bool:
    """True iff [params] is empty or satisfies the params grammar (REQ-T-5)."""
    if params == "":
        return True
    previous = None
    for token in params.split(";"):
        if params_token_error(token) is not None:
            return False
        key = token.partition("=")[0]
        if previous is not None and key <= previous:
            return False
        previous = key
    return True


def required_keys(version: int) -> Tuple[str, ...]:
    """The required metadata keys of [version] in canonical order (REQ-T-4, REQ-T-21)."""
    return _REQUIRED_V1 if version == 1 else _REQUIRED_V2


def allowed_keys(version: int) -> frozenset:
    """The metadata keys a trace of [version] may contain."""
    return frozenset(required_keys(version) + _OPTIONAL)


def header_line(version: int) -> str:
    """The column header line of [version] (REQ-T-6, REQ-T-20)."""
    if version not in (1, 2):
        raise ValueError("version must be 1 or 2, was %r" % (version,))
    return HEADER_V1 if version == 1 else HEADER_V2


def version_line(version: int) -> str:
    """The version line of [version] (REQ-T-2)."""
    if version not in (1, 2):
        raise ValueError("version must be 1 or 2, was %r" % (version,))
    return "kvtrace %d" % version


def value_error(key: str, value: str, version: int) -> Optional[str]:
    """None if [value] satisfies the grammar of [key] in a trace of [version], else a reason (E05)."""
    if key == "area":
        return None if _is_area(value) else "area must be WxL with W and L in 1..%d, was %r" % (
            MAX_AREA_SIDE, value)
    if key in ("config_sha256", "pool_sha256"):
        return None if _is_hex64(value) else "%s must be 64 lower-case hex digits" % key
    if key in ("devices", "duration"):
        return None if _is_count(value) else "%s must be 0 or a canonical decimal <= %d" % (
            key, MAX_COUNT)
    if key == "dt":
        return None if value == "1" else "dt must be 1, was %r" % value
    if key == "generator":
        return None if _is_chars(value, _GENERATOR_CHARS, 64) else (
            "generator: bad characters or length: %r" % value)
    if key == "generator_version":
        return None if _is_chars(value, _VERSION_CHARS, 32) else (
            "generator_version: bad characters or length: %r" % value)
    if key == "params":
        return None if params_valid(value) else "params: bad grammar or unsorted keys: %r" % value
    if key == "seed":
        return None if _is_seed(value) else (
            "seed must be a decimal integer, -decimal, or none: %r" % value)
    if key == "rng":
        return None if _is_chars(value, _VERSION_CHARS, 32) else (
            "rng: bad characters or length: %r" % value)
    if key == "source":
        return None if _is_chars(value, _SOURCE_CHARS, 64) else (
            "source: bad characters or length: %r" % value)
    if key == "reach_model":
        if version == 2 and value in REACH_MODELS:
            return None
        return "reach_model must be one of %s, was %r" % (sorted(REACH_MODELS), value)
    return "unknown metadata key %r" % key


def check_meta(meta: TraceMeta) -> None:
    """Raise ValueError if the writer could not render [meta] as a valid trace."""
    if meta.version not in (1, 2):
        raise ValueError("version must be 1 or 2, was %r" % (meta.version,))
    if not (1 <= meta.area_x <= MAX_AREA_SIDE and 1 <= meta.area_y <= MAX_AREA_SIDE):
        raise ValueError("area must be WxL with W and L in 1..%d, was %s" % (MAX_AREA_SIDE, meta.area))
    if not _is_hex64(meta.config_sha256):
        raise ValueError("config_sha256 must be 64 lower-case hex digits")
    if not 0 <= meta.devices <= MAX_COUNT:
        raise ValueError("devices must be in 0..%d, was %r" % (MAX_COUNT, meta.devices))
    if meta.dt != 1:
        raise ValueError("dt must be 1, was %r" % (meta.dt,))
    if not 0 <= meta.duration <= MAX_COUNT:
        raise ValueError("duration must be in 0..%d, was %r" % (MAX_COUNT, meta.duration))
    if not _is_chars(meta.generator, _GENERATOR_CHARS, 64):
        raise ValueError("generator: bad characters or length: %r" % meta.generator)
    if not _is_chars(meta.generator_version, _VERSION_CHARS, 32):
        raise ValueError("generator_version: bad characters or length: %r" % meta.generator_version)
    if not params_valid(meta.params):
        raise ValueError("params: bad grammar or unsorted keys: %r" % meta.params)
    if not _is_seed(meta.seed):
        raise ValueError("seed must be a decimal integer, -decimal, or none: %r" % meta.seed)
    if meta.version == 1:
        if meta.reach_model is not None:
            raise ValueError("a kvtrace 1 file must not carry reach_model")
    else:
        if meta.reach_model is None:
            raise ValueError("a kvtrace 2 file needs reach_model")
        if meta.reach_model not in REACH_MODELS:
            raise ValueError("reach_model must be one of %s, was %r" % (
                sorted(REACH_MODELS), meta.reach_model))
    if meta.pool_sha256 is not None and not _is_hex64(meta.pool_sha256):
        raise ValueError("pool_sha256 must be 64 lower-case hex digits")
    if meta.rng is not None and not _is_chars(meta.rng, _VERSION_CHARS, 32):
        raise ValueError("rng: bad characters or length: %r" % meta.rng)
    if meta.source is not None and not _is_chars(meta.source, _SOURCE_CHARS, 64):
        raise ValueError("source: bad characters or length: %r" % meta.source)


# ---------------------------------------------------------------------------------------------
# Quantisation, canonical config, params, SHA-256 (trace-format.md §3, §4)


def to_cm(x: float) -> int:
    """REQ-T-9: `100*floor(x) + min(99, floor(100*(x - floor(x))))` in IEEE 754 double."""
    if not (0.0 <= x <= MAX_AREA_SIDE):
        raise ValueError("to_cm: x outside 0..%d: %r" % (MAX_AREA_SIDE, x))
    whole = math.floor(x)
    fraction = x - whole
    return 100 * whole + min(99, math.floor(100.0 * fraction))


def sha256_hex(data: bytes) -> str:
    """Lower-case hex SHA-256 of [data]."""
    return hashlib.sha256(data).hexdigest()


def config_fields(line: str) -> List[str]:
    """The 12 or 13 trimmed CSV fields of a generator line (REQ-T-10)."""
    parts = [p.strip() for p in line.split(",")]
    if len(parts) not in (12, 13):
        raise ValueError("a generator line has 12 or 13 comma-separated fields, was %d" % len(parts))
    return parts


def canonical_config_text(line: str) -> str:
    """The canonical generator config text of REQ-T-11 (eleven lines, each ending in LF)."""
    f = config_fields(line)
    model_params = f[12] if len(f) > 12 else ""
    return (
        "koverage-generator-config v1\n"
        "areaX=%s\n" % f[1] +
        "areaY=%s\n" % f[2] +
        "carCount=%s\n" % f[0] +
        "duration=%s\n" % f[3] +
        "maxSpeed=%s\n" % f[7] +
        "minSpeed=%s\n" % f[6] +
        "mobility=%s\n" % f[5] +
        "modelParams=%s\n" % model_params +
        "seed=%s\n" % f[9] +
        "waitTime=%s\n" % f[8]
    )


def config_sha256(line: str) -> str:
    """REQ-T-11: lower-case hex SHA-256 of the UTF-8 bytes of canonical_config_text(line)."""
    return sha256_hex(canonical_config_text(line).encode("utf-8"))


def params_string(line: str) -> str:
    """REQ-T-5: minSpeed, maxSpeed, waitTime and the 13th-column tokens, sorted by key.

    A duplicate key after the merge is an error (ValueError); the values are the literal text.
    """
    f = config_fields(line)
    # REQ-T-5: the merge is not applied when generator is `hand`; its params is empty.
    if f[5] == "hand":
        return ""
    entries = [("minSpeed", f[6]), ("maxSpeed", f[7]), ("waitTime", f[8])]
    if len(f) > 12 and f[12] != "":
        for token in f[12].split(";"):
            if "=" not in token:
                raise ValueError("bad modelParams token %r" % token)
            key, _, value = token.partition("=")
            if not key or not value:
                raise ValueError("bad modelParams token %r" % token)
            entries.append((key, value))
    entries.sort(key=lambda kv: kv[0])
    for i, (key, value) in enumerate(entries):
        reason = params_token_error("%s=%s" % (key, value))
        if reason is not None:
            raise ValueError("bad params token %r: %s" % ("%s=%s" % (key, value), reason))
        if i > 0 and entries[i - 1][0] == key:
            raise ValueError("duplicate params key %r" % key)
    return ";".join("%s=%s" % kv for kv in entries)


# ---------------------------------------------------------------------------------------------
# Canonical text


def metadata_lines(meta: TraceMeta) -> List[str]:
    """The metadata lines of [meta] in canonical key order (REQ-T-4)."""
    lines = [
        "area=%s" % meta.area,
        "config_sha256=%s" % meta.config_sha256,
        "devices=%d" % meta.devices,
        "dt=%d" % meta.dt,
        "duration=%d" % meta.duration,
        "generator=%s" % meta.generator,
        "generator_version=%s" % meta.generator_version,
        "params=%s" % meta.params,
    ]
    if meta.pool_sha256 is not None:
        lines.append("pool_sha256=%s" % meta.pool_sha256)
    if meta.reach_model is not None:
        lines.append("reach_model=%s" % meta.reach_model)
    if meta.rng is not None:
        lines.append("rng=%s" % meta.rng)
    lines.append("seed=%s" % meta.seed)
    if meta.source is not None:
        lines.append("source=%s" % meta.source)
    return lines


def block_text(meta: TraceMeta) -> str:
    """The metadata lines and the column header, each ending in LF (the M bytes of kvb1, REQ-T-14)."""
    return "".join(line + "\n" for line in metadata_lines(meta)) + header_line(meta.version) + "\n"


def render(meta: TraceMeta, rows: Sequence[Row]) -> str:
    """The canonical text of a trace, starting at the version line (REQ-T-3)."""
    check_meta(meta)
    out = [version_line(meta.version) + "\n", block_text(meta)]
    for row in rows:
        if meta.version == 1:
            if row.reach_cm is not None:
                raise ValueError("a kvtrace 1 row has no reach_cm")
            out.append("%d,%d,%d,%d\n" % (row.t, row.id, row.x_cm, row.y_cm))
        else:
            if row.reach_cm is None:
                raise ValueError("a kvtrace 2 row needs reach_cm")
            out.append("%d,%d,%d,%d,%d\n" % (row.t, row.id, row.x_cm, row.y_cm, row.reach_cm))
    return "".join(out)


def write(path, meta: TraceMeta, rows: Sequence[Row]) -> None:
    """Write the canonical text of [meta] and [rows] to [path]."""
    data = render(meta, rows).encode("ascii")
    with open(path, "wb") as fh:
        fh.write(data)


class TraceWriter:
    """Streaming writer of kvtrace 1 and kvtrace 2 (the mirror of `KvTraceWriter`).

    The constructor writes the version line, the metadata lines and the column header; `row`
    writes one data row in canonical order; `close` checks that exactly `devices * duration`
    rows were written. A row out of order, out of the area, or with the wrong reach column is
    rejected with ValueError.
    """

    def __init__(self, path, meta: TraceMeta) -> None:
        check_meta(meta)
        self._meta = meta
        self._total = meta.devices * meta.duration
        self._rows = 0
        self._fh = open(path, "wb")
        self._fh.write((version_line(meta.version) + "\n" + block_text(meta)).encode("ascii"))

    def row(self, t: int, id: int, x_cm: int, y_cm: int, reach_cm: Optional[int] = None) -> None:
        meta = self._meta
        if meta.devices == 0 or meta.duration == 0:
            raise ValueError("the trace has an empty data block")
        if self._rows >= self._total:
            raise ValueError("more than %d rows" % self._total)
        expected_t = self._rows // meta.devices + 1
        expected_id = self._rows % meta.devices
        if (t, id) != (expected_t, expected_id):
            raise ValueError("row %d must be t=%d, id=%d, was t=%d, id=%d" % (
                self._rows, expected_t, expected_id, t, id))
        if not 0 <= x_cm <= 100 * meta.area_x:
            raise ValueError("x_cm=%d outside 0..%d" % (x_cm, 100 * meta.area_x))
        if not 0 <= y_cm <= 100 * meta.area_y:
            raise ValueError("y_cm=%d outside 0..%d" % (y_cm, 100 * meta.area_y))
        if meta.version == 1:
            if reach_cm is not None:
                raise ValueError("a kvtrace 1 row has no reach_cm")
            text = "%d,%d,%d,%d\n" % (t, id, x_cm, y_cm)
        else:
            if reach_cm is None or not 0 <= reach_cm <= MAX_REACH_CM:
                raise ValueError("reach_cm %r outside 0..%d" % (reach_cm, MAX_REACH_CM))
            text = "%d,%d,%d,%d,%d\n" % (t, id, x_cm, y_cm, reach_cm)
        self._fh.write(text.encode("ascii"))
        self._rows += 1

    def close(self) -> None:
        self._fh.flush()
        self._fh.close()
        if self._rows != self._total:
            raise ValueError("the trace has %d rows, expected %d" % (self._rows, self._total))

    def __enter__(self) -> "TraceWriter":
        return self

    def __exit__(self, exc_type, exc, tb) -> None:
        if exc_type is not None:
            self._fh.close()  # do not mask the error of the with-block with the row-count check
            return
        self.close()


# ---------------------------------------------------------------------------------------------
# Strict reader (REQ-T-15)


def _check_bytes(data: bytes, start: int, end: int, lineno: int) -> None:
    for i in range(start, end):
        b = data[i]
        if b == 0x0D:
            raise KvTraceError("E01", lineno, "CR (0x0D)")
        if b < 0x20 or b > 0x7E:
            raise KvTraceError("E01", lineno, "byte 0x%02x is not ASCII text" % b)


def _iter_lines(data: bytes) -> Iterator[Tuple[int, str]]:
    """Yield (line number, line) of REQ-T-1 bytes; E01 on the first violating byte."""
    if not data:
        raise KvTraceError("E01", 1, "empty file: no final LF")
    lineno = 0
    i = 0
    size = len(data)
    while i < size:
        j = data.find(b"\n", i)
        if j < 0:
            lineno += 1
            _check_bytes(data, i, size, lineno)
            raise KvTraceError("E01", lineno, "the file does not end with LF")
        lineno += 1
        _check_bytes(data, i, j, lineno)
        yield lineno, data[i:j].decode("ascii")
        i = j + 1


def _canonical_decimal(field: str, lineno: int) -> int:
    """A canonical decimal integer of REQ-T-7, as an int; >18 digits saturate like Kotlin Long.MAX_VALUE."""
    if field == "" or (len(field) > 1 and field[0] == "0") or not _is_ascii_digits(field):
        raise KvTraceError("E07", lineno, "not a canonical decimal integer: %r" % field)
    if len(field) > 18:
        return (1 << 63) - 1
    return int(field)


def _parse(data: bytes, need_rows: bool = True) -> Tuple[TraceMeta, List[Row], int]:
    lines = _iter_lines(data)
    first = next(lines, None)
    if first is None:
        raise KvTraceError("E01", 1, "empty file: no final LF")
    _, line1 = first
    if line1 == "kvtrace 1":
        version = 1
    elif line1 == "kvtrace 2":
        version = 2
    else:
        raise KvTraceError("E02", 1, "line 1 must be 'kvtrace 1' or 'kvtrace 2', was %r" % line1)
    header = header_line(version)
    required = required_keys(version)
    allowed = allowed_keys(version)
    seen: Dict[str, str] = {}
    last_key: Optional[str] = None
    lineno = 1
    header_seen = False
    for lineno, line in lines:
        if "=" not in line:
            if "," in line:
                missing = next((k for k in required if k not in seen), None)
                if missing is not None:
                    raise KvTraceError("E04", lineno, "missing required metadata key %r" % missing)
                if line != header:
                    raise KvTraceError("E06", lineno, "column header must be %r, was %r" % (header, line))
                header_seen = True
                break
            raise KvTraceError("E03", lineno, "metadata line has no '=': %r" % line)
        key, _, value = line.partition("=")
        if key not in allowed:
            raise KvTraceError("E03", lineno, "metadata key %r is not allowed in kvtrace %d" % (key, version))
        if key in seen:
            raise KvTraceError("E03", lineno, "duplicate metadata key %r" % key)
        if last_key is not None and key < last_key:
            raise KvTraceError("E03", lineno, "metadata key %r is not in ASCII-ascending order" % key)
        reason = value_error(key, value, version)
        if reason is not None:
            raise KvTraceError("E05", lineno, reason)
        seen[key] = value
        last_key = key
    if not header_seen:
        lineno = lineno + 1
        missing = next((k for k in required if k not in seen), None)
        if missing is not None:
            raise KvTraceError("E04", lineno, "missing required metadata key %r" % missing)
        raise KvTraceError("E06", lineno, "the file ends before the column header")

    area = seen["area"]
    w, _, l = area.partition("x")
    meta = TraceMeta(
        area_x=int(w),
        area_y=int(l),
        config_sha256=seen["config_sha256"],
        devices=int(seen["devices"]),
        duration=int(seen["duration"]),
        generator=seen["generator"],
        generator_version=seen["generator_version"],
        params=seen["params"],
        seed=seen["seed"],
        version=version,
        dt=1,
        pool_sha256=seen.get("pool_sha256"),
        reach_model=seen.get("reach_model"),
        rng=seen.get("rng"),
        source=seen.get("source"),
    )
    if not need_rows:
        return meta, [], lineno

    devices = meta.devices
    duration = meta.duration
    total = devices * duration
    max_x = 100 * meta.area_x
    max_y = 100 * meta.area_y
    rows: List[Row] = []
    r = 0
    prev_t = 0
    prev_id = -1
    need = 4 if version == 1 else 5
    for lineno, line in lines:
        fields = line.split(",")
        if len(fields) != need:
            raise KvTraceError("E07", lineno, "a data row has %d comma-separated integers, found %d fields"
                               % (need, len(fields)))
        t = _canonical_decimal(fields[0], lineno)
        rid = _canonical_decimal(fields[1], lineno)
        x = _canonical_decimal(fields[2], lineno)
        y = _canonical_decimal(fields[3], lineno)
        reach = _canonical_decimal(fields[4], lineno) if version == 2 else NO_REACH
        if r >= total:
            raise KvTraceError("E12", lineno, "data continues after the expected last row")
        if t < 1 or t > duration:
            raise KvTraceError("E08", lineno, "t=%d is outside 1..%d" % (t, duration))
        if r > 0 and (t < prev_t or (t == prev_t and rid <= prev_id)):
            raise KvTraceError("E08", lineno, "rows are not in ascending (t, id) order: (%d,%d) then (%d,%d)"
                               % (prev_t, prev_id, t, rid))
        if rid >= devices:
            raise KvTraceError("E10", lineno, "id %d >= devices %d" % (rid, devices))
        expected_t = r // devices + 1
        expected_id = r % devices
        if (t, rid) != (expected_t, expected_id):
            raise KvTraceError("E09", lineno, "missing row: expected (t=%d, id=%d), found (t=%d, id=%d)"
                               % (expected_t, expected_id, t, rid))
        if x > max_x or y > max_y:
            raise KvTraceError("E11", lineno, "x_cm=%d, y_cm=%d outside the area (%d x %d cm)"
                               % (x, y, max_x, max_y))
        if version == 2 and reach > MAX_REACH_CM:
            raise KvTraceError("E13", lineno, "reach_cm=%d > %d" % (reach, MAX_REACH_CM))
        rows.append(Row(t, rid, x, y, reach if version == 2 else None))
        prev_t, prev_id = t, rid
        r += 1
    if r < total:
        raise KvTraceError("E09", lineno + 1, "the trace has %d rows, expected %d" % (r, total))
    return meta, rows, lineno


def parse_bytes(data: bytes) -> Tuple[TraceMeta, List[Row]]:
    """Parse a trace from its bytes; returns (meta, rows). Raises KvTraceError on the first error."""
    meta, rows, _ = _parse(data, True)
    return meta, rows


def parse_text(text: str) -> Tuple[TraceMeta, List[Row]]:
    """Parse a trace from its text (UTF-8 encoded first, so non-ASCII text is E01)."""
    return parse_bytes(text.encode("utf-8"))


def parse_header(data: bytes) -> TraceMeta:
    """Parse line 1, the metadata block and the column header only (the data block is not read)."""
    meta, _, _ = _parse(data, False)
    return meta


def read(path) -> Tuple[TraceMeta, List[Row]]:
    """Read a trace file; returns (meta, rows)."""
    with open(path, "rb") as fh:
        data = fh.read()
    return parse_bytes(data)


# ---------------------------------------------------------------------------------------------
# Command line


_USAGE = (
    "usage: kvtrace_io.py check FILE\n"
    "       kvtrace_io.py sha256 FILE\n"
    "       kvtrace_io.py rewrite IN OUT\n"
)


def main(argv: Sequence[str]) -> int:
    args = list(argv[1:])
    if len(args) == 2 and args[0] == "check":
        try:
            with open(args[1], "rb") as fh:
                data = fh.read()
            _, rows = parse_bytes(data)
        except KvTraceError as exc:
            print(str(exc), file=sys.stderr)
            return 2
        print("ok %d bytes %s rows %d" % (len(data), sha256_hex(data), len(rows)))
        return 0
    if len(args) == 2 and args[0] == "sha256":
        with open(args[1], "rb") as fh:
            data = fh.read()
        print(sha256_hex(data))
        return 0
    if len(args) == 3 and args[0] == "rewrite":
        try:
            with open(args[1], "rb") as fh:
                data = fh.read()
            meta, rows = parse_bytes(data)
        except KvTraceError as exc:
            print(str(exc), file=sys.stderr)
            return 2
        out = render(meta, rows).encode("ascii")
        with open(args[2], "wb") as fh:
            fh.write(out)
        print("wrote %s rows=%d sha256=%s" % (args[2], len(rows), sha256_hex(out)))
        return 0
    sys.stderr.write(_USAGE)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
