#!/usr/bin/env python3
"""Tests of tools/prng.py: the known-answer vectors of `spec/prng.md` §7.

TC-64 (SplitMix64 and seeding, §7.1), TC-65 (the draws, §7.2-7.4), TC-66 (`logFixed`, §7.5),
TC-67 (`expFixed`, `exp10`, §7.6) of `spec/conformance.md` §3.4. Every vector is compared as a
bit pattern (16 hex digits), never as a rounded decimal.

Run from the repository root:
    python3 -m unittest discover -s tools -p 'test_*.py'
"""

import subprocess
import sys
import unittest
from pathlib import Path

import prng
from prng import _bits, _from_bits, seed, splitmix64

ROOT = Path(__file__).resolve().parent.parent


def hexbits(x):
    return "%016x" % _bits(x)


class Tp64SplitMixAndSeedingTest(unittest.TestCase):
    """TC-64: prng.md §7.1."""

    def test_splitmix64_step_from_zero(self):
        z = 0
        words = []
        for _ in range(6):
            w, z = splitmix64(z)
            words.append("%016x" % w)
        self.assertEqual(
            [
                "e220a8397b1dcdaf", "6e789e6aa1b965f4", "06c45d188009454f",
                "f88bb8a8724c81ec", "1b39896a51a8749b", "53cb9f0c747ea2ea",
            ],
            words,
        )

    def test_seed_rows(self):
        rows = [
            (0, 0,
             "e220a8397b1dcdaf 6e789e6aa1b965f4 06c45d188009454f f88bb8a8724c81ec",
             "99ec5f36cb75f2b4 bf6e1f784956452a 1a5f849d4933e6e0"),
            (42, 0,
             "bdd732262feb6e95 28efe333b266f103 47526757130f9f52 581ce1ff0e4ae394",
             "15780b2e0c2ec716 6104d9866d113a7e ae17533239e499a1"),
            (12345, 0,
             "22118258a9d111a0 346edce5f713f8ed 1e9a57bc80e6721d 2d160e7e5c3f42ca",
             "be6a36374160d49b 214aaa0637a688c6 f69d16de9954d388"),
            (12345, 1,
             "b36d477d05033a51 10f8953b6955c1b2 4711f5c993488b70 34ba3ae96257bac2",
             "d91db8c20986267a 9d7a27ec2ce4ed93 b5e71d8e434ced42"),
            (42, 2 ** 63,
             "23fc20e9c53267c8 2a0ab8b640027548 d8188343ec363bb9 13f7954593846020",
             "f13c04a0374ed7b1 6d61ff3b0a9f82ec 9237548957b1e53b"),
            (42, 2 ** 63 + 1,
             "2a0ab8b640027548 d8188343ec363bb9 13f7954593846020 12891bf907705ff4",
             "27897842c43fc37c afda7d98fc1d6054 64d297b803c186f3"),
        ]
        for seed64, stream_id, state, outputs in rows:
            stream = seed(seed64, stream_id)
            self.assertEqual(state, " ".join("%016x" % w for w in stream.words()),
                             "state of seed(%d, %d)" % (seed64, stream_id))
            got = " ".join("%016x" % stream.next() for _ in range(3))
            self.assertEqual(outputs, got, "first outputs of seed(%d, %d)" % (seed64, stream_id))

    def test_seed_zero_state_is_never_all_zero(self):
        for seed64 in (0, 1, -1, 2 ** 63, -2 ** 63):
            for stream_id in (0, 1, 2 ** 63, 2 ** 63 + 1):
                self.assertNotEqual((0, 0, 0, 0), seed(seed64, stream_id).words())


