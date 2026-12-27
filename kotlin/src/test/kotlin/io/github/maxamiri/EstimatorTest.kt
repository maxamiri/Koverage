// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Step 10 of the validation tests: the estimator formulas.
 *
 * [ciHalfWidthFormula] checks the normal-approximation half-width `h = 1.96 s / sqrt(R)` and its
 * inversion `R = (1.96 s / h)^2` on the numbers of M8 (s = 0.0043 pp, the indicative variance of
 * the thesis configuration). [hoeffdingRuns] checks the distribution-free Hoeffding run-count table
 * for delta = 0.05: `R >= (100^2 / (2 eps^2)) ln(2 / delta)` for eps = 1, 0.5, 0.25, 0.1 pp.
 *
 * Both are closed-form arithmetic checks: they pin the formulas quoted in the thesis text, not a
 * simulated quantity. The Monte Carlo side (mean, s, standard error against the analytical
 * expectation) is B4 in `StationaryCoverageTest`.
 */
class EstimatorTest {
    /**
     * The 95 % confidence-interval half-width `h = 1.96 * s / sqrt(R)` (z_{1-alpha/2} = 1.96 for
     * alpha = 0.05) and its inversion `R = (1.96 * s / h)^2`.
     *
     * Numbers from M8 with s = 0.0043 pp: h(1000) = 0.00027 pp (0.00026652 pp unrounded);
     * R = 72 for h = 0.001 pp, 285 for h = 0.0005 pp, 7104 for h = 0.0001 pp. The run counts are
     * rounded up with `ceil` and are the smallest R for which the half-width is at most h, which
     * is checked for R and R - 1.
     */
    @Test
    fun ciHalfWidthFormula() {
        val sigma = 0.0043
        assertEquals(0.00196, halfWidth(0.01, 100), 1e-15, "h = 1.96 * 0.01 / sqrt(100)")
        assertEquals(0.00027, halfWidth(sigma, 1000), 1e-5, "M8: h_95 = 0.00027 pp at s = 0.0043, R = 1000")
        assertEquals(
            0.00026652,
            halfWidth(sigma, 1000),
            1e-8,
            "M8: h_95 = 0.00026652 pp at s = 0.0043, R = 1000 (rounded to 8 decimals)",
        )
        assertEquals(71.031184, 1.96 * sigma / 0.001 * (1.96 * sigma / 0.001), 1e-5, "R = (1.96 s / h)^2")

        assertEquals(72L, runsForHalfWidth(sigma, 0.001), "M8: h = 0.001 pp needs R = 72")
        assertEquals(285L, runsForHalfWidth(sigma, 0.0005), "M8: h = 0.0005 pp needs R = 285")
        assertEquals(7104L, runsForHalfWidth(sigma, 0.0001), "M8: h = 0.0001 pp needs R = 7104")

        assertTrue(
            halfWidth(sigma, 71) > 0.001 && halfWidth(sigma, 72) <= 0.001,
            "R = 72 is the smallest run count with h <= 0.001 pp",
        )
        assertTrue(
            halfWidth(sigma, 284) > 0.0005 && halfWidth(sigma, 285) <= 0.0005,
            "R = 285 is the smallest run count with h <= 0.0005 pp",
        )
        assertTrue(
            halfWidth(sigma, 7103) > 0.0001 && halfWidth(sigma, 7104) <= 0.0001,
            "R = 7104 is the smallest run count with h <= 0.0001 pp",
        )
        val runsTable = listOf(0.001, 0.0005, 0.0001).joinToString(", ") {
            "h=$it -> R=${runsForHalfWidth(sigma, it)}"
        }
        println("Estimator: h(s=0.0043, R=1000) = ${halfWidth(sigma, 1000)} pp; $runsTable")
    }

    /**
     * The Hoeffding (distribution-free) run-count table of M8, delta = 0.05:
     * `R >= (100^2 / (2 eps^2)) ln(2 / delta)`, using `Y in [0, 100]`.
     *
     * eps = 1 pp -> 18 445 runs; 0.5 pp -> 73 778; 0.25 pp -> 295 111; 0.1 pp -> 1 844 440
     * (values rounded up with `ceil`). The unrounded values are asserted as well, to pin the
     * formula as well as the rounding.
     */
    @Test
    fun hoeffdingRuns() {
        assertEquals(18445L, hoeffdingRuns(1.0, 0.05), "M8: eps = 1 pp, delta = 0.05 -> 18 445 runs")
        assertEquals(73778L, hoeffdingRuns(0.5, 0.05), "M8: eps = 0.5 pp, delta = 0.05 -> 73 778 runs")
        assertEquals(295111L, hoeffdingRuns(0.25, 0.05), "M8: eps = 0.25 pp, delta = 0.05 -> 295 111 runs")
        assertEquals(1844440L, hoeffdingRuns(0.1, 0.05), "M8: eps = 0.1 pp, delta = 0.05 -> 1 844 440 runs")

        assertEquals(18444.39727, hoeffdingBound(1.0, 0.05), 1e-4, "unrounded bound for eps = 1 pp")
        assertEquals(73777.58908, hoeffdingBound(0.5, 0.05), 1e-4, "unrounded bound for eps = 0.5 pp")
        assertEquals(295110.35633, hoeffdingBound(0.25, 0.05), 1e-4, "unrounded bound for eps = 0.25 pp")
        assertEquals(1844439.72706, hoeffdingBound(0.1, 0.05), 1e-4, "unrounded bound for eps = 0.1 pp")

        for (eps in listOf(1.0, 0.5, 0.25, 0.1)) {
            val runs = hoeffdingRuns(eps, 0.05)
            assertTrue(
                runs >= hoeffdingBound(eps, 0.05) && runs - 1 < hoeffdingBound(eps, 0.05),
                "ceil for eps = $eps: $runs is the smallest integer >= ${hoeffdingBound(eps, 0.05)}",
            )
        }
        println(
            "Estimator: Hoeffding runs (delta=0.05) = " +
                listOf(1.0, 0.5, 0.25, 0.1).joinToString(prefix = "[", postfix = "]") {
                    "eps=$it -> ${hoeffdingRuns(it, 0.05)}"
                },
        )
    }

    /** Normal-approximation half-width `h = 1.96 s / sqrt(R)` (95 % confidence, z = 1.96). */
    private fun halfWidth(sigma: Double, runs: Int): Double = 1.96 * sigma / sqrt(runs.toDouble())

    /** Smallest run count with `1.96 s / sqrt(R) <= h`, i.e. `ceil((1.96 s / h)^2)`. */
    private fun runsForHalfWidth(sigma: Double, h: Double): Long {
        val ratio = 1.96 * sigma / h
        return ceil(ratio * ratio).toLong()
    }

    /** Unrounded Hoeffding bound `(100^2 / (2 eps^2)) ln(2 / delta)` of M8 (Y in [0, 100]). */
    private fun hoeffdingBound(epsilon: Double, delta: Double): Double =
        100.0 * 100.0 / (2.0 * epsilon * epsilon) * ln(2.0 / delta)

    /** Hoeffding run count, rounded up: `ceil((100^2 / (2 eps^2)) ln(2 / delta))`. */
    private fun hoeffdingRuns(epsilon: Double, delta: Double): Long = ceil(hoeffdingBound(epsilon, delta)).toLong()
}
