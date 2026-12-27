#!/usr/bin/env python3
"""The pseudo-random layer of `spec/prng.md` (section 2-4), in Python.

The Kotlin twin is `kotlin/src/main/kotlin/io/github/maxamiri/Prng.kt`; the API here is the same in
snake_case. The module is stdlib only.

    xoshiro256** (DEF-P-1)   class Xoshiro256StarStar: next(), uniform01(), bounded(n),
                             normal_pair(), normal(), exponential(rate)
    SplitMix64 (DEF-P-2)     splitmix64(z) -> (w, z'), seed(seed64, stream_id)
    logFixed (DEF-P-8)       log_fixed(x)      transcription of fdlibm 5.3 e_log.c 1.3
    expFixed (DEF-P-9)       exp_fixed(x)      transcription of fdlibm 5.3 e_exp.c 1.6
    exp10 (DEF-P-10)         exp10(x)

The elementary functions are transcriptions of the fdlibm 5.3 algorithms named in `prng.md` §1
and are not `math.log`/`math.exp` (REQ-P-5, REQ-P-9). The notice fdlibm requires with its
constants is kept here:

    Copyright (C) 1993 by Sun Microsystems, Inc. All rights reserved.
    Developed at SunSoft, a Sun Microsystems, Inc. business.
    Permission to use, copy, modify, and distribute this software is freely granted, provided
    that this notice is preserved.

Command line (used by the cross-language test of `PrngTest`)

    python3 tools/prng.py dump SEED STREAM FUNCTION COUNT [ARG]

prints COUNT values of the draw FUNCTION on the stream `seed(SEED, STREAM)`: 16 hex digits of
the binary64 bit pattern per line for a double, the decimal integer for `bounded` (ARG = n).
ARG is the bit pattern (16 hex digits) of the rate for `exponential`. SEED is a decimal integer
(possibly negative: its two's-complement bit pattern is used), STREAM a 64-bit unsigned word.
"""

from __future__ import annotations

import math
import struct
import sys

MASK64 = 0xFFFFFFFFFFFFFFFF
MASK32 = 0xFFFFFFFF


# --------------------------------------------------------------------------- bit helpers

def _bits(x: float) -> int:
    """The IEEE 754 binary64 bit pattern of x, as a u64."""
    return struct.unpack("<Q", struct.pack("<d", x))[0]


def _from_bits(b: int) -> float:
    """The binary64 value with the bit pattern b (mod 2^64)."""
    return struct.unpack("<d", struct.pack("<Q", b & MASK64))[0]


def _hi(x: float) -> int:
    """hi(x): the top 32 bits of bits(x), as a signed i32."""
    h = _bits(x) >> 32
    return h - (1 << 32) if h >= (1 << 31) else h


def _hi_u(x: float) -> int:
    """The top 32 bits of bits(x), as a u32."""
    return _bits(x) >> 32


def _lo(x: float) -> int:
    """lo(x): the bottom 32 bits of bits(x)."""
    return _bits(x) & MASK32


def _with_hi(x: float, h: int) -> float:
    """withHi(x, h): x with its high word replaced by h (i32)."""
    return _from_bits(((h & MASK32) << 32) | _lo(x))


def _i32(v: int) -> int:
    """v as a signed 32-bit integer."""
    return ((v + (1 << 31)) & MASK32) - (1 << 31)


# --------------------------------------------------------------------------- constants (prng.md §4)

TWO_M53 = _from_bits(0x3CA0000000000000)      # 2^-53
TWO54 = _from_bits(0x4350000000000000)
LN2_HI = _from_bits(0x3FE62E42FEE00000)
LN2_LO = _from_bits(0x3DEA39EF35793C76)
LG1 = _from_bits(0x3FE5555555555593)
LG2 = _from_bits(0x3FD999999997FA04)
LG3 = _from_bits(0x3FD2492494229359)
LG4 = _from_bits(0x3FCC71C51D8E78AF)
LG5 = _from_bits(0x3FC7466496CB03DE)
LG6 = _from_bits(0x3FC39A09D078C69F)
LG7 = _from_bits(0x3FC2F112DF3E5244)

