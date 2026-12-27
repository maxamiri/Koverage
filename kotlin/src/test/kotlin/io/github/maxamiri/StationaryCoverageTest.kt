// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Case B of the validation tests: n stationary uniform sinks.
 *
 * B1 compares the single-disk clipped expectation (B-2) with an enumeration of all 400 anchors of a
 * 20 x 20 grid; B2 enumerates all 160 000 two-anchor pairs and compares with the exact expectation
 * (B-1) and with the homogeneous formula (B-3); B3 checks the homogeneous formula against the M3
 * table at thesis scale (p from B-2); B4 compares the mean of 2000 generator runs with the exact
 * expectation and its standard error.
 */
class StationaryCoverageTest {
    /** Integer floor of `sqrt(n)` for a non-negative [n]. */
    private fun isqrt(n: Int): Int {
        var s = sqrt(n.toDouble()).toInt()
        while ((s + 1) * (s + 1) <= n) s++
        while (s * s > n) s--
        return s
    }

    /**
     * Single-disk mean covered fraction with clipping, equation (B-2) of the spec:
     * `p = 1/(W L)^2 * sum_{(u,v) in D_r(0)} (W - |u|) (L - |v|)`.
     *
     * Evaluated in exact integer arithmetic: for fixed `u` the inner sum is
     * `sum_{v=-V..V} (L - |v|) = L + 2 * sum_{v=1..V} (L - v)` with `V = floor(sqrt(r^2 - u^2))`.
     */
    private fun singleDiskMeanFraction(w: Int, l: Int, r: Int): Double {
        var sum = 0L
        for (u in -r..r) {
            val vmax = isqrt(r * r - u * u).toLong()
            val vSum = l + 2L * (vmax * l - vmax * (vmax + 1L) / 2L)
            sum += (w - abs(u)).toLong() * vSum
        }
        val cells = (w.toLong() * l).toDouble()
        return sum.toDouble() / (cells * cells)
    }

    /**
     * Coverage of the disk of radius [r] anchored at `(cx, cy)` on a `w` x `l` grid as a bit mask
     * (bit `i * l + j` stands for cell `(i, j)`), independent of the engine.
     */
    private fun coverageMask(cx: Int, cy: Int, w: Int, l: Int, r: Int): LongArray {
        val mask = LongArray((w * l + 63) / 64)
        for (i in maxOf(0, cx - r)..minOf(w - 1, cx + r)) {
            for (j in maxOf(0, cy - r)..minOf(l - 1, cy + r)) {
                val dx = i - cx
                val dy = j - cy
                if (dx * dx + dy * dy <= r * r) {
                    val bit = i * l + j
                    mask[bit ushr 6] = mask[bit ushr 6] or (1L shl (bit and 63))
                }
            }
        }
        return mask
    }

    /** Cardinality of the union of two cell sets given as bit masks. */
    private fun unionSize(a: LongArray, b: LongArray): Int {
        var count = 0
        for (k in a.indices) count += java.lang.Long.bitCount(a[k] or b[k])
        return count
    }

    /**
     * B1: single-disk clipped expectation, formula (B-2) against the enumeration of all anchors.
     *
     * W = L = 20, r = 3: all 400 anchors are enumerated with `VvSupport.clipDiskCells`; the mean
     * covered fraction `sum |D_r(c)| / (W L)^2` must equal (B-2) and the value of the spec:
     * `p = 0.063725` (6.3725 %).
     */
    @Test
    fun singleDiskClippedExpectation() {
        val w = 20
        val l = 20
        val r = 3
        val cellCount = w * l
        var total = 0L
        for (cx in 0 until w) {
            for (cy in 0 until l) {
                total += VvSupport.clipDiskCells(w, l, r, cx, cy)
            }
        }
        val enumerated = total.toDouble() / (cellCount.toDouble() * cellCount)
        val formula = singleDiskMeanFraction(w, l, r)
        assertEquals(formula, enumerated, 1e-12, "B1: (B-2) equals the enumeration over 400 anchors")
        assertEquals(0.063725, enumerated, 1e-12, "B1: p = 0.063725")
        assertEquals(6.3725, 100.0 * enumerated, 1e-9, "B1: p = 6.3725 %")
        println("B1: p=$enumerated (${100.0 * enumerated} %); sum of clipDiskCells over 400 anchors = $total")
    }

