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
 * Case D of the validation tests: the Random Waypoint stationary law.
 *
 * D1 checks the exact 1-D density (D-1) in a thin strip (W = 2000, L = 1): the 20-bin histogram of
 * the x coordinate of 20 000 cars after 4000 steps is compared with the unconditional bin
 * probabilities `F((k + 1)/20) - F(k/20)` of the CDF (D-2). The two edge bins are excluded from the
 * statistic because they still carry a uniform component, now from the arrival instant at the
 * waypoint (weight about `1 / (E[steps per leg] + 1)`, about 1.3 % in the strip) instead of the
 * the SmartIoT2025 version's dwell. D2 checks the 2-D product approximation
 * (D-3) on the central 4 x 4 bins of a 10 x 10 histogram of the square, and rejects uniformity over
 * the whole square.
 */
class RandomWaypointStationarityTest {
    /** The 1-D CDF (D-2) `F(u) = 3 u^2 - 2 u^3` for `u = x / W` in [0, 1]. */
    private fun cdf(u: Double): Double = 3.0 * u * u - 2.0 * u * u * u

    /**
     * D1: the x marginal in a thin strip matches the 1-D Random Waypoint density (D-1).
     *
     * Setup (spec row D1): `makeCars("RandomWaypoint", W = 2000, L = 1, 5.0, 15.0, 0, n = 20 000,
     * Random(20260101))` then `moveAll(cars, 4000)`; 20 equal bins of x in [0, 2000) of the final
     * positions. Bins 0 and 19 are excluded; the 18 inner bins are compared with the unconditional
     * expected counts `N p_k`, `p_k = F((k + 1)/20) - F(k/20)`, chi-square with df 17 (18 bins,
     * no fitted parameter). Asserts: p >= 0.01 (critical value 33.409), the largest relative
     * deviation of an inner bin <= 15 %, and the observed share of the central half [500, 1500)
     * within 3 standard errors of `F(0.75) - F(0.25) = 0.6875`.
     */
    @Test
    fun thinStripXMarginalMatchesOneDimensionalDensity() {
        val w = 2000
        val l = 1
        val n = 20_000
        val steps = 4000
        val bins = 20
        val started = System.nanoTime()
        val cars = VvSupport.makeCars("RandomWaypoint", w, l, 5.0, 15.0, 0, n, Random(20260101))
        VvSupport.moveAll(cars, steps)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        val xs = DoubleArray(n) { cars[it].position.x }
        val counts = VvSupport.histogramInt(xs, 0.0, w.toDouble(), bins)
        val expected = DoubleArray(bins) { k ->
            n * (cdf((k + 1).toDouble() / bins) - cdf(k.toDouble() / bins))
        }

        var chi2 = 0.0
        var maxRelDev = 0.0
        var maxRelDevBin = -1
        for (k in 1 until bins - 1) {
            val observed = counts[k].toDouble()
            val exp = expected[k]
            chi2 += (observed - exp) * (observed - exp) / exp
            val relDev = abs(observed - exp) / exp
            if (relDev > maxRelDev) {
                maxRelDev = relDev
                maxRelDevBin = k
            }
        }
        val df = bins - 3
        val p = VvSupport.chiSquareP(chi2, df)

        // Central half [500, 1500): bins 5..14; predicted share F(0.75) - F(0.25).
        val centralObserved = (bins / 4 until 3 * bins / 4).sumOf { counts[it] }.toDouble() / n
        val centralExpected = cdf(0.75) - cdf(0.25)
        val centralSe = sqrt(centralExpected * (1.0 - centralExpected) / n)

        // The two excluded edge bins, printed only: they still carry a uniform component, from the
        // arrival instant at the waypoint (weight about 1 / (E[steps per leg] + 1)).
        val edgeDev0 = (counts[0] - expected[0]) / expected[0]
        val edgeDevLast = (counts[bins - 1] - expected[bins - 1]) / expected[bins - 1]

        println(
            "D1: N=$n steps=$steps chi2=${"%.2f".format(chi2)} df=$df p=${"%.4f".format(p)} " +
                "maxRelDev=${"%.4f".format(maxRelDev)} (bin $maxRelDevBin) " +
                "central=${"%.5f".format(centralObserved)} expected=${"%.5f".format(centralExpected)} " +
                "3SE=${"%.5f".format(3.0 * centralSe)} " +
                "edgeRelDev=[${"%.4f".format(edgeDev0)}, ${"%.4f".format(edgeDevLast)}] elapsed=${elapsedMs}ms",
        )

        assertEquals(0.6875, centralExpected, 1e-12, "D1: F(0.75) - F(0.25) = 0.6875")
        assertTrue(chi2 < 33.409, "D1: chi2 = $chi2 exceeds the df 17 1 % critical value 33.409")
        assertTrue(p >= 0.01, "D1: p = $p is below 0.01")
        assertTrue(maxRelDev <= 0.15, "D1: max relative deviation $maxRelDev (bin $maxRelDevBin) exceeds 15 %")
        assertTrue(
            abs(centralObserved - centralExpected) <= 3.0 * centralSe,
            "D1: central share $centralObserved differs from 0.6875 by more than 3 SE (${3.0 * centralSe})",
        )
        assertTrue(elapsedMs < 60_000, "D1: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    /**
     * D2: the central 4 x 4 of the square matches the product approximation (D-3); the whole
     * square rejects uniformity.
     *
     * Setup (spec row D2): W = L = 5000, speeds 5-15 m/s, wait 0, n = 20 000, T = 4000 steps,
     * 10 x 10 histogram. The spec names no seed for D2; the fixed seed 20260102 is used here.
     * The central bins i, j = 3..6 cover [1500, 3500]^2. The spec gives the predicted bin
     * probabilities only up to a constant ("proportional to `F(u_{k+1}) - F(u_k)`, product
     * structure") and tests the central mass separately, so the chi-square uses the expected
     * counts conditional on the central region, `E_ij = C p_i p_j / sum p_i p_j` with `C` the
     * observed central count and `p_k = F((k + 1)/10) - F(k/10)`; 16 bins, df 15. (The variant
     * with the unconditional counts `N p_i p_j` is printed for information only, not asserted.)
     * Asserts: p >= 0.01 (critical value 30.578), the largest relative deviation from the product
     * approximation (unconditional counts `N p_i p_j`) <= 25 %, the central mass within 0.03 of
     * `(F(0.7) - F(0.3))^2 = 0.322624`, and the full 10 x 10 chi-square against uniform
     * (expected 200 per bin, df 99) at p < 1e-6 (critical value 180.792).
     *
     * The model is the fixed Random Waypoint rule (exact leg speed,
     * dwell = `waitTime` = 0); its stationary law has the uniform component of the arrival instants
     * (weight about `1 / (E[steps per leg] + 1)`, about 0.35 % here, M2 of that spec) instead of the
     * the SmartIoT2025 version's dwell. The thresholds above are those of the validation tests and are unchanged; only this
     * KDoc records the model the test now runs.
     */
    @Test
    fun squareDensityMatchesProductApproximation() {
        val w = 5000
        val l = 5000
        val n = 20_000
        val steps = 4000
        val bins = 10
        val started = System.nanoTime()
        val cars = VvSupport.makeCars("RandomWaypoint", w, l, 5.0, 15.0, 0, n, Random(20260102))
        VvSupport.moveAll(cars, steps)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        val counts = Array(bins) { LongArray(bins) }
        for (car in cars) {
            val i = minOf((car.position.x / w * bins).toInt(), bins - 1)
            val j = minOf((car.position.y / l * bins).toInt(), bins - 1)
            counts[i][j]++
        }

        val binProbability = DoubleArray(bins) { k ->
            cdf((k + 1).toDouble() / bins) - cdf(k.toDouble() / bins)
        }
        val centralFirst = 3
        val centralLast = 6
        val centralHalfMass = cdf(0.7) - cdf(0.3)
        val predictedCentralMass = centralHalfMass * centralHalfMass
        var centralObserved = 0L
        for (i in centralFirst..centralLast) {
            for (j in centralFirst..centralLast) centralObserved += counts[i][j]
        }

        var chi2Central = 0.0
        var chi2Product = 0.0
        var maxRelDev = 0.0
        var maxRelDevCell = "(?,?)"
        for (i in centralFirst..centralLast) {
            for (j in centralFirst..centralLast) {
                val product = binProbability[i] * binProbability[j]
                val conditional = centralObserved.toDouble() * product / predictedCentralMass
                val observed = counts[i][j].toDouble()
                chi2Central += (observed - conditional) * (observed - conditional) / conditional
                val productCount = n * product
                chi2Product += (observed - productCount) * (observed - productCount) / productCount
                val relDev = abs(observed - productCount) / productCount
                if (relDev > maxRelDev) {
                    maxRelDev = relDev
                    maxRelDevCell = "($i,$j)"
                }
            }
        }
        val centralCells = (centralLast - centralFirst + 1) * (centralLast - centralFirst + 1)
        val pCentral = VvSupport.chiSquareP(chi2Central, centralCells - 1)
        val pProduct = VvSupport.chiSquareP(chi2Product, centralCells - 1)
        val centralMass = centralObserved.toDouble() / n

        val uniformExpected = n.toDouble() / (bins * bins)
        var chi2Uniform = 0.0
        for (i in 0 until bins) {
            for (j in 0 until bins) {
                val observed = counts[i][j].toDouble()
                chi2Uniform += (observed - uniformExpected) * (observed - uniformExpected) / uniformExpected
            }
        }
        val dfUniform = bins * bins - 1
        val pUniform = VvSupport.chiSquareP(chi2Uniform, dfUniform)

        println(
            "D2: N=$n steps=$steps central chi2=${"%.2f".format(chi2Central)} df=${centralCells - 1} " +
                "p=${"%.4f".format(pCentral)} maxRelDev=${"%.4f".format(maxRelDev)} at $maxRelDevCell " +
                "centralMass=${"%.5f".format(centralMass)} predicted=${"%.5f".format(predictedCentralMass)} " +
                "(unconditional variant chi2=${"%.2f".format(chi2Product)} p=${"%.4f".format(pProduct)}) " +
                "uniform chi2=${"%.2f".format(chi2Uniform)} df=$dfUniform p=$pUniform elapsed=${elapsedMs}ms",
        )

        assertEquals(0.3226, predictedCentralMass, 1e-4, "D2: (F(0.7) - F(0.3))^2 = 0.3226")
        assertTrue(
            chi2Central < 30.578,
            "D2: central 4 x 4 chi2 = $chi2Central exceeds the df 15 1 % critical value 30.578",
        )
        assertTrue(pCentral >= 0.01, "D2: central 4 x 4 p = $pCentral is below 0.01")
        assertTrue(maxRelDev <= 0.25, "D2: max relative deviation $maxRelDev at $maxRelDevCell exceeds 25 %")
        assertTrue(
            abs(centralMass - 0.3226) <= 0.03,
            "D2: central 4 x 4 mass $centralMass is not within 0.03 of 0.3226",
        )
        assertTrue(chi2Uniform > 180.792, "D2: full 10 x 10 chi2 = $chi2Uniform does not exceed 180.792")
        assertTrue(pUniform < 1e-6, "D2: full 10 x 10 p = $pUniform is not below 1e-6")
        assertTrue(elapsedMs < 60_000, "D2: sampling took $elapsedMs ms (limit 60 000 ms)")
    }
}
