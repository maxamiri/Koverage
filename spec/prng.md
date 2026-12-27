# The pseudo-random number generator

    spec 1.0.0

This chapter is normative for every trace generator. It fixes the generator, its seeding, the stream
scheme, and every conversion from the 64-bit state to a double, a bounded integer and a normal
variate. Every generator draws from the generator defined here, not from `kotlin.random.Random` or
CPython's `random.Random` (neither is specified outside one toolchain), so that the same seed
produces the same draws bit for bit in every implementation of this chapter (the Kotlin generators
and the Python IKTM generator).

The chapter is needed because IEEE 754 fixes `+ − × ÷ √` (correctly rounded) but not the
elementary functions (de Dinechin, Lauter & Muller 2007, DOI 10.1051/ita:2007003, p. 86), and a
one-ulp difference in a double can cross a centimetre boundary of the trace quantisation
(`trace-format.md` REQ-T-9). Every random number a generator uses therefore comes from a
function of this chapter, and every non-basic arithmetic function it uses is a function of this
chapter; `sin` and `cos` are the subject of §5.

Identifiers: `DEF-P-n` defines a function; `REQ-P-n` is a requirement on every implementation.
The test vectors are the known-answer tests `TC-64`…`TC-67` of `conformance.md` §3.4; §7 repeats
them.

## 1. The generator, and where it comes from

- **Generator: xoshiro256\*\*** of Blackman & Vigna (2021, *ACM Trans. Math. Software* 47(4),
  DOI 10.1145/3460772, arXiv:1805.01407): 256-bit state, period 2^256 − 1, one 64-bit output per
  step; no systematic failure in BigCrush and the Hamming-weight test passed after 10^15 bytes
  (their Table 1, p. 9). Reference C code: <https://prng.di.unimi.it/xoshiro256starstar.c>.
- **Seeding: SplitMix64** of Steele, Lea & Flood (2014, *OOPSLA '14*, pp. 453–472, DOI
  10.1145/2660193.2660195). Four consecutive SplitMix64 outputs fill the four state words. The
  reference xoshiro code says: "If you have a 64-bit seed, we suggest to seed a SplitMix
  generator and use its output to fill s".
- **Conversion to double:** the top 53 bits, exact: `d = (x >>> 11)·2^−53` (Goualard 2020, DOI
  10.1007/978-3-030-50417-5_2, for the pitfalls of division-based variants; IEEE 754-2019,
  DOI 10.1109/IEEESTD.2019.8766229).
- **Bounded integers:** Lemire (2019, *ACM Trans. Modeling and Computer Simulation* 29(1),
  DOI 10.1145/3230636), Algorithm 5: multiply-shift with rejection on 32-bit draws.
- **Normal variates:** the polar method of Marsaglia & Bray (1964, *SIAM Review* 6(3),
  DOI 10.1137/1006063) with `sqrt` (correctly rounded by IEEE 754) and the specified `logFixed`
  of §4.