HUGE = _from_bits(0x7E37E43C8800759C)
TWOM1000 = _from_bits(0x0170000000000000)
O_THRESHOLD = _from_bits(0x40862E42FEFA39EF)
U_THRESHOLD = _from_bits(0xC0874910D52D3051)
LN2HI = (_from_bits(0x3FE62E42FEE00000), _from_bits(0xBFE62E42FEE00000))
LN2LO = (_from_bits(0x3DEA39EF35793C76), _from_bits(0xBDEA39EF35793C76))
HALF = (0.5, -0.5)
INVLN2 = _from_bits(0x3FF71547652B82FE)
P1 = _from_bits(0x3FC555555555553E)
P2 = _from_bits(0xBF66C16C16BEBD93)
P3 = _from_bits(0x3F11566AAF25DE2C)
P4 = _from_bits(0xBEBBBD41C5D26BF1)
P5 = _from_bits(0x3E66376972BEA4D0)
LN10 = _from_bits(0x40026BB1BBB55516)

INF = float("inf")
NAN = float("nan")


# --------------------------------------------------------------------------- DEF-P-8, DEF-P-9

def log_fixed(x: float) -> float:
    """DEF-P-8: logFixed(x), a bit-for-bit transcription of fdlibm `__ieee754_log` (e_log.c 1.3)."""
    hx = _hi(x)
    lx = _lo(x)
    k = 0
    if hx < 0x00100000:                                   # x < 2^-1022 (also true for hx < 0)
        if ((hx & 0x7FFFFFFF) | lx) == 0:                 # log(+-0)
            return -INF
        if hx < 0:                                        # x < 0
            return NAN
        k -= 54
        x = x * TWO54                                     # subnormal: scale up
        hx = _hi(x)
    if hx >= 0x7FF00000:                                  # +inf or NaN
        return x + x
    k += (hx >> 20) - 1023                                # arithmetic shift
    hx &= 0x000FFFFF
    i = (hx + 0x95F64) & 0x100000
    x = _with_hi(x, hx | (i ^ 0x3FF00000))                # 1 + f in [sqrt(2)/2, sqrt(2))
    k += i >> 20
    f = x - 1.0
    if (0x000FFFFF & (2 + hx)) < 3:                       # |f| < 2^-20
        dk = float(k)
        if f == 0.0:
            return 0.0 if k == 0 else dk * LN2_HI + dk * LN2_LO
        r = f * f * (0.5 - 0.33333333333333333 * f)
        if k == 0:
            return f - r
        return dk * LN2_HI - ((r - dk * LN2_LO) - f)
    s = f / (2.0 + f)
    dk = float(k)
    z = s * s
    w = z * z
    ij = _i32(hx - 0x6147A) | _i32(0x6B851 - hx)
    t1 = w * (LG2 + w * (LG4 + w * LG6))
    t2 = z * (LG1 + w * (LG3 + w * (LG5 + w * LG7)))
    r = t2 + t1
    if ij > 0:                                            # signed comparison
        hfsq = 0.5 * f * f
        if k == 0:
            return f - (hfsq - s * (hfsq + r))
        return dk * LN2_HI - ((hfsq - (s * (hfsq + r) + dk * LN2_LO)) - f)
    if k == 0:
        return f - s * (f - r)
    return dk * LN2_HI - ((s * (f - r) - dk * LN2_LO) - f)


def _add_exp(y: float, n: int) -> float:
    """addExp(y, n): y with hi(y) replaced by hi(y) + (n << 20), 32-bit wrap."""
    return _with_hi(y, _hi(y) + (n << 20))


