// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Case E of the validation tests: swept area of a sink moving along a
 * straight segment, measured as history coverage.
 *
 * E1 is the trace of one device at the 101 anchors `(500 + 10 k, 2500)` for k = 0..100 (v = 10 m/s,
 * T = 100 s), one per time `t = 1..101`, run with `r = 50` and `history = 101`: the history count
 * at t = 101 is the union of the 101 disks. The expected values are the capsule area (E-1),
 * `pi r^2 + 2 r v T` = 107 853.98 m^2 (0.431416 % of 5000 x 5000), corrected by the finite time
 * sampling (E-2) and the lattice bound (E-3): the exact lattice union is 107 045 cells =
 * 0.428180 %. The test asserts the exact count and that the observed percentage lies within
 * 0.00722 pp of 0.431416. The engine's `last[]` array holds the grid in 100 MB; the old
 * coverage class held 101 history slots (about 2.5 GB).
 */
class SweptAreaTest {
    /** The metadata of the hand-made `kvtrace 1` trace. */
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
     * E1: swept area of a straight-line sink as the window count of the core.
     *
     * Parameters: W = L = 5000, r = 50, v = 10 m/s, 101 times, marks at `(500 + 10 k, 2500)` at
     * time k + 1 for k = 0..100, `history = 101`.
     */
    @Test
    fun straightLineCapsuleArea() {
        val w = 5000
        val l = 5000
        val r = 50
        val v = 10
        val steps = 100
        val rows = (0..steps).map { k -> TraceRow(k + 1, 0, (500 + v * k) * 100, 2500 * 100) }
        val result = CoverageCore(Area(w, l), DiskRange(r), steps + 1).run(meta(w, l, steps + 1), rows)
        assertEquals(107045L, result.series[steps].historyCells, "E1: exact lattice count of the 101 disks")
        val percentage = result.percentNum.toDouble() / result.percentDen.toDouble()
        val cells = Math.round(percentage * w * l / 100.0)

        // (E-1) capsule area and its percentage of the area.
        val capsule = PI * r * r + 2.0 * r * v * steps
        val capsulePercentage = 100.0 * capsule / (w.toDouble() * l)

        // (E-2) finite time sampling: Delta per gap and the predicted discrete union area.
        val delta = 2.0 * (r * v - (v / 2.0) * sqrt(r.toDouble() * r - v * v / 4.0) - r * r * asin(v / (2.0 * r)))
        val discrete = capsule - steps * delta

        // (E-3) lattice bound for a capsule of perimeter P = 2 v T + 2 pi r.
        val perimeter = 2.0 * v * steps + 2.0 * PI * r
        val boundCells = steps * delta + (sqrt(2.0) / 2.0) * perimeter + PI / 2.0
        val tolerancePp = 100.0 * boundCells / (w * l)

        assertEquals(107045L, cells, "E1: exact lattice count of the 101 disks (0.428180 %)")
        assertEquals(0.428180, percentage, 1e-9, "E1: observed history coverage")
        assertEquals(100.0 * 107045.0 / (w.toDouble() * l), percentage, 1e-9)

        assertEquals(107853.98, capsule, 0.01, "E1: capsule area (E-1) = pi r^2 + 2 r v T")
        assertEquals(0.431416, capsulePercentage, 1e-6, "E1: capsule percentage")
        assertEquals(1.6692, delta, 1e-4, "E1: Delta(10, 50) from (E-2)")
        assertEquals(107687.06, discrete, 0.01, "E1: discrete union area from (E-2)")
        assertEquals(0.007219, tolerancePp, 1e-6, "E1: total tolerance in percentage points")
        assertTrue(tolerancePp <= 0.00722, "E1: derived tolerance $tolerancePp pp exceeds 0.00722 pp")

        assertTrue(
            abs(percentage - 0.431416) <= 0.00722,
            "E1: |observed - 0.431416| = ${abs(percentage - 0.431416)} pp exceeds 0.00722 pp",
        )
        assertTrue(
            abs(cells - discrete) <= boundCells,
            "E1: |$cells - $discrete| = ${abs(cells - discrete)} cells exceeds the lattice bound $boundCells",
        )
        println(
            "E1: observed=$percentage % ($cells cells), capsule=$capsule m2 ($capsulePercentage %), " +
                "Delta=$delta, discrete E-2=$discrete m2, bound=$boundCells cells ($tolerancePp pp), " +
                "diff-from-capsule=${abs(percentage - 0.431416)} pp",
        )
    }
}
