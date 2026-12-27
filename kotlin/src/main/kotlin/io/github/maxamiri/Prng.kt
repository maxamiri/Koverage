// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

// The spec `prng.md` §8 requires this notice to be kept with the transcribed constants and code
// of `logFixed` (DEF-P-8, fdlibm 5.3 `e_log.c` 1.3) and `expFixed` (DEF-P-9, fdlibm 5.3
// `e_exp.c` 1.6):
//
// Copyright (C) 1993 by Sun Microsystems, Inc. All rights reserved.
// Developed at SunSoft, a Sun Microsystems, Inc. business.
// Permission to use, copy, modify, and distribute this software is freely granted, provided
// that this notice is preserved.

// ktlint's standard `filename` rule sees a single top-level class (`Xoshiro256StarStar`) and
// wants the file called Xoshiro256StarStar.kt; the spec name (`IMPLEMENTING.md` §1, `Prng.kt`)
// is kept (as in Geometry.kt for `FoldResult`).
@file:Suppress("ktlint:standard:filename")

package io.github.maxamiri

/**
 * The pseudo-random layer of `prng.md` (§2–§4): the xoshiro256\*\* generator, its
 * SplitMix64 seeding and streams, the draws DEF-P-3…DEF-P-7, and the two specified elementary
 * functions `logFixed` (DEF-P-8) and `expFixed` (DEF-P-9).
 *
 * Every 64-bit word is a [Long] bit pattern (the spec's `u64`); `+`, `-` and `*` wrap modulo
 * 2^64, `ushr` is the logical right shift the spec's `>>` asks for. No library `log`, `exp` or
 * `pow` is called (REQ-P-5); `Math.sqrt` is the correctly rounded IEEE 754 square root (REQ-P-4).
 *
 * The draws are methods that advance the state of the stream ([next], [uniform01], [bounded],
 * [normalPair], [normal], [exponential]); [seed] returns a stream at the four state words of
 * DEF-P-2 and [splitmix64] is the SplitMix64 step.
 */
class Xoshiro256StarStar(s0: Long, s1: Long, s2: Long, s3: Long) {
    /** The first state word (DEF-P-1), as a 64-bit bit pattern. */
    var s0: Long = s0
        private set

    /** The second state word (DEF-P-1). */
    var s1: Long = s1
        private set

    /** The third state word (DEF-P-1). */
    var s2: Long = s2
        private set

    /** The fourth state word (DEF-P-1). */
    var s3: Long = s3
        private set

    /** The four state words `(s0, s1, s2, s3)`. */
    fun words(): LongArray = longArrayOf(s0, s1, s2, s3)

    /** A copy of this stream at its present state; advancing the copy does not advance this one. */
    fun copy(): Xoshiro256StarStar = Xoshiro256StarStar(s0, s1, s2, s3)

    /**
     * DEF-P-1 (xoshiro256\*\* step): returns the output word `r` and advances the four state
     * words. Total: defined for every state, including the all-zero state.
     */
    fun next(): Long {
        val r = ((s1 * 5).rotateLeft(7)) * 9
        val t = s1 shl 17
        val s2a = s2 xor s0
        val s3a = s3 xor s1
        val s1a = s1 xor s2a
        val s0a = s0 xor s3a
        val s2Next = s2a xor t
        val s3Next = s3a.rotateLeft(45)
        s0 = s0a
        s1 = s1a
        s2 = s2Next
        s3 = s3Next
        return r
    }

    /** DEF-P-3: a uniform double in `[0, 1)`, the top 53 bits of one output word (exact). */
    fun uniform01(): Double {
        val x = next()
        return (x ushr 11).toDouble() * TWO_M53
    }

    /**
     * DEF-P-4: a uniform integer in `[0, n)` by Lemire's multiply-shift method with rejection
     * (Algorithm 5 of Lemire 2019, `L = 32`), one `next` call per attempt. `n` is in
     * `[1, 2^32 − 1]`; the result is a `u32` in a [Long].
     */
    fun bounded(n: Long): Long {
        require(n in 1L..0xFFFFFFFFL) { "n must be in [1, 2^32 - 1], was $n" }
        val t = (0x100000000L - n) % n
        while (true) {
            val x32 = next() ushr 32
            val m = x32 * n
            if ((m and 0xFFFFFFFFL) >= t) return m ushr 32
        }
    }

    /**
     * DEF-P-5: the normal pair `(z0, z1)` of the Marsaglia–Bray polar method. `u` is drawn
     * before `v`; a trial is accepted when `0.0 < w < 1.0` (else the loop draws two more).
     */
    fun normalPair(): Pair<Double, Double> {
        var u: Double
        var v: Double
        var w: Double
        do {
            u = 2.0 * uniform01() - 1.0
            v = 2.0 * uniform01() - 1.0
            w = u * u + v * v
        } while (w <= 0.0 || w >= 1.0)
        val l = logFixed(w)
        val c = Math.sqrt((-2.0 * l) / w)
        return Pair(u * c, v * c)
    }