class Tp65DrawsTest(unittest.TestCase):
    """TC-65: prng.md §7.2-7.4."""

    def test_uniform01_rows(self):
        rows = [
            (0, 0, ["3fe33d8be6d96ebe", "3fe7edc3ef092ac8", "3fba5f849d4933e0", "3fdaa9653c498b4a"]),
            (42, 0, ["3fb5780b2e0c2ec0", "3fd84136619b444e", "3fe5c2ea66473c93", "3fed9715a8e0766c"]),
            (7, 0, ["3fe66b1f5ee9df2e", "3fd1d70f6593d20a", "3feade3a6932a58f", "3fef65270e63d00e"]),
        ]
        for seed64, stream_id, expected in rows:
            stream = seed(seed64, stream_id)
            got = [hexbits(stream.uniform01()) for _ in range(4)]
            self.assertEqual(expected, got, "uniform01 of seed(%d, %d)" % (seed64, stream_id))

    def test_uniform01_decimals(self):
        decimals = [
            0.6012629994179048, 0.7477740925472398, 0.10301998939503632, 0.4165890778296456,
        ]
        stream = seed(0, 0)
        for value in decimals:
            self.assertEqual(value, stream.uniform01())

    def test_bounded_rows(self):
        rows = [
            (0, 0, 6, [3, 4, 0, 2, 4]),
            (42, 0, 360, [30, 136, 244, 332, 357]),
            (42, 0, 2, [0, 0, 1, 1, 1]),
            (42, 0, 100, [8, 37, 68, 92, 99]),
            (1, 0, 2 ** 31 + 1, [1117629131, 1232882603, 840371773]),
        ]
        for seed64, stream_id, n, expected in rows:
            stream = seed(seed64, stream_id)
            got = [stream.bounded(n) for _ in range(len(expected))]
            self.assertEqual(expected, got, "bounded(%d) of seed(%d, %d)" % (n, seed64, stream_id))

    def test_bounded_rejection_attempts(self):
        # §7.3: n = 2^31 + 1 from seed (1, 0) succeeds in attempts 2, 1, 1: the state after each
        # bounded value is the state after that many next() calls.
        stream = seed(1, 0)
        probe = seed(1, 0)
        for expected, attempts in [(1117629131, 2), (1232882603, 1), (840371773, 1)]:
            self.assertEqual(expected, stream.bounded(2 ** 31 + 1))
            for _ in range(attempts):
                probe.next()
            self.assertEqual(probe.words(), stream.words())

    def test_bounded_n_one(self):
        stream = seed(42, 0)
        probe = seed(42, 0)
        self.assertEqual(0, stream.bounded(1))
        probe.next()
        self.assertEqual(probe.words(), stream.words())

    def test_normal_pair_rows(self):
        rows = [
            (42, 0, "bfe73d2feb0fb377", "bfcb088028693f9c", 2),
            (0, 0, "3fe323a82a4bc9e5", "3ff76a54f2c0effa", 2),
            (6, 0, "bfee438c5d103e21", "bfefac155d40a73f", 12),
        ]
        for seed64, stream_id, exp0, exp1, uniform_calls in rows:
            stream = seed(seed64, stream_id)
            z0, z1 = stream.normal_pair()
            self.assertEqual(exp0, hexbits(z0), "z0 of seed(%d, %d)" % (seed64, stream_id))
            self.assertEqual(exp1, hexbits(z1), "z1 of seed(%d, %d)" % (seed64, stream_id))
            # the state advanced by exactly `uniform_calls` uniform01 draws
            probe = seed(seed64, stream_id)
            for _ in range(uniform_calls):
                probe.uniform01()
            self.assertEqual(probe.words(), stream.words(),
                             "uniform01 calls of normal_pair on seed(%d, %d)" % (seed64, stream_id))

    def test_normal_pair_decimals(self):
        z0, z1 = seed(42, 0).normal_pair()
        self.assertEqual(-0.7262191382447857, z0)
        self.assertEqual(-0.21119691823195985, z1)

    def test_normal_is_the_first_of_the_pair(self):
        stream = seed(42, 0)
        z0 = stream.normal()
        self.assertEqual("bfe73d2feb0fb377", hexbits(z0))
        pair = seed(42, 0)
        pair.normal_pair()
        self.assertEqual(pair.words(), stream.words(), "the state after the whole pair")

    def test_exponential_rows(self):
        stream = seed(42, 0)
        self.assertEqual("4015057d0c703c13", hexbits(stream.exponential(1.0 / 60.0)))
        stream = seed(42, 0)
        self.assertEqual(5.255359835005055, stream.exponential(1.0 / 60.0))
        stream = seed(42, 0)
        self.assertEqual("3fb66c411e559569", hexbits(stream.exponential(1.0)))
        stream = seed(42, 0)
        self.assertEqual(0.08758933058341757, stream.exponential(1.0))


class Tp66LogFixedTest(unittest.TestCase):
    """TC-66: prng.md §7.5, the 20 inputs of logFixed."""

    def test_log_fixed_vectors(self):
        rows = [
            (0x3ff0000000000000, 0x0000000000000000),
            (0x4000000000000000, 0x3fe62e42fefa39ef),
            (0x3fe0000000000000, 0xbfe62e42fefa39ef),
            (0x4024000000000000, 0x40026bb1bbb55516),
            (0x3ff8000000000000, 0x3fd9f323ecbf984c),
            (0x3ff199999999999a, 0x3fb8663f793c46cc),
            (0x3ff0000000000002, 0x3cbffffffffffffe),
            (0x3feffffffffffffe, 0xbcb0000000000001),
            (0x3ff0000080000000, 0x3e9fffff800002ab),
            (0x4000000080000000, 0x3fe62e43fefa35ef),
            (0x0000000000000001, 0xc0874385446d71c3),
            (0x000012688b70e62b, 0xc0864e69394d9508),
            (0x0010000000000000, 0xc086232bdd7abcd2),
            (0x7e37e43c8800759c, 0x4085963447f87fb5),
            (0x3fd5555555555555, 0xbff193ea7aad030b),
            (0x400921fb54442d18, 0x3ff250d048e7a1bd),
            (0x3fe6666666666666, 0xbfd6d3c324e13f50),
            (0x3feccccccccccccd, 0xbfbaf8e8210a415c),
            (0x3ff6666666666666, 0x3fd588c2d913348e),
            (0x3fd0000000000000, 0xbff62e42fefa39ef),
        ]
        self.assertEqual(20, len(rows))
        for input_bits, expected in rows:
            got = _bits(prng.log_fixed(_from_bits(input_bits)))
            self.assertEqual("%016x" % expected, "%016x" % got, "logFixed(input %016x)" % input_bits)

    def test_log_fixed_special_values(self):
        self.assertEqual("-inf", "%g" % prng.log_fixed(0.0))
        self.assertEqual("-inf", "%g" % prng.log_fixed(-0.0))
        self.assertNotEqual(prng.log_fixed(-1.0), prng.log_fixed(-1.0))  # NaN
        self.assertEqual(prng.log_fixed(float("inf")), float("inf"))
        self.assertEqual(0x40026bb1bbb55516, _bits(prng.log_fixed(10.0)))


