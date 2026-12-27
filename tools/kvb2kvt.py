#!/usr/bin/env python3
"""Convert between a `kvtrace 1` text trace and the binary archival form `kvb1`.

Normative definition: `spec/trace-format.md` REQ-T-14. The engine reads the text form
only; `kvb1` is a storage form of a `kvtrace 1` trace (never of `kvtrace 2`).

kvb1, little-endian:
    magic  KVB1                      4 bytes
    M      u32                       length of the metadata block
    block  M bytes                   the metadata lines, then the column header and LF
    records N*T records of 8 bytes   two two's-complement i32 (x_cm, y_cm), in the row order of
                                     REQ-T-7; t and id are implicit: index = (t-1)*N + id

Command line
    python3 tools/kvb2kvt.py IN OUT
        IN starting with the magic KVB1 is decoded to canonical text; anything else is parsed as
        kvtrace 1 text, validated, and encoded to kvb1. Exit 0 on success; exit 2 with one stderr
        line on any error (a parse error is the `kvtrace: E<nn> line <n>: <detail>` line).
"""

from __future__ import annotations

import struct
import sys

import kvtrace_io

MAGIC = b"KVB1"


def encode(trace_bytes: bytes) -> bytes:
    """`kvtrace 1` text -> kvb1 bytes. Raises ValueError or kvtrace_io.KvTraceError."""
    meta, rows = kvtrace_io.parse_bytes(trace_bytes)
    if meta.version != 1:
        raise ValueError(
            "kvb1 is the binary form of kvtrace 1 only (REQ-T-14); the input is kvtrace %d" % meta.version
        )
    header = kvtrace_io.HEADER_V1.encode("ascii")
    prefix = b"kvtrace 1\n"
    pos = trace_bytes.find(b"\n" + header + b"\n")
    if pos < 0:
        raise ValueError("the column header line was not found")
    block = trace_bytes[len(prefix): pos + 2 + len(header)]
    payload = bytearray()
    for row in rows:
        payload += struct.pack("<ii", row.x_cm, row.y_cm)
    return MAGIC + struct.pack("<I", len(block)) + block + bytes(payload)


def decode(data: bytes) -> bytes:
    """kvb1 bytes -> canonical `kvtrace 1` text. Raises ValueError or kvtrace_io.KvTraceError."""
    if len(data) < 8 or data[:4] != MAGIC:
        raise ValueError("not a kvb1 file: bad magic")
    (block_len,) = struct.unpack_from("<I", data, 4)
    if 8 + block_len > len(data):
        raise ValueError(
            "truncated kvb1: the metadata length %d exceeds the %d bytes of the file" % (block_len, len(data))
        )
    block = data[8: 8 + block_len]
    payload = data[8 + block_len:]
    if not block.endswith(kvtrace_io.HEADER_V1.encode("ascii") + b"\n"):
        raise ValueError("the kvb1 metadata block does not end with the column header")
    meta = kvtrace_io.parse_header(b"kvtrace 1\n" + block)
    total = meta.devices * meta.duration
    if len(payload) != 8 * total:
        raise ValueError(
            "kvb1 payload is %d bytes, expected 8 * %d * %d = %d" % (len(payload), meta.devices, meta.duration, 8 * total)
        )
    text = bytearray(b"kvtrace 1\n" + block)
    for idx in range(total):
        x, y = struct.unpack_from("<ii", payload, 8 * idx)
        t = idx // meta.devices + 1
        rid = idx % meta.devices
        text += ("%d,%d,%d,%d\n" % (t, rid, x, y)).encode("ascii")
    parsed_meta, rows = kvtrace_io.parse_bytes(bytes(text))
    return kvtrace_io.render(parsed_meta, rows).encode("ascii")


def main(argv) -> int:
    if len(argv) != 3:
        sys.stderr.write("usage: kvb2kvt.py IN OUT\n")
        return 2
    src, dst = argv[1], argv[2]
    with open(src, "rb") as fh:
        data = fh.read()
    try:
        out = decode(data) if data[:4] == MAGIC else encode(data)
    except kvtrace_io.KvTraceError as exc:
        print(str(exc), file=sys.stderr)
        return 2
    except ValueError as exc:
        print("kvb2kvt: %s" % exc, file=sys.stderr)
        return 2
    with open(dst, "wb") as fh:
        fh.write(out)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