- **`logFixed` and `expFixed`** are ports of the reference C code of fdlibm 5.3
  (`e_log.c` 1.3 and `e_exp.c` 1.6, <https://www.netlib.org/fdlibm/>); §8 records the licence.

## 2. State, step, seeding and streams

All four state words, the SplitMix64 state and every product and sum below are 64-bit unsigned
words; `+`, `·` and `−` are taken modulo 2^64 (wrapping), and `>>` is the logical (unsigned)
right shift. `XOR` is bitwise exclusive or.

**DEF-P-1 (xoshiro256\*\* step).** For a state `s = (s0, s1, s2, s3)` and `r` the output word:

```
rotl64(x, k) = ((x << k) OR (x >> (64 − k))) mod 2^64             for 0 < k < 64

next(s0, s1, s2, s3) → (r ; s0′, s1′, s2′, s3′):
    r   = rotl64((s1 · 5) mod 2^64, 7) · 9 mod 2^64
    t   = (s1 << 17) mod 2^64
    s2a = s2 XOR s0
    s3a = s3 XOR s1
    s1a = s1 XOR s2a
    s0a = s0 XOR s3a
    s2′ = s2a XOR t
    s3′ = rotl64(s3a, 45)
    return (r ; s0a, s1a, s2′, s3′)
```

The six assignments are sequential, as in the reference C code: `s2a` and `s3a` use the old
`s1`; `s1a` uses the new `s2a`; `s0a` uses `s3a`. `next` is total: it is defined for every state
including the all-zero state (which `seed` cannot produce, §3 note).

**DEF-P-2 (SplitMix64 step; seeding).**

```
splitmix64Step(z) → (w ; z′):
    z′ = (z + 0x9E3779B97F4A7C15) mod 2^64
    t1 = ((z′ XOR (z′ >> 30)) · 0xBF58476D1CE4E5B9) mod 2^64
    t2 = ((t1 XOR (t1 >> 27)) · 0x94D049BB133111EB) mod 2^64
    w  = t2 XOR (t2 >> 31)
    return (w ; z′)

seed(seed64, stream_id) → (s0, s1, s2, s3):
    z = seed64 XOR ((stream_id · 0x9E3779B97F4A7C15) mod 2^64)
    for i = 0, 1, 2, 3:  (s[i], z) = splitmix64Step(z)
    return (s0, s1, s2, s3)
```

`seed64` is the 64-bit two's-complement bit pattern of the integer `seed` of the trace metadata
(`seed=<decimal>`, possibly negative; `trace-format.md` REQ-T-4). `stream_id` is a 64-bit
unsigned word.

**REQ-P-1 (streams: one per (run, device)).** A trace with `N` devices and seed `s` has `N`
mobility streams: device id `k` (`0 ≤ k < N`) draws from the stream `seed(s, k)`. A sampled
range model needs a second set (§ range-models.md): the **reach stream** of device `k` is
`seed(s, 2^63 + k)`. No other stream id is used.

**REQ-P-2 (independence).** A device's draws MUST depend only on `(seed, stream_id)`. A generator
MUST NOT share one stream between devices and MUST NOT consume a variable number of draws on
one device's stream on account of another device. The order in which device streams are
advanced relative to one another is not defined and MUST NOT affect any output.

Note: `seed` cannot give the all-zero state. SplitMix64's output function is a bijection on
64-bit words, so four consecutive outputs are distinct, hence not all zero; and the all-zero
state is the only state that stays zero.

## 3. Draws from a stream

Each function takes the state and returns the value and the advanced state. Where a function
repeats a draw (rejection), each attempt consumes exactly as many `next` calls as stated.

**DEF-P-3 (uniform double in [0, 1)).**

```
uniform01(s) → (u ; s′):
    (x ; s′) = next(s)
    u = (x >> 11) · 0x1.0p−53                       # (x >> 11) < 2^53, 2^−53 = 0x3CA0000000000000
    return (u ; s′)
```

`x >> 11` is the integer formed by the top 53 bits of `x`; it is exactly representable, and
multiplication by the power of two is exact. `u ∈ {0, 2^−53, …, 1 − 2^−53}`.

**DEF-P-4 (bounded integer in [0, n)).** For an integer `n` with `1 ≤ n ≤ 2^32 − 1` (Lemire 2019,
Algorithm 5, `L = 32`):

```
bounded(s, n) → (v ; s′):                            # v ∈ {0, …, n − 1}, v : u32
    t = (2^32 − n) mod n                             # a u32 with 0 ≤ t < n; computed once
    repeat:
        (x ; s) = next(s)
        x32 = x >> 32                                # the high half; the low 32 bits are discarded
        m   = x32 · n                                # an exact 64-bit product, 0 ≤ m < 2^64
        l   = m mod 2^32                             # the low 32 bits of m
    until l ≥ t                                      # reject and redraw iff l < t
    return (m >> 32 ; s)
```

Each attempt consumes one `next` call and uses its high 32 bits. (The reference algorithm
tests `l < n` before computing `t`; since `t < n`, `l < t` already implies `l < n`, so the
loop above is the same function.) `n = 1` gives `t = 0`, one `next` call and `v = 0`.

**DEF-P-5 (normal pair, Marsaglia–Bray polar).**

```
normalPair(s) → (z0, z1 ; s′):
    repeat:
        (u ; s) = uniform01(s)
        (v ; s) = uniform01(s)
        u = 2.0·u − 1.0
        v = 2.0·v − 1.0
        w = u·u + v·v
    until 0.0 < w < 1.0
    L = logFixed(w)                                   # DEF-P-8; w > 0 here
    c = sqrt(((0.0 − 2.0)·L) / w)                     # IEEE 754 square root
    return (u·c, v·c ; s)
```

`u` is drawn before `v`; the test is `0 < w < 1` (a trial with `w ≥ 1` or `w = 0` is rejected and
redrawn, two more `uniform01` calls). `z0 = u·c` and `z1 = v·c` are the two returned variates.

**DEF-P-6 (one normal variate).** `normal(s)` is the first component of `normalPair(s)`:
`(z0, z1 ; s′) = normalPair(s)`, return `(z0 ; s′)`. Both `uniform01` draws of the pair and the
rejection are consumed exactly as in `normalPair`; `z1` is discarded. There is no cached second
value: the state after `normal` is the state after the whole pair.

**DEF-P-7 (exponential variate).**

```
exponential(s, rate) → (y ; s′):
    (u ; s′) = uniform01(s)
    y = (0.0 − logFixed(1.0 − u)) / rate
```

`rate` is a binary64 constant of the generator chapter (e.g. `1.0/60.0`); `1.0 − u > 0` because
`u < 1`.

## 4. The specified elementary functions

Both functions are exact transcriptions of the fdlibm reference C code named in §1. An
implementation MUST reproduce them bit for bit; a library `log`, `exp` or `pow` MUST NOT be used
(REQ-P-5). Notation for a binary64 value `x`:

```
bits(x) : u64        the IEEE 754 binary64 bit pattern of x
hi(x)   : i32        the top 32 bits of bits(x), read as a signed two's-complement integer
lo(x)   : u32        the bottom 32 bits of bits(x)
withHi(x, h) : f64   the binary64 value whose high word is h (i32) and whose low word is lo(x)
```

`>>` on a signed 32-bit integer `hx` is the arithmetic shift; `OR`, `XOR` and `&` on 32-bit
integers are bitwise on the two's-complement pattern; `float(k)` is the conversion of an integer
`k` (`|k| < 2^53`) to binary64.

**DEF-P-8 (`logFixed(x)`, fdlibm `__ieee754_log`, `e_log.c` 1.3).**

```
logFixed(x) → f64:
    hx = hi(x); lx = lo(x); k = 0
    if hx < 0x00100000:                              # x < 2^−1022 (also true for hx < 0)
        if ((hx & 0x7FFFFFFF) OR lx) = 0: return −∞          # log(±0)
        if hx < 0: return NaN                                # x < 0
        k = k − 54; x = x·2^54; hx = hi(x)                   # subnormal: scale up
    if hx ≥ 0x7FF00000: return x + x                          # +∞ or NaN
    k = k + (hx >> 20) − 1023                                 # arithmetic shift
    hx = hx & 0x000FFFFF
    i = (hx + 0x95F64) & 0x100000
    x = withHi(x, hx OR (i XOR 0x3FF00000))                   # 1 + f in [√2/2, √2)
    k = k + (i >> 20)
    f = x − 1.0
    if (0x000FFFFF & (2 + hx)) < 3:                          # |f| < 2^−20
        dk = float(k)
        if f = 0.0: return 0.0 if k = 0 else (dk·LN2_HI + dk·LN2_LO)
        R = f·f·(0.5 − 0.33333333333333333·f)
        if k = 0: return f − R
        return dk·LN2_HI − ((R − dk·LN2_LO) − f)
    s = f / (2.0 + f); dk = float(k); z = s·s
    w = z·z
    i = hx − 0x6147A; j = 0x6B851 − hx               # i, j : i32
    t1 = w·(LG2 + w·(LG4 + w·LG6))
    t2 = z·(LG1 + w·(LG3 + w·(LG5 + w·LG7)))
    i = i OR j
    R = t2 + t1
    if i > 0:                                         # signed comparison
        hfsq = 0.5·f·f
        if k = 0: return f − (hfsq − s·(hfsq + R))
        return dk·LN2_HI − ((hfsq − (s·(hfsq + R) + dk·LN2_LO)) − f)
    else:
        if k = 0: return f − s·(f − R)
        return dk·LN2_HI − ((s·(f − R) − dk·LN2_LO) − f)
```

| Constant | Value (the intended binary64 value) | Bit pattern |
|---|---|---|
| `LN2_HI` | 6.93147180369123816490e−01 | 0x3FE62E42FEE00000 |
| `LN2_LO` | 1.90821492927058770002e−10 | 0x3DEA39EF35793C76 |
| `2^54` | 1.80143985094819840000e+16 | 0x4350000000000000 |
| `LG1` | 6.666666666666735130e−01 | 0x3FE5555555555593 |
| `LG2` | 3.999999999940941908e−01 | 0x3FD999999997FA04 |
| `LG3` | 2.857142874366239149e−01 | 0x3FD2492494229359 |
| `LG4` | 2.222219843214978396e−01 | 0x3FCC71C51D8E78AF |
| `LG5` | 1.818357216161805012e−01 | 0x3FC7466496CB03DE |
| `LG6` | 1.531383769920937332e−01 | 0x3FC39A09D078C69F |
| `LG7` | 1.479819860511658591e−01 | 0x3FC2F112DF3E5244 |

**DEF-P-9 (`expFixed(x)`, fdlibm `__ieee754_exp`, `e_exp.c` 1.6).**

```
expFixed(x) → f64:
    hx = bits(x) >> 32 (as u32); xsb = (hx >> 31) & 1; hx = hx & 0x7FFFFFFF; lx = lo(x)
    k = 0
    if hx ≥ 0x40862E42:                              # |x| ≥ 709.78…
        if hx ≥ 0x7FF00000:
            if ((hx & 0xFFFFF) OR lx) ≠ 0: return x + x          # NaN
            return x if xsb = 0 else 0.0                          # exp(+∞) = +∞, exp(−∞) = 0
        if x > O_THRESHOLD: return HUGE·HUGE
        if x < U_THRESHOLD: return TWOM1000·TWOM1000
    if hx > 0x3FD62E42:                              # |x| > 0.5·ln2
        if hx < 0x3FF0A2B2:                          # |x| < 1.5·ln2
            hi = x − LN2HI[xsb]; lo = LN2LO[xsb]; k = 1 − xsb − xsb
        else:
            k = trunc(invln2·x + HALF[xsb])          # the double truncated toward zero, as i32
            t = float(k)
            hi = x − t·LN2HI[0]
            lo = t·LN2LO[0]
        x = hi − lo
    elif hx < 0x3E300000:                            # |x| < 2^−28
        return 1.0 + x
    else:
        k = 0
    t = x·x
    c = x − t·(P1 + t·(P2 + t·(P3 + t·(P4 + t·P5))))
    if k = 0: return 1.0 − ((x·c)/(c − 2.0) − x)
    y = 1.0 − ((lo − (x·c)/(2.0 − c)) − hi)
    if k ≥ −1021: return addExp(y, k)
    return addExp(y, k + 1000)·TWOM1000

addExp(y, n) = the binary64 value with hi(y) replaced by hi(y) + (n << 20)   # 32-bit wrap
```

| Constant | Value | Bit pattern |
|---|---|---|
| `HUGE` | 1.0e+300 | 0x7E37E43C8800759C |
| `TWOM1000` | 9.33263618503218878990e−302 | 0x0170000000000000 |
| `O_THRESHOLD` | 7.09782712893383973096e+02 | 0x40862E42FEFA39EF |
| `U_THRESHOLD` | −7.45133219101941108420e+02 | 0xC0874910D52D3051 |
| `LN2HI[0]`, `LN2HI[1]` | ±6.93147180369123816490e−01 | 0x3FE62E42FEE00000, 0xBFE62E42FEE00000 |
| `LN2LO[0]`, `LN2LO[1]` | ±1.90821492927058770002e−10 | 0x3DEA39EF35793C76, 0xBDEA39EF35793C76 |
| `HALF[0]`, `HALF[1]` | 0.5, −0.5 | 0x3FE0000000000000, 0xBFE0000000000000 |
| `invln2` | 1.44269504088896338700e+00 | 0x3FF71547652B82FE |
| `P1` | 1.66666666666666019037e−01 | 0x3FC555555555553E |
| `P2` | −2.77777777770155933842e−03 | 0xBF66C16C16BEBD93 |
| `P3` | 6.61375632143793436117e−05 | 0x3F11566AAF25DE2C |
| `P4` | −1.65339022054652515390e−06 | 0xBEBBBD41C5D26BF1 |
| `P5` | 4.13813679705723846039e−08 | 0x3E66376972BEA4D0 |

`expFixed` is fdlibm's exponential: the relative error is below 1 ulp but the result is not
always the correctly rounded value (e.g. `expFixed(1.0) = 0x4005BF0A8B14576A`; the correctly
rounded `e` is `0x4005BF0A8B145769`). The test vectors are the definition here.

**DEF-P-10 (ten to the power; the constant `LN10`).**

```
LN10 = 2.302585092994046                      # 0x40026BB1BBB55516, the binary64 nearest ln 10
exp10(x) = expFixed(x·LN10)
```

**REQ-P-3 (the RNG identity in the trace).** A trace written by a generator of this spec MUST
carry the metadata key `rng=xoshiro256starstar-1.0` (`trace-format.md` REQ-T-4). The string is
the name of this chapter's generator family and version; it changes if any function of §2–§4
changes.

**REQ-P-4 (arithmetic environment).** Every operation of a generator that touches a non-integer
value MUST be performed on IEEE 754 binary64 in the default rounding mode (round to nearest,
ties to even), with no fused multiply-add and no extended precision (no x87, no `long double`,
no `strictfp` needed on the JVM since JDK 17). `sqrt` is the IEEE 754 correctly rounded square
root (hardware `sqrtsd`; `Math.sqrt` on the JVM). Constants MUST be the binary64 values of the
bit patterns of §4 and of the generator chapters. `sin` and `cos` are the functions named in §5
(REQ-P-7 for the Kotlin generators, REQ-P-9 for IKTM).

**REQ-P-5 (no library elementary functions).** A generator MUST NOT call the platform `log`,
`exp`, `pow`, `exp10` or `hypot`; the functions of this chapter (`logFixed`, `expFixed`,
`exp10`, `sqrt`) and the `sin`/`cos` of §5 are the only transcendental operations a generator
uses.

**REQ-P-6 (known-answer tests).** An implementation of this chapter MUST reproduce every test
vector of §7 (`TC-64`…`TC-67`), bit for bit: the 64-bit words and doubles as 16 hex digits of
their IEEE 754 bit patterns.

## 5. `sin` and `cos`

The **mobility rules** of the generator chapters take `sin` and `cos` of an angle in radians
(RandomDirection, Enterprise, Boundless, GaussMarkov, SmoothRandom, IKTM) and use `2π`, `π` and
`π/180` as binary64 constants. RandomWaypoint needs neither `sin` nor `cos`, and the range-model
samplers of `range-models.md` do not use them either: with this chapter they are made of
`+ − × ÷`, `sqrt`, `logFixed` and `expFixed` only.

IEEE 754 does not fix `sin` and `cos` (de Dinechin, Lauter & Muller 2007, p. 86), and the Java
SE specification does not make two `Math` implementations return the same last bit: "all
implementations of the equivalent functions of class `Math` are not defined to return the
bit-for-bit same results" (`java.lang.Math`, Java SE 21 API,
<https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Math.html>). What is required is therefore **not** that two implementations of one generator
agree — the two implementations of this spec are the two engines (`architecture.md` §3), and
each generator exists once (a Kotlin model class, or a Python script for IKTM) — but that a
generator's trace reproduces bit for bit on any machine (for IKTM, within the pinned worker
image, REQ-P-9). This section fixes the function the update rules call.