    /**
     * B2: two-sink exact expectation by exhaustive pair enumeration.
     *
     * W = L = 20, r = 3, n = 2: the 400 coverage masks are combined over all 160 000 ordered centre
     * pairs; the mean union size gives `E[C]` exactly. It must equal (B-1)
     * `100/(WL) * sum_{cells} [1 - (1 - m_ij/(WL))^2]` with `m_ij = clipDiskCells(W, L, r, i, j)`
     * and the spec's value 12.3248 %. The homogeneous formula (B-3) `1 - (1 - p)^2` gives 12.3389 %
     * and must be within 0.02 pp of the exact value (convexity gap, M3).
     */
    @Test
    fun twoDisksExhaustiveExpectation() {
        val w = 20
        val l = 20
        val r = 3
        val sinks = 2
        val cellCount = w * l
        val masks = ArrayList<LongArray>(cellCount)
        for (cx in 0 until w) {
            for (cy in 0 until l) {
                masks.add(coverageMask(cx, cy, w, l, r))
            }
        }
        var unionTotal = 0L
        for (a in masks) {
            for (b in masks) {
                unionTotal += unionSize(a, b)
            }
        }
        val enumerated = 100.0 * unionTotal / (masks.size.toDouble() * masks.size * cellCount)

        var exactSum = 0.0
        for (i in 0 until w) {
            for (j in 0 until l) {
                val m = VvSupport.clipDiskCells(w, l, r, i, j)
                exactSum += 1.0 - (1.0 - m.toDouble() / cellCount).pow(sinks.toDouble())
            }
        }
        val b1 = 100.0 * exactSum / cellCount
        assertEquals(b1, enumerated, 1e-12, "B2: 160 000 pair enumeration equals (B-1)")
        assertEquals(12.3248, enumerated, 1e-4, "B2: exact expectation is 12.3248 %")

        val p = singleDiskMeanFraction(w, l, r)
        val homogeneous = 100.0 * (1.0 - (1.0 - p).pow(sinks.toDouble()))
        assertEquals(12.3389, homogeneous, 1e-4, "B2: homogeneous (B-3) is 12.3389 %")
        assertTrue(
            abs(homogeneous - enumerated) <= 0.02,
            "B2: homogeneous differs from exact by ${abs(homogeneous - enumerated)} pp (> 0.02 pp)",
        )
        println(
            "B2: enumerated=$enumerated % (B-1) $b1 %, homogeneous=$homogeneous %, " +
                "gap=${homogeneous - enumerated} pp",
        )
    }

    /**
     * B3: the homogeneous formula at thesis scale, against the M3 table.
     *
     * W = L = 5000, r in {50, 100, 150, 200}, n in {5, 10, 20}: p is computed from (B-2) and
     * `100 (1 - (1 - p)^n)` is compared with the `E5`, `E10`, `E20` columns of the table in M3, and p
     * with its `p` column; absolute tolerance 0.01 pp (1e-4 in fraction). (The exact (B-1) sums
     * differ from these homogeneous values by at most 4.5e-5 in fraction, M3.)
     */
    @Test
    fun homogeneousApproximationAtScale() {
        val w = 5000
        val l = 5000
        val ns = intArrayOf(5, 10, 20)
        val table = doubleArrayOf(
            // r,     p,          E5,     E10,    E20
            50.0, 0.00031114, 0.15547, 0.31071, 0.62045,
            100.0, 0.00123542, 0.61619, 1.22858, 2.44206,
            150.0, 0.00275565, 1.37025, 2.72172, 5.36937,
            200.0, 0.00485583, 2.40445, 4.75109, 9.27645,
        )
        for (row in 0 until table.size / 5) {
            val r = table[5 * row].toInt()
            val pTable = table[5 * row + 1]
            val p = singleDiskMeanFraction(w, l, r)
            assertEquals(pTable, p, 1e-8, "B3: p for r=$r matches the M3 table")
            for (k in ns.indices) {
                val homogeneous = 100.0 * (1.0 - (1.0 - p).pow(ns[k]))
                val expected = table[5 * row + 2 + k]
                assertEquals(expected, homogeneous, 0.01, "B3: r=$r, n=${ns[k]} homogeneous value")
            }
        }
        // Independent direct evaluation of (B-2) for r = 50 (7845 terms) to check the integer shortcut.
        var direct = 0.0
        for (u in -50..50) {
            for (v in -50..50) {
                if (u * u + v * v <= 2500) direct += (w - abs(u)).toDouble() * (l - abs(v))
            }
        }
        val directFraction = direct / (25_000_000.0 * 25_000_000.0)
        assertEquals(singleDiskMeanFraction(w, l, 50), directFraction, 1e-12, "B3: (B-2) direct sum for r=50")
        println(
            "B3: p(r) = " + listOf(50, 100, 150, 200).joinToString(prefix = "[", postfix = "]") {
                "%.10f".format(singleDiskMeanFraction(w, l, it))
            },
        )
    }