    /** DEF-P-6: the first variate of [normalPair]; the state advances over the whole pair. */
    fun normal(): Double = normalPair().first

    /** DEF-P-7: an exponential variate of the given [rate] (`−log(1 − u) / rate`). */
    fun exponential(rate: Double): Double {
        val u = uniform01()
        return (0.0 - logFixed(1.0 - u)) / rate
    }

    override fun toString(): String =
        "xoshiro256**(" + words().joinToString(", ") { java.lang.Long.toHexString(it) } + ")"
}

/**
 * DEF-P-2 (SplitMix64 step): from the state `z`, returns the pair `(w, z′)` — the output word
 * `w` and the advanced state `z′`.
 */
fun splitmix64(z: Long): Pair<Long, Long> {
    val zNext = z + 0x9E3779B97F4A7C15uL.toLong()
    var t = (zNext xor (zNext ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
    t = (t xor (t ushr 27)) * 0x94D049BB133111EBuL.toLong()
    val w = t xor (t ushr 31)
    return Pair(w, zNext)
}

/**
 * DEF-P-2 (seeding): the stream [streamId] for the 64-bit seed [seed64] (the two's-complement
 * bit pattern of the trace's integer seed). Four consecutive SplitMix64 outputs fill the state.
 * [streamId] is a 64-bit word; the reach stream of device `k` is `2^63 + k`, i.e.
 * `Long.MIN_VALUE + k` as a [Long] (REQ-P-1).
 */
fun seed(seed64: Long, streamId: Long): Xoshiro256StarStar {
    var z = seed64 xor (streamId * 0x9E3779B97F4A7C15uL.toLong())
    val s = LongArray(4)
    for (i in 0 until 4) {
        val step = splitmix64(z)
        s[i] = step.first
        z = step.second
    }
    return Xoshiro256StarStar(s[0], s[1], s[2], s[3])
}

/**
 * DEF-P-8: `logFixed(x)`, a bit-for-bit transcription of fdlibm 5.3 `__ieee754_log`
 * (`e_log.c` 1.3, prng.md §4). No library `log` is called (REQ-P-5).
 */
fun logFixed(x0: Double): Double {
    var x = x0
    var hx = hi(x)
    val lx = lo(x)
    var k = 0
    if (hx < 0x00100000) {
        // x < 2^-1022, or negative
        if (((hx and 0x7FFFFFFF) or lx) == 0) return Double.NEGATIVE_INFINITY // log(±0)
        if (hx < 0) return Double.NaN // x < 0
        k -= 54
        x *= TWO54
        hx = hi(x)
    }
    if (hx >= 0x7FF00000) return x + x // +inf or NaN
    k += (hx shr 20) - 1023
    hx = hx and 0x000FFFFF
    val i = (hx + 0x95F64) and 0x100000
    x = withHi(x, hx or (i xor 0x3FF00000)) // 1 + f in [sqrt(2)/2, sqrt(2))
    k += i shr 20
    val f = x - 1.0
    if ((0x000FFFFF and (2 + hx)) < 3) {
        // |f| < 2^-20
        val dk = k.toDouble()
        if (f == 0.0) return if (k == 0) 0.0 else dk * LN2_HI + dk * LN2_LO
        val r = f * f * (0.5 - 0.33333333333333333 * f)
        return if (k == 0) f - r else dk * LN2_HI - ((r - dk * LN2_LO) - f)
    }
    val s = f / (2.0 + f)
    val dk = k.toDouble()
    val z = s * s
    val w = z * z
    val ij = (hx - 0x6147A) or (0x6B851 - hx)
    val t1 = w * (LG2 + w * (LG4 + w * LG6))
    val t2 = z * (LG1 + w * (LG3 + w * (LG5 + w * LG7)))
    val r = t2 + t1
    if (ij > 0) {
        val hfsq = 0.5 * f * f
        if (k == 0) return f - (hfsq - s * (hfsq + r))
        return dk * LN2_HI - ((hfsq - (s * (hfsq + r) + dk * LN2_LO)) - f)
    }
    if (k == 0) return f - s * (f - r)
    return dk * LN2_HI - ((s * (f - r) - dk * LN2_LO) - f)
}

/**
 * DEF-P-9: `expFixed(x)`, a bit-for-bit transcription of fdlibm 5.3 `__ieee754_exp`
 * (`e_exp.c` 1.6, prng.md §4). No library `exp` is called (REQ-P-5). The result is the fdlibm
 * exponential, not always the correctly rounded value (e.g. `expFixed(1.0)` is
 * `0x4005BF0A8B14576A`, one ulp above the correctly rounded `e`).
 */
fun expFixed(x0: Double): Double {
    var x = x0
    var hx = (x.toRawBits() ushr 32).toInt()
    val xsb = (hx ushr 31) and 1
    hx = hx and 0x7FFFFFFF
    val lx = lo(x)
    var k = 0
    if (hx >= 0x40862E42) {
        // |x| >= 709.78...
        if (hx >= 0x7FF00000) {
            if (((hx and 0xFFFFF) or lx) != 0) return x + x // NaN
            return if (xsb == 0) x else 0.0 // exp(+inf) = +inf, exp(-inf) = 0
        }
        if (x > O_THRESHOLD) return HUGE * HUGE
        if (x < U_THRESHOLD) return TWOM1000 * TWOM1000
    }
    var hi = 0.0
    var lo = 0.0
    if (hx > 0x3FD62E42) {
        // |x| > 0.5 ln 2
        if (hx < 0x3FF0A2B2) {
            // |x| < 1.5 ln 2
            hi = x - LN2HI[xsb]
            lo = LN2LO[xsb]
            k = 1 - xsb - xsb
        } else {
            k = (INVLN2 * x + HALF[xsb]).toInt()
            val t = k.toDouble()
            hi = x - t * LN2HI[0]
            lo = t * LN2LO[0]
        }
        x = hi - lo
    } else if (hx < 0x3E300000) {
        // |x| < 2^-28
        return 1.0 + x
    } else {
        k = 0
    }
    val t = x * x
    val c = x - t * (P1 + t * (P2 + t * (P3 + t * (P4 + t * P5))))
    if (k == 0) return 1.0 - ((x * c) / (c - 2.0) - x)
    val y = 1.0 - ((lo - (x * c) / (2.0 - c)) - hi)
    if (k >= -1021) return addExp(y, k)
    return addExp(y, k + 1000) * TWOM1000
}

/** DEF-P-10: `exp10(x) = expFixed(x · LN10)`, `LN10` = `0x40026BB1BBB55516`. */
fun exp10(x: Double): Double = expFixed(x * LN10)

/** `hi(x)` of prng.md §4: the top 32 bits of the bit pattern of [x], as a signed `Int`. */
private fun hi(x: Double): Int = (x.toRawBits() ushr 32).toInt()

/** `lo(x)` of prng.md §4: the bottom 32 bits of the bit pattern of [x]. */
private fun lo(x: Double): Int = x.toRawBits().toInt()

/** `withHi(x, h)` of prng.md §4: [x] with its high word replaced by the signed [h]. */
private fun withHi(x: Double, h: Int): Double =
    Double.fromBits((h.toLong() shl 32) or (x.toRawBits() and 0xFFFFFFFFL))

/** `addExp(y, n)` of prng.md §4: [y] with `hi(y)` replaced by `hi(y) + (n << 20)` (32-bit wrap). */
private fun addExp(y: Double, n: Int): Double = withHi(y, hi(y) + (n shl 20))

// The binary64 constants of prng.md §4 and §7, by bit pattern (REQ-P-4).

private val TWO_M53 = Double.fromBits(0x3CA0000000000000L) // 2^-53
private val TWO54 = Double.fromBits(0x4350000000000000L)
private val LN2_HI = Double.fromBits(0x3FE62E42FEE00000L)
private val LN2_LO = Double.fromBits(0x3DEA39EF35793C76L)
private val LG1 = Double.fromBits(0x3FE5555555555593L)
private val LG2 = Double.fromBits(0x3FD999999997FA04L)
private val LG3 = Double.fromBits(0x3FD2492494229359L)
private val LG4 = Double.fromBits(0x3FCC71C51D8E78AFL)
private val LG5 = Double.fromBits(0x3FC7466496CB03DEL)
private val LG6 = Double.fromBits(0x3FC39A09D078C69FL)
private val LG7 = Double.fromBits(0x3FC2F112DF3E5244L)

private val HUGE = Double.fromBits(0x7E37E43C8800759CL)
private val TWOM1000 = Double.fromBits(0x0170000000000000L)
private val O_THRESHOLD = Double.fromBits(0x40862E42FEFA39EFL)
private val U_THRESHOLD = Double.fromBits(0xC0874910D52D3051uL.toLong())
private val LN2HI = doubleArrayOf(
    Double.fromBits(0x3FE62E42FEE00000L),
    Double.fromBits(0xBFE62E42FEE00000uL.toLong()),
)
private val LN2LO = doubleArrayOf(
    Double.fromBits(0x3DEA39EF35793C76L),
    Double.fromBits(0xBDEA39EF35793C76uL.toLong()),
)
private val HALF = doubleArrayOf(0.5, -0.5)
private val INVLN2 = Double.fromBits(0x3FF71547652B82FEL)
private val P1 = Double.fromBits(0x3FC555555555553EL)
private val P2 = Double.fromBits(0xBF66C16C16BEBD93uL.toLong())
private val P3 = Double.fromBits(0x3F11566AAF25DE2CL)
private val P4 = Double.fromBits(0xBEBBBD41C5D26BF1uL.toLong())
private val P5 = Double.fromBits(0x3E66376972BEA4D0L)
private val LN10 = Double.fromBits(0x40026BB1BBB55516L)