**REQ-P-7 (`sin`, `cos`: Kotlin generators).** A Kotlin generator MUST compute `sin` and `cos`
with `java.lang.StrictMath.sin` and `java.lang.StrictMath.cos`; `Math.sin`, `Math.cos`,
`kotlin.math.sin` and `kotlin.math.cos` MUST NOT be used in an update rule. The Java SE
specification defines `StrictMath` with respect to fdlibm 5.3 — "the definitions of some of the
numeric functions in this package require that they produce the same results as certain
published algorithms", `netlib` `fdlibm`, and "the methods which require `fdlibm` semantics are
`sin`, `cos`, …, `exp`, `log`, …" (`java.lang.StrictMath`, Java SE 21 API,
<https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/StrictMath.html>) — so
the result is the same on every JVM. The difference in practice is not marginal (JDK 21.0.13.1,
x86-64: `Math.sin` and `StrictMath.sin` differ in the last bit on 673 392 of
20 000 000 arguments `2π·u` with `u` a uniform double in `[0, 1)`, and `Math.cos` and
`StrictMath.cos` on 668 856 of them): naming the function can change trace bytes.

**REQ-P-8 (`logFixed`, `expFixed` implemented with `StrictMath`).** A Kotlin implementation MAY
implement `logFixed`, `expFixed` and `exp10` (DEF-P-8…DEF-P-10) as `java.lang.StrictMath.log`,
`java.lang.StrictMath.exp` and `StrictMath.exp(x·LN10)`. The definition remains the fdlibm
transcription of DEF-P-8…DEF-P-10 and the test vectors are the check: an implementation that
uses `StrictMath` MUST still reproduce all 44 vectors of §7.5–7.6 (TC-66, TC-67) bit for bit
(JDK 21.0.13.1: the 20 `log`, 20 `exp` and 4 `exp10` vectors equal the `StrictMath`
results bit for bit).

