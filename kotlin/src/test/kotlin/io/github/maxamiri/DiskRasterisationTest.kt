// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Case A of the validation tests: rasterisation of one disk.
 *
 * A1 asserts the exact lattice count `N(r)` of the engine's disk model against the closed form
 * (A-1); A2 asserts the derived bounds (A-2) and (A-3); A3 checks the percentage of a single
 * disk at the centre of a 5000 x 5000 grid. All values are exact integers or elementary bounds;
 * no randomness is involved. The counts are those the old coverage class gave; the engine
 * is `CoverageCore` with `DiskRange` (C1 of `CoverageCoreTest` repeats the same vectors).
 */
class DiskRasterisationTest {
    /** Radii of the spec's table (M2), largest grid 2*200 + 3 = 403 cells wide. */
    private val radii = intArrayOf(1, 2, 3, 5, 10, 20, 50, 100, 150, 200)

    /** `N(r)` from (A-1) for the radii above. */
    private val expectedCounts = longArrayOf(5, 13, 29, 81, 317, 1257, 7845, 31417, 70681, 125629)

    /** The constant sqrt(2). */
    private val sqrt2 = sqrt(2.0)

    /** The metadata of a hand-made `kvtrace 1` trace. */
    private fun meta(w: Int, l: Int, duration: Int): TraceMeta = TraceMeta(
        areaX = w,
        areaY = l,
        configSha256 = "427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b",
        devices = 1,
        duration = duration,
        generator = "hand",
        generatorVersion = "1",
        params = "",
        seed = "none",
    )

    /**
     * Marks one disk of radius [r] at the centre of a `(2r + 3) x (2r + 3)` grid (A1 setup) and
     * returns the covered cell count of the core on that one-row trace.
     */
    private fun latticeCountFromCore(r: Int): Long {
        val w = 2 * r + 3
        val rows = listOf(TraceRow(1, 0, (r + 1) * 100, (r + 1) * 100))
        val result = CoverageCore(Area(w, w), DiskRange(r), 1).run(meta(w, w, 1), rows)
        return result.series[0].coveredCells
    }

    @Test
    fun diskCellCountMatchesClosedForm() {
        val started = System.nanoTime()
        for (k in radii.indices) {
            val r = radii[k]
            val w = 2 * r + 3
            assertTrue(w <= 403, "grid for r=$r must be at most 403x403, was ${w}x$w")
            val count = latticeCountFromCore(r)
            assertEquals(expectedCounts[k], count, "A1: N($r) from the core's disk model")
            assertEquals(expectedCounts[k], VvSupport.diskCellCount(r), "A1: N($r) from (A-1)")
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("A1: r=${radii.toList()} N=${expectedCounts.toList()} elapsed=${elapsedMs}ms")
        assertTrue(elapsedMs < 2000, "A1 must finish in under 2 s, took ${elapsedMs}ms")
    }

    @Test
    fun rasterisationBoundHolds() {
        for (k in radii.indices) {
            val r = radii[k]
            val n = latticeCountFromCore(r).toDouble()
            assertEquals(VvSupport.diskCellCount(r), n.toLong(), "grid count equals (A-1) for r=$r")
            val area = PI * r * r
            val absBound = PI * sqrt2 * r + PI / 2.0
            assertTrue(
                abs(n - area) <= absBound,
                "A2: |N($r) - pi r^2| = ${abs(n - area)} exceeds pi*sqrt(2)*r + pi/2 = $absBound",
            )
            val relBound = sqrt2 / r + 1.0 / (2.0 * r * r)
            assertTrue(
                abs(n - area) / area <= relBound,
                "A2: relative error ${abs(n - area) / area} for r=$r exceeds sqrt(2)/r + 1/(2r^2) = $relBound",
            )
        }
    }

    @Test
    fun publicApiPercentageForOneDisk() {
        val rows = listOf(TraceRow(1, 0, 2500 * 100, 2500 * 100))
        val result = CoverageCore(Area(5000, 5000), DiskRange(50), 1).run(meta(5000, 5000, 1), rows)
        val percentage = result.percentNum.toDouble() / result.percentDen.toDouble()
        assertEquals(7845L, result.series[0].coveredCells, "A3: 7845 cells at the centre, r = 50")
        assertEquals(0.031380, percentage, 1.0e-12, "A3: 100 * 7845 / 25 000 000 = 0.031380 %")
        println("A3: percentage of one disk = $percentage (expected 0.031380, 7845 cells)")
    }
}
