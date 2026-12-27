// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Case C of the validation tests: the Random Direction stationary law.
 *
 * The implemented `RandomDirection` reflects specularly at the boundary: a step is folded into the box at the true intersection point
 * and keeps its remaining length, with no pause at the wall and no redraw. For a fixed direction
 * the step map is a piecewise isometry of the box, so a uniform initial position with a uniform,
 * independent direction stays uniform at every time. C1 therefore tests
 * that the 10 x 10 histogram of the final positions of 20 000 cars agrees with the uniform law;
 * C2 keeps the exact symmetry about the two mid-lines as a second check.
 *
 * (In the SmartIoT2025 version the model kept the last interior point, paused for that step and redrew the
 * direction with a one-step look-ahead, so the stationary law had more weight at the boundary:
 * chi2 = 970.21 on 99 df. This behaviour is B13; the C1 row of D4 flips the assertion.)
 */
class RandomDirectionStationarityTest {
    /**
     * C1: the Random Direction stationary law is uniform.
     *
     * Setup (spec row C1): `makeCars("RandomDirection", 5000, 5000, 5.0, 15.0, 0, n = 20 000,
     * Random(17))`, `moveAll(cars, 4000)`, 10 x 10 histogram of the final positions (shared with
     * C2, see [sample]). 100 bins, 200 expected per bin, df 99. Asserts: chi-square <= 134.642
     * (df 99, p >= 0.01); the outer ring of border bins (the 36 % of the area in the outermost
     * 10 % band) carries 0.36 of the mass within `4 sqrt(0.36 * 0.64 / N)` = 0.01358; elapsed
     * time < 60 s.
     */
    @Test
    fun stationaryDistributionIsUniform() {
        val histogram = sample.histogram
        val expected = N.toDouble() / (BINS * BINS)
        var chi2 = 0.0
        var outerRing = 0L
        for (i in 0 until BINS) {
            for (j in 0 until BINS) {
                val observed = histogram[i][j].toDouble()
                chi2 += (observed - expected) * (observed - expected) / expected
                if (i == 0 || i == BINS - 1 || j == 0 || j == BINS - 1) outerRing += histogram[i][j]
            }
        }
        val df = BINS * BINS - 1
        val p = VvSupport.chiSquareP(chi2, df)
        val outerShare = outerRing.toDouble() / N
        val inner = (BINS - 2).toDouble() / BINS
        val ringArea = 1.0 - inner * inner
        val outerTolerance = 4.0 * sqrt(ringArea * (1.0 - ringArea) / N)

        println(
            "C1: N=$N bins=${BINS}x$BINS expected=${"%.1f".format(expected)}/bin " +
                "chi2=${"%.2f".format(chi2)} df=$df p=${"%.4f".format(p)} " +
                "outerRing=$outerRing share=${"%.4f".format(outerShare)} " +
                "target=${"%.4f".format(ringArea)} tolerance=${"%.5f".format(outerTolerance)} " +
                "elapsed=${sample.elapsedMs}ms",
        )

        assertEquals(200.0, expected, 1e-12, "C1: 20 000 positions in 100 bins give 200 per bin")
        assertTrue(chi2 <= 134.642, "C1: chi2 = $chi2 exceeds the df 99 1 % critical value 134.642")
        assertTrue(p >= 0.01, "C1: p = $p is below 0.01")
        assertTrue(
            abs(outerShare - ringArea) <= outerTolerance,
            "C1: outer-ring share $outerShare is not within $outerTolerance of $ringArea",
        )
        assertTrue(sample.elapsedMs < 60_000, "C1: sampling took ${sample.elapsedMs} ms (limit 60 000 ms)")
    }

    /**
     * C2: the Random Direction stationary law is symmetric about the mid-lines x = W/2, y = L/2.
     *
     * Same 20 000-sample histogram as C1 (implied by uniformity, kept as a second check). For each
     * of the 25 distinct pairs i, j = 0..4 let `A = H[i][j] + H[9 - i][j]` and
     * `B = H[i][9 - j] + H[9 - i][9 - j]` and contribute `(A - B)^2 / (A + B)` (the 2 x 2 Pearson
     * statistic for "A and B have equal mean"); the sum is compared with chi-square on 25 degrees
     * of freedom (j loops 0..4, not 0..9: the term for (j, 9 - j) equals the term for (9 - j, j),
     * so 50 terms would give 2 chi-square_25). Accepts p >= 0.01 (critical value 44.314).
     */
    @Test
    fun stationaryDistributionIsSymmetricAboutTheMidLines() {
        val histogram = sample.histogram
        var chi2 = 0.0
        for (i in 0 until BINS / 2) {
            for (j in 0 until BINS / 2) {
                val a = (histogram[i][j] + histogram[BINS - 1 - i][j]).toDouble()
                val b = (histogram[i][BINS - 1 - j] + histogram[BINS - 1 - i][BINS - 1 - j]).toDouble()
                chi2 += (a - b) * (a - b) / (a + b)
            }
        }
        val df = BINS * BINS / 4
        val p = VvSupport.chiSquareP(chi2, df)

        println("C2: N=$N bins=${BINS}x$BINS 25 reflection pairs chi2=${"%.2f".format(chi2)} df=$df p=$p")

        assertTrue(chi2 < 44.314, "C2: chi2 = $chi2 exceeds the df 25 1 % critical value 44.314")
        assertTrue(p >= 0.01, "C2: p = $p is below 0.01")
    }

    /**
     * 10 x 10 histogram of the final positions of the shared C1/C2 sample, and the time its
     * simulation took.
     *
     * The sample is built exactly once (`by lazy`) and used by both tests: the spec's C2 uses
     * "the same 20 000-sample histogram" as C1.
     */
    private class Sample(val histogram: Array<LongArray>, val elapsedMs: Long)

    private companion object {
        /** Width of the square area in metres (spec C1 setup). */
        const val W = 5000

        /** Height of the square area in metres (spec C1 setup). */
        const val L = 5000

        /** Histogram bins per axis: 10 x 10 bins over [0, W) x [0, L), each 500 m wide. */
        const val BINS = 10

        /** Number of cars; one final position per car is one sample. */
        const val N = 20_000

        /** Number of time steps (burn-in) before the final positions are recorded. */
        const val STEPS = 4000

        /** The shared C1/C2 sample: 20 000 cars of `RandomDirection`, seed 17, 4000 steps. */
        val sample: Sample by lazy { runSample() }

        /** Creates the cars, moves them, bins the final positions (`min(floor(x / 500), 9)`). */
        fun runSample(): Sample {
            val started = System.nanoTime()
            val cars = VvSupport.makeCars("RandomDirection", W, L, 5.0, 15.0, 0, N, Random(17))
            VvSupport.moveAll(cars, STEPS)
            val counts = Array(BINS) { LongArray(BINS) }
            for (car in cars) {
                val i = minOf((car.position.x / W * BINS).toInt(), BINS - 1)
                val j = minOf((car.position.y / L * BINS).toInt(), BINS - 1)
                counts[i][j]++
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            println("C1/C2: RandomDirection sample N=$N steps=$STEPS elapsed=${elapsedMs}ms")
            return Sample(counts, elapsedMs)
        }
    }
}
