#!/usr/bin/env python3
"""Tests of tools/kvb2kvt.py: the binary archival form kvb1 (trace-format.md REQ-T-14), TR5/TC-18.

Run from the repository root:
    python3 -m unittest discover -s tools -p 'test_*.py'
"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import kvtrace_io as kt
import kvb2kvt

ROOT = Path(__file__).resolve().parent.parent
FORMATS = ROOT / "kotlin" / "src" / "test" / "resources" / "formats"
GOLDEN_SHA = "508412c019fc9c5af646842c7e18f47bad046f892e505324265979808282f4d9"


class Kvb1Test(unittest.TestCase):
    def test_tr5_kvb1_round_trip(self):
        golden = (FORMATS / "golden.kvt").read_bytes()
        binary = kvb2kvt.encode(golden)
        self.assertEqual(b"KVB1", binary[:4])
        block_len = int.from_bytes(binary[4:8], "little")
        self.assertEqual(184, block_len)
        self.assertEqual(16, len(binary) - 8 - block_len)  # 8 * devices * duration
        self.assertEqual(8 * 1 * 2, 16)
        self.assertEqual(golden, kvb2kvt.decode(binary))
        self.assertEqual(GOLDEN_SHA, kt.sha256_hex(kvb2kvt.decode(binary)))
        print("TR5/TC-18: kvb1 %d bytes, M=%d, payload 16 bytes, round trip identical"
              % (len(binary), block_len))

    def test_tr5_kvb1_round_trip_valid_corpus(self):
        files = sorted((FORMATS / "valid").glob("*.kvt")) + [FORMATS / "golden.kvt"]
        tested = 0
        for path in files:
            data = path.read_bytes()
            meta = kt.parse_bytes(data)[0]
            if meta.version != 1:
                with self.assertRaises(ValueError, msg=path.name):
                    kvb2kvt.encode(data)
                continue
            binary = kvb2kvt.encode(data)
            self.assertEqual(data, kvb2kvt.decode(binary), path.name)
            tested += 1
        self.assertGreaterEqual(tested, 10)
        print("TR5: %d kvtrace 1 corpus traces encode and decode byte for byte" % tested)

    def test_kvb1_rejects_malformed_input(self):
        golden = (FORMATS / "golden.kvt").read_bytes()
        binary = kvb2kvt.encode(golden)
        with self.assertRaises(ValueError):
            kvb2kvt.decode(b"XVBI" + binary[4:])
        with self.assertRaises(ValueError):
            kvb2kvt.decode(binary[:6])
        with self.assertRaises(ValueError):
            kvb2kvt.decode(binary[:-1])          # one payload byte missing
        with self.assertRaises(ValueError):
            kvb2kvt.decode(binary + b"\x00")     # one payload byte too many
        with self.assertRaises(ValueError):
            kvb2kvt.decode(b"KVB1" + (10 ** 9).to_bytes(4, "little") + binary[8:])
        block_len = int.from_bytes(binary[4:8], "little")
        with self.assertRaises(ValueError):
            kvb2kvt.decode(binary[:8] + binary[8:8 + block_len - 1] + binary[8 + block_len:])
        # a negative coordinate is not a canonical kvtrace 1 coordinate
        bad = bytearray(binary)
        bad[8 + block_len: 8 + block_len + 4] = (-1).to_bytes(4, "little", signed=True)
        with self.assertRaises(kt.KvTraceError):
            kvb2kvt.decode(bytes(bad))

    def test_cli_encode_and_decode(self):
        with tempfile.TemporaryDirectory() as tmp:
            golden = FORMATS / "golden.kvt"
            kvb = Path(tmp) / "golden.kvb1"
            text = Path(tmp) / "golden.kvt"
            result = subprocess.run(
                [sys.executable, str(ROOT / "tools" / "kvb2kvt.py"), str(golden), str(kvb)],
                cwd=str(ROOT), capture_output=True, text=True,
            )
            self.assertEqual(0, result.returncode, result.stderr)
            result = subprocess.run(
                [sys.executable, str(ROOT / "tools" / "kvb2kvt.py"), str(kvb), str(text)],
                cwd=str(ROOT), capture_output=True, text=True,
            )
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(golden.read_bytes(), text.read_bytes())
            bad = FORMATS / "errors" / "e05-dt-2.kvt"
            result = subprocess.run(
                [sys.executable, str(ROOT / "tools" / "kvb2kvt.py"), str(bad), str(Path(tmp) / "x.kvb1")],
                cwd=str(ROOT), capture_output=True, text=True,
            )
            self.assertEqual(2, result.returncode)
            self.assertTrue(result.stderr.startswith("kvtrace: E05 line 5: "), result.stderr)
            result = subprocess.run(
                [sys.executable, str(ROOT / "tools" / "kvb2kvt.py")],
                cwd=str(ROOT), capture_output=True, text=True,
            )
            self.assertEqual(2, result.returncode)
            self.assertIn("usage", result.stderr)


if __name__ == "__main__":
    unittest.main()