def exp_fixed(x: float) -> float:
    """DEF-P-9: expFixed(x), a bit-for-bit transcription of fdlibm `__ieee754_exp` (e_exp.c 1.6)."""
    hx = _hi_u(x)
    xsb = (hx >> 31) & 1
    hx &= 0x7FFFFFFF
    lx = _lo(x)
    k = 0
    if hx >= 0x40862E42:                                  # |x| >= 709.78...
        if hx >= 0x7FF00000:
            if ((hx & 0xFFFFF) | lx) != 0:
                return x + x                              # NaN
            return x if xsb == 0 else 0.0                 # exp(+inf) = +inf, exp(-inf) = 0.0
        if x > O_THRESHOLD:
            return HUGE * HUGE
        if x < U_THRESHOLD:
            return TWOM1000 * TWOM1000
    hi = 0.0
    lo = 0.0
    if hx > 0x3FD62E42:                                   # |x| > 0.5 ln 2
        if hx < 0x3FF0A2B2:                               # |x| < 1.5 ln 2
            hi = x - LN2HI[xsb]
            lo = LN2LO[xsb]
            k = 1 - xsb - xsb
        else:
            k = int(INVLN2 * x + HALF[xsb])               # the double truncated toward zero
            t = float(k)
            hi = x - t * LN2HI[0]
            lo = t * LN2LO[0]
        x = hi - lo
    elif hx < 0x3E300000:                                 # |x| < 2^-28
        return 1.0 + x
    else:
        k = 0
    t = x * x
    c = x - t * (P1 + t * (P2 + t * (P3 + t * (P4 + t * P5))))
    if k == 0:
        return 1.0 - ((x * c) / (c - 2.0) - x)
    y = 1.0 - ((lo - (x * c) / (2.0 - c)) - hi)
    if k >= -1021:
        return _add_exp(y, k)
    return _add_exp(y, k + 1000) * TWOM1000


def exp10(x: float) -> float:
    """DEF-P-10: exp10(x) = expFixed(x * LN10)."""
    return exp_fixed(x * LN10)


# --------------------------------------------------------------------------- DEF-P-1, DEF-P-2

def splitmix64(z: int) -> tuple[int, int]:
    """DEF-P-2: one SplitMix64 step; returns (w, z')."""
    z &= MASK64
    z_next = (z + 0x9E3779B97F4A7C15) & MASK64
    t = ((z_next ^ (z_next >> 30)) * 0xBF58476D1CE4E5B9) & MASK64
    t = ((t ^ (t >> 27)) * 0x94D049BB133111EB) & MASK64
    w = t ^ (t >> 31)
    return w, z_next


class Xoshiro256StarStar:
    """The state of one xoshiro256** stream (DEF-P-1) and the draws DEF-P-3...DEF-P-7.

    The four state words are 64-bit words held as Python ints in [0, 2^64); every draw advances
    the state.
    """

    __slots__ = ("s0", "s1", "s2", "s3")

    def __init__(self, s0: int, s1: int, s2: int, s3: int) -> None:
        self.s0 = s0 & MASK64
        self.s1 = s1 & MASK64
        self.s2 = s2 & MASK64
        self.s3 = s3 & MASK64

    def words(self) -> tuple[int, int, int, int]:
        """The four state words (s0, s1, s2, s3)."""
        return self.s0, self.s1, self.s2, self.s3

    def copy(self) -> "Xoshiro256StarStar":
        """A copy of this stream at its present state."""
        return Xoshiro256StarStar(self.s0, self.s1, self.s2, self.s3)

    def next(self) -> int:
        """DEF-P-1: one step; returns the output word r and advances the state."""
        s0, s1, s2, s3 = self.s0, self.s1, self.s2, self.s3
        s1x5 = (s1 * 5) & MASK64
        r = ((((s1x5 << 7) | (s1x5 >> 57)) & MASK64) * 9) & MASK64
        t = (s1 << 17) & MASK64
        s2a = s2 ^ s0
        s3a = s3 ^ s1
        s1a = s1 ^ s2a
        s0a = s0 ^ s3a
        self.s0 = s0a
        self.s1 = s1a
        self.s2 = s2a ^ t
        self.s3 = ((s3a << 45) | (s3a >> 19)) & MASK64
        return r

    def uniform01(self) -> float:
        """DEF-P-3: a uniform double in [0, 1): the top 53 bits of one output word."""
        x = self.next()
        return (x >> 11) * TWO_M53

    def bounded(self, n: int) -> int:
        """DEF-P-4: a uniform integer in [0, n), 1 <= n <= 2^32 - 1 (Lemire 2019, Algorithm 5)."""
        if not 1 <= n <= MASK32:
            raise ValueError("n must be in [1, 2^32 - 1], was %r" % (n,))
        t = ((1 << 32) - n) % n
        while True:
            x32 = self.next() >> 32
            m = x32 * n
            if (m & MASK32) >= t:
                return m >> 32

    def normal_pair(self) -> tuple[float, float]:
        """DEF-P-5: the pair (z0, z1) of the Marsaglia-Bray polar method."""
        while True:
            u = 2.0 * self.uniform01() - 1.0
            v = 2.0 * self.uniform01() - 1.0
            w = u * u + v * v
            if 0.0 < w < 1.0:
                break
        l = log_fixed(w)
        c = _sqrt((-2.0 * l) / w)
        return u * c, v * c

    def normal(self) -> float:
        """DEF-P-6: the first variate of normal_pair(); the state advances over the whole pair."""
        z0, _z1 = self.normal_pair()
        return z0

    def exponential(self, rate: float) -> float:
        """DEF-P-7: an exponential variate: -logFixed(1 - u) / rate."""
        u = self.uniform01()
        return (0.0 - log_fixed(1.0 - u)) / rate

    def __repr__(self) -> str:
        return "Xoshiro256StarStar(0x%016x, 0x%016x, 0x%016x, 0x%016x)" % self.words()