class Tp67ExpFixedTest(unittest.TestCase):
    """TC-67: prng.md §7.6, the 20 inputs of expFixed and the 4 rows of exp10."""

    def test_exp_fixed_vectors(self):
        rows = [
            (0x0000000000000000, 0x3ff0000000000000),
            (0x3ff0000000000000, 0x4005bf0a8b14576a),
            (0xbff0000000000000, 0x3fd78b56362cef38),
            (0x3fe0000000000000, 0x3ffa61298e1e069c),
            (0xbfe0000000000000, 0x3fe368b2fc6f960a),
            (0x4000000000000000, 0x401d8e64b8d4ddae),
            (0x4024000000000000, 0x40d5829dcf950560),
            (0xc024000000000000, 0x3f07cd79b5647c9a),
            (0x3fd3333333333333, 0x3ff599058c8c1a96),
            (0x4059000000000000, 0x48f3494a9b171bf5),
            (0x4085e00000000000, 0x7f0d945df4f8ec8e),
            (0xc085e00000000000, 0x00d14f2b0fb9307f),
            (0x4086280000000000, 0x7fdd422d2be5dc9b),
            (0xc086200000000000, 0x0017c8ab2288c9ab),
            (0xc086300000000000, 0x00033802fd28b3c3),
            (0x39b4484bfeebc2a0, 0x3ff0000000000000),
            (0x3fd5555555555555, 0x3ff6546db1ba2d13),
            (0x3fe62e42fefa39ef, 0x4000000000000000),
            (0x400921fb54442d18, 0x403724046eb09339),
            (0xc00921fb54442d18, 0x3fa620227b598efa),
        ]
        self.assertEqual(20, len(rows))
        for input_bits, expected in rows:
            got = _bits(prng.exp_fixed(_from_bits(input_bits)))
            self.assertEqual("%016x" % expected, "%016x" % got, "expFixed(input %016x)" % input_bits)

    def test_exp_fixed_special_values(self):
        self.assertEqual(float("inf"), prng.exp_fixed(float("inf")))
        self.assertEqual(0.0, prng.exp_fixed(float("-inf")))
        self.assertNotEqual(prng.exp_fixed(float("nan")), prng.exp_fixed(float("nan")))  # NaN
        self.assertEqual(float("inf"), prng.exp_fixed(1000.0))
        self.assertEqual(0.0, prng.exp_fixed(-1000.0))
        self.assertEqual(1.0, prng.exp_fixed(1e-30))

    def test_exp10_vectors(self):
        rows = [
            (0x3ff0000000000000, 0x4024000000000001),
            (0x3fe0000000000000, 0x40094c583ada5b54),
            (0xbfe0000000000000, 0x3fd43d136248490e),
            (0x4001eb851eb851ec, 0x4065b8f6705c80de),  # 2.24
        ]
        self.assertEqual(0x4001eb851eb851ec, _bits(2.24))
        self.assertEqual(0x40026bb1bbb55516, _bits(prng.LN10))
        for input_bits, expected in rows:
            got = _bits(prng.exp10(_from_bits(input_bits)))
            self.assertEqual("%016x" % expected, "%016x" % got, "exp10(input %016x)" % input_bits)


class CliTest(unittest.TestCase):
    """The `dump` command line used by the Kotlin cross-language test (PrngTest)."""

    def dump(self, *args):
        result = subprocess.run(
            [sys.executable, str(ROOT / "tools" / "prng.py"), "dump"] + [str(a) for a in args],
            cwd=str(ROOT), capture_output=True, text=True,
        )
        return result

    def test_dump_uniform01(self):
        result = self.dump(42, 0, "uniform01", 4)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            ["3fb5780b2e0c2ec0", "3fd84136619b444e", "3fe5c2ea66473c93", "3fed9715a8e0766c"],
            result.stdout.split(),
        )

    def test_dump_bounded_and_exponential(self):
        result = self.dump(42, 0, "bounded", 5, 360)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["30", "136", "244", "332", "357"], result.stdout.split())
        result = self.dump(42, 0, "exponential", 1, "3ff0000000000000")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["3fb66c411e559569"], result.stdout.split())

    def test_dump_normal_pair(self):
        result = self.dump(42, 0, "normal_pair", 1)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["bfe73d2feb0fb377", "bfcb088028693f9c"], result.stdout.split())

    def test_usage_error(self):
        result = self.dump()
        self.assertEqual(2, result.returncode)
        self.assertIn("usage", result.stderr)


if __name__ == "__main__":
    unittest.main()