**REQ-P-9 (`sin`, `cos`: the Python IKTM generator).** The Python IKTM generator
(`generators/iktm.md`) MUST compute `sin` and `cos` with Python's `math.sin` and `math.cos`,
which call the platform's libm, and implements `logFixed`/`expFixed` from §4 (the fdlibm
transcription, not `math.log`/`math.exp`). Its trace is bit-reproducible **within the pinned
worker image** and no further: another Python or libm version can differ by an ulp. The trace's
`source` therefore records both versions, `source = CPython-<major.minor.micro>+<libc>-<version>`
(`trace-format.md` REQ-T-4), e.g. `CPython-3.12.4+glibc-2.36`.

No `sinFixed`/`cosFixed` port is specified: `StrictMath` already gives the fdlibm result on every JVM.

## 6. Which generator, which draws

Every generator of `generators/*.md` draws only through DEF-P-3…DEF-P-7, on the streams of
REQ-P-1. The number and the order of the calls are those of its chapter; the order of the draws
is unchanged from `spec 1.0.0` (the chapters now state it per device instead of one shared
stream).

## 7. Test vectors

All values were produced by a reference implementation of this chapter (Python,
binary64) and checked against the unmodified reference C code for the 64-bit generator
(<https://prng.di.unimi.it/xoshiro256starstar.c>, with `splitmix64.c`) and for `logFixed`,
`expFixed` (fdlibm 5.3 `e_log.c`, `e_exp.c`, compiled with `gcc -O0 -ffp-contract=off`): 4 025
`log` inputs and 4 024 `exp` inputs agreed bit for bit. Hex digits are the IEEE 754 bit pattern
of the value (a `u64` for a word, a binary64 for a double).

### 7.1 SplitMix64 and seeding

`splitmix64Step` from `z = 0`, first six words:

```
e220a8397b1dcdaf  6e789e6aa1b965f4  06c45d188009454f  f88bb8a8724c81ec
1b39896a51a8749b  53cb9f0c747ea2ea
```

`seed(seed64, stream_id)` → `(s0, s1, s2, s3)`: the first four words above are `seed(0, 0)`; then the first three `next` outputs:

| `seed64`, `stream_id` | state `s0 s1 s2 s3` | first three outputs |
|---|---|---|
| 0, 0 | `e220a8397b1dcdaf 6e789e6aa1b965f4 06c45d188009454f f88bb8a8724c81ec` | `99ec5f36cb75f2b4 bf6e1f784956452a 1a5f849d4933e6e0` |
| 42, 0 | `bdd732262feb6e95 28efe333b266f103 47526757130f9f52 581ce1ff0e4ae394` | `15780b2e0c2ec716 6104d9866d113a7e ae17533239e499a1` |
| 12345, 0 | `22118258a9d111a0 346edce5f713f8ed 1e9a57bc80e6721d 2d160e7e5c3f42ca` | `be6a36374160d49b 214aaa0637a688c6 f69d16de9954d388` |
| 12345, 1 | `b36d477d05033a51 10f8953b6955c1b2 4711f5c993488b70 34ba3ae96257bac2` | `d91db8c20986267a 9d7a27ec2ce4ed93 b5e71d8e434ced42` |
| 42, 2^63 | `23fc20e9c53267c8 2a0ab8b640027548 d8188343ec363bb9 13f7954593846020` | `f13c04a0374ed7b1 6d61ff3b0a9f82ec 9237548957b1e53b` |
| 42, 2^63+1 | `2a0ab8b640027548 d8188343ec363bb9 13f7954593846020 12891bf907705ff4` | `27897842c43fc37c afda7d98fc1d6054 64d297b803c186f3` |

(For `seed64 = 0` the fourth and fifth outputs are
`6aa594f1262d2d2c`, `bba5ad4a1f842e59`.) Two streams are different even when the seeds differ
only in the low bit: the streams of `seed(42, 2^63)` and `seed(42, 2^63 + 1)` share three state
words only because `42 XOR 0x9E3779B97F4A7C15 = 42 + 0x9E3779B97F4A7C15` (the bits of 42 and of
the constant do not overlap); for a general seed they share none.

### 7.2 `uniform01` (DEF-P-3)

| stream | first four values (bit pattern) | decimal |
|---|---|---|
| (0, 0) | `3fe33d8be6d96ebe 3fe7edc3ef092ac8 3fba5f849d4933e0 3fdaa9653c498b4a` | 0.6012629994179048, 0.7477740925472398, 0.10301998939503632, 0.4165890778296456 |
| (42, 0) | `3fb5780b2e0c2ec0 3fd84136619b444e 3fe5c2ea66473c93 3fed9715a8e0766c` | 0.08386297105988216, 0.3789802506626686, 0.6800434110281394, 0.9246929453253876 |
| (7, 0) | `3fe66b1f5ee9df2e 3fd1d70f6593d20a 3feade3a6932a58f 3fef65270e63d00e` | 0.7005764821796896, 0.2787512294737843, 0.8396274618764198, 0.9810977250149351 |

### 7.3 `bounded` (DEF-P-4)

| stream | `n` | first five values |
|---|---|---|
| (0, 0) | 6 | 3, 4, 0, 2, 4 |
| (42, 0) | 360 | 30, 136, 244, 332, 357 |
| (42, 0) | 2 | 0, 0, 1, 1, 1 |
| (42, 0) | 100 | 8, 37, 68, 92, 99 |
| (1, 0) | 2^31 + 1 = 2147483649 | 1117629131, 1232882603, 840371773 (attempts 2, 1, 1) |

The last row exercises the rejection: `t = 2147483647`. First attempt: `x32 = 3019026285`,
`m = 3019026285·2147483649 = 6483309582938713965`, `l = 871542637 < t`, so it is discarded and
the next output word is used. Second attempt: `x32 = 2235258262`, `m = 4800180568937158038`,
`l = 2235258262 ≥ t`, so it is accepted and `m >> 32 = 1117629131` is the first returned value.
The third attempt (`x32 = 2465765206`, `l = 2465765206`) returns `1232882603`.

### 7.4 `normalPair`, `normal`, `exponential` (DEF-P-5…DEF-P-7)

| call | result (bit patterns) | decimal | `uniform01` calls used |
|---|---|---|---|
| `normalPair(seed(42,0))` | `bfe73d2feb0fb377 bfcb088028693f9c` | −0.7262191382447857, −0.21119691823195985 | 2 |
| `normalPair(seed(0,0))` | `3fe323a82a4bc9e5 3ff76a54f2c0effa` | 0.5981026483626094, 1.4634599192204392 | 2 |
| `normalPair(seed(6,0))` | `bfee438c5d103e21 bfefac155d40a73f` | −0.9457456414838284, −0.9897562810267359 | 12 |
| `exponential(seed(42,0), 1.0/60.0)` | `4015057d0c703c13` | 5.255359835005055 | 1 |
| `exponential(seed(42,0), 1.0)` | `3fb66c411e559569` | 0.08758933058341757 | 1 |

`seed(6, 0)` is the first stream whose first pair rejects: six attempts of two draws (12
`uniform01` calls) before a trial with `0 < w < 1`. `normal(s)` returns the first value of the
row and leaves the state after the pair.

### 7.5 `logFixed` (DEF-P-8)

| input (value) | input bits | output bits | output (value) |
|---|---|---|---|
| 1.0 | `3ff0000000000000` | `0000000000000000` | 0.0 |
| 2.0 | `4000000000000000` | `3fe62e42fefa39ef` | 0.6931471805599453 |
| 0.5 | `3fe0000000000000` | `bfe62e42fefa39ef` | −0.6931471805599453 |
| 10.0 | `4024000000000000` | `40026bb1bbb55516` | 2.302585092994046 (= `LN10`) |
| 1.5 | `3ff8000000000000` | `3fd9f323ecbf984c` | 0.4054651081081644 |
| 1.1 | `3ff199999999999a` | `3fb8663f793c46cc` | 0.09531017980432493 |
| 1.0000000000000004 (1+2^−51) | `3ff0000000000002` | `3cbffffffffffffe` | 4.440892098500625e−16 |
| 0.9999999999999998 | `3feffffffffffffe` | `bcb0000000000001` | −2.2204460492503136e−16 |
| 1.0000004768371582 (1+2^−21) | `3ff0000080000000` | `3e9fffff800002ab` | 4.7683704451632344e−07 |
| 2.0000009536743164 (2+2^−20) | `4000000080000000` | `3fe62e43fefa35ef` | 0.6931476573969898 |
| 5e−324 (min subnormal) | `0000000000000001` | `c0874385446d71c3` | −744.4400719213812 |
| 1e−310 | `000012688b70e62b` | `c0864e69394d9508` | −713.8013788281542 |
| 2.2250738585072014e−308 (min normal) | `0010000000000000` | `c086232bdd7abcd2` | −708.3964185322641 |
| 1e300 | `7e37e43c8800759c` | `4085963447f87fb5` | 690.7755278982137 |
| 0.3333333333333333 (1/3) | `3fd5555555555555` | `bff193ea7aad030b` | −1.0986122886681098 |
| 3.141592653589793 (π) | `400921fb54442d18` | `3ff250d048e7a1bd` | 1.1447298858494002 |
| 0.7 | `3fe6666666666666` | `bfd6d3c324e13f50` | −0.35667494393873245 |
| 0.9 | `3feccccccccccccd` | `bfbaf8e8210a415c` | −0.10536051565782628 |
| 1.4 | `3ff6666666666666` | `3fd588c2d913348e` | 0.33647223662121284 |
| 0.25 | `3fd0000000000000` | `bff62e42fefa39ef` | −1.3862943611198906 |

### 7.6 `expFixed` (DEF-P-9) and `exp10` (DEF-P-10)

| input (value) | input bits | output bits | output (value) |
|---|---|---|---|
| 0.0 | `0000000000000000` | `3ff0000000000000` | 1.0 |
| 1.0 | `3ff0000000000000` | `4005bf0a8b14576a` | 2.7182818284590455 |
| −1.0 | `bff0000000000000` | `3fd78b56362cef38` | 0.36787944117144233 |
| 0.5 | `3fe0000000000000` | `3ffa61298e1e069c` | 1.6487212707001282 |
| −0.5 | `bfe0000000000000` | `3fe368b2fc6f960a` | 0.6065306597126334 |
| 2.0 | `4000000000000000` | `401d8e64b8d4ddae` | 7.38905609893065 |
| 10.0 | `4024000000000000` | `40d5829dcf950560` | 22026.465794806718 |
| −10.0 | `c024000000000000` | `3f07cd79b5647c9a` | 4.539992976248485e−05 |
| 0.3 | `3fd3333333333333` | `3ff599058c8c1a96` | 1.3498588075760032 |
| 100.0 | `4059000000000000` | `48f3494a9b171bf5` | 2.6881171418161356e+43 |
| 700.0 | `4085e00000000000` | `7f0d945df4f8ec8e` | 1.0142320547350045e+304 |
| −700.0 | `c085e00000000000` | `00d14f2b0fb9307f` | 9.85967654375977e−305 |
| 709.0 | `4086280000000000` | `7fdd422d2be5dc9b` | 8.218407461554972e+307 |
| −708.0 | `c086200000000000` | `0017c8ab2288c9ab` | 3.307553003638408e−308 |
| −710.0 | `c086300000000000` | `00033802fd28b3c3` | 4.47628622567513e−309 |
| 1e−30 | `39b4484bfeebc2a0` | `3ff0000000000000` | 1.0 (the `|x| < 2^−28` branch) |
| 0.3333333333333333 (1/3) | `3fd5555555555555` | `3ff6546db1ba2d13` | 1.3956124250860895 |
| 0.6931471805599453 (ln 2) | `3fe62e42fefa39ef` | `4000000000000000` | 2.0 |
| 3.141592653589793 (π) | `400921fb54442d18` | `403724046eb09339` | 23.140692632779267 |
| −3.141592653589793 | `c00921fb54442d18` | `3fa620227b598efa` | 0.04321391826377226 |

| `exp10(x)` | output bits | output (value) |
|---|---|---|
| `exp10(1.0)` | `4024000000000001` | 10.000000000000002 |
| `exp10(0.5)` | `40094c583ada5b54` | 3.16227766016838 |
| `exp10(−0.5)` | `3fd43d136248490e` | 0.3162277660168379 |
| `exp10(2.24)` | `4065b8f6705c80de` | 173.7800828749377 |

(`exp10(1.0)` is `expFixed(2.302585092994046)`, not 10.0: `LN10` is not the exact logarithm.
The generators never call `exp10` with a constant argument except through the range-model
parameters of `range-models.md` §4.)

## 8. Licence

The reference xoshiro256\*\* and SplitMix64 C files (prng.di.unimi.it) carry
a public-domain dedication; the header of `xoshiro256starstar.c` reads: "To the extent possible
under law, the author has dedicated all copyright and related and neighboring rights to this
software to the public domain worldwide." and continues "Permission to use, copy, modify, and/or
distribute this software for any purpose with or without fee is hereby granted." This is
compatible with Koverage's MIT licence.

The fdlibm reference code (`e_log.c` 1.3, `e_exp.c` 1.6, netlib fdlibm 5.3) carries this notice
(quoted from the file headers):

> Copyright (C) 1993 by Sun Microsystems, Inc. All rights reserved.
> Developed at SunSoft, a Sun Microsystems, Inc. business.
> Permission to use, copy, modify, and distribute this software is freely granted, provided
> that this notice is preserved.

(`e_exp.c` 1.6 reads "Copyright (C) 2004 by Sun Microsystems, Inc. All rights reserved." and the
same permission sentence.) The notice is preserved here and MUST be kept in any copy of the
transcribed constants and code. This is a permissive BSD-style licence, compatible with MIT.

No code was copied: the functions of §4 are transcribed from the published algorithms; the
constants are the binary64 values the reference code uses (bit patterns in the tables).