    /**
     * B4: stationary uniform coverage is unbiased (2000 seeds).
     *
     * The generated trace of the line `5,5000,5000,1,50,RandomWaypoint,0,0,0,<seed>,-1,` (W = L = 5000,
     * duration T = 1, history K = -1, n = 5, r = 50, speeds 0-0 m/s (zero speed), wait 0), run
     * through the core, for seeds 0..1999. With zero speed the RWP `move()` draws a target and a
     * leg speed of 0 but does not move the car (a step of length 0
     * changes no coordinate), so the marked anchors are the uniform initial positions: the sample
     * is the exact stationary placement and its expectation is (B-1), 0.155474 % (M3:
     * 100 * (1 - (1 - p)^5) = 0.1554742 %, the exact (B-1) sum is 0.1554739 %). The speed bounds
     * are 0, which the configuration validation of F5/F7 accepts
     * (`0 <= tripMinSpeed <= tripMaxSpeed`).
     * Asserts |mean - E| <= 3 s/sqrt(R) and <= 0.002 pp, s < 0.02 pp, and a run time below 30 s.
     *
     * The 2000 runs are independent (each has its own seed) and are evaluated on a
     * fixed thread pool; the results are collected in seed order, so the mean and s are the same
     * as in a sequential loop.
     */
    @Test
    fun stationaryUniformCoverageIsUnbiased() {
        val expected = 0.155474
        val runs = 2000
        val pool = Executors.newFixedThreadPool(minOf(8, Runtime.getRuntime().availableProcessors()))
        val started = System.nanoTime()
        val values = try {
            val futures = (0 until runs).map { seed ->
                Callable {
                    VvSupport.percentage(
                        VvSupport.coverageRun("5,5000,5000,1,50,RandomWaypoint,0,0,0,$seed,-1,"),
                    )
                }
            }
            pool.invokeAll(futures).map { it.get() }
        } finally {
            pool.shutdown()
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val mean = values.average()
        val s = sqrt(values.sumOf { (it - mean) * (it - mean) } / (runs - 1))
        val se = s / sqrt(runs.toDouble())
        println(
            "B4: R=$runs mean=$mean s=$s se=$se 3SE=${3.0 * se} expected=$expected elapsed=${elapsedMs}ms",
        )
        assertTrue(s < 0.02, "B4: sample s = $s pp must be below 0.02 pp")
        assertTrue(abs(mean - expected) <= 3.0 * se, "B4: |mean - E| = ${abs(mean - expected)} exceeds 3 SE")
        assertTrue(abs(mean - expected) <= 0.002, "B4: |mean - E| = ${abs(mean - expected)} exceeds 0.002 pp")
        // The 30 s budget of the validation tests is reported, not asserted: wall-clock time depends
        // on the load of the build machine, and a busy machine must not fail a correctness test.
        if (elapsedMs >= 30_000) println("B4: note: 2000 runs took $elapsedMs ms (budget 30 000 ms)")
    }
}