def _sqrt(x: float) -> float:
    """The IEEE 754 correctly rounded square root (math.sqrt calls the platform's sqrt)."""
    return math.sqrt(x)


def seed(seed64: int, stream_id: int) -> Xoshiro256StarStar:
    """DEF-P-2: the stream stream_id for the 64-bit seed seed64 (four SplitMix64 outputs fill s).

    The reach stream of device k is `seed(seed64, 2**63 + k)` (REQ-P-1).
    """
    z = (seed64 & MASK64) ^ (((stream_id & MASK64) * 0x9E3779B97F4A7C15) & MASK64)
    s = []
    for _ in range(4):
        w, z = splitmix64(z)
        s.append(w)
    return Xoshiro256StarStar(s[0], s[1], s[2], s[3])


# --------------------------------------------------------------------------- command line

def _dump(argv: list[str]) -> int:
    if len(argv) not in (6, 7):
        sys.stderr.write("usage: prng.py dump SEED STREAM FUNCTION COUNT [ARG]\n")
        return 2
    seed64 = int(argv[2])
    stream_id = int(argv[3])
    function = argv[4]
    count = int(argv[5])
    arg = argv[6] if len(argv) == 7 else None
    stream = seed(seed64, stream_id)
    out = []
    if function == "uniform01":
        for _ in range(count):
            out.append("%016x" % _bits(stream.uniform01()))
    elif function == "normal_pair":
        for _ in range(count):
            z0, z1 = stream.normal_pair()
            out.append("%016x" % _bits(z0))
            out.append("%016x" % _bits(z1))
    elif function == "normal":
        for _ in range(count):
            out.append("%016x" % _bits(stream.normal()))
    elif function == "exponential":
        if arg is None:
            sys.stderr.write("exponential needs the rate bit pattern as ARG\n")
            return 2
        rate = _from_bits(int(arg, 16))
        for _ in range(count):
            out.append("%016x" % _bits(stream.exponential(rate)))
    elif function == "bounded":
        if arg is None:
            sys.stderr.write("bounded needs n as ARG\n")
            return 2
        n = int(arg)
        for _ in range(count):
            out.append("%d" % stream.bounded(n))
    else:
        sys.stderr.write("unknown function %r\n" % function)
        return 2
    sys.stdout.write("\n".join(out) + "\n")
    return 0


def main(argv: list[str]) -> int:
    if len(argv) < 2 or argv[1] != "dump":
        sys.stderr.write("usage: prng.py dump SEED STREAM FUNCTION COUNT [ARG]\n")
        return 2
    return _dump(argv)


if __name__ == "__main__":
    sys.exit(main(sys.argv))
