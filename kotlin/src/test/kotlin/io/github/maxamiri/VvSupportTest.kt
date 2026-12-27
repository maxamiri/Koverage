// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests of the V&V test-support helpers ([VvSupport]).
 *
 * [chiSquareTailKnownValues] checks the four known values of the chi-square p-value function. The other tests check the
 * remaining helpers of section D3 against their definitions; they are test-support
 * self-checks and are not part of the case table A-F.
 */
class VvSupportTest {
    @Test
    fun chiSquareTailKnownValues() {
        val p1 = VvSupport.chiSquareP(3.841459, 1)
        assertEquals(0.05, p1, 1.0e-6, "chiSquareP(3.841459, 1) = $p1, expected 0.05 +- 1e-6")
        val p2 = VvSupport.chiSquareP(5.991465, 2)
        assertEquals(0.05, p2, 1.0e-6, "chiSquareP(5.991465, 2) = $p2, expected 0.05 +- 1e-6")
        val p3 = VvSupport.chiSquareP(34.8045, 18)
        assertEquals(0.01, p3, 1.0e-5, "chiSquareP(34.8045, 18) = $p3, expected 0.01 +- 1e-5")
        val p4 = VvSupport.chiSquareP(180.792, 99)
        assertEquals(1.0e-6, p4, 1.0e-7, "chiSquareP(180.792, 99) = $p4, expected 1e-6 +- 1e-7")
        println("S1: chiSquareP known values = $p1, $p2, $p3, $p4")
    }

    @Test
    fun histogramIntBinsAsSpecified() {
        val xs = doubleArrayOf(0.0, 0.5, 0.999, 1.0, 1.5, 1.999, 2.0, 2.5, 2.999)
        val counts = VvSupport.histogramInt(xs, 0.0, 3.0, 3)
        assertEquals(listOf(3L, 3L, 3L), counts.toList(), "bins of width 1 on [0, 3): bin = floor(x - lo)")
        val top = VvSupport.histogramInt(doubleArrayOf(3.0), 0.0, 3.0, 3)
        assertEquals(listOf(0L, 0L, 1L), top.toList(), "x = hi is put in the last bin")
    }

    @Test
    fun diskCellCountMatchesTable() {
        val radii = intArrayOf(0, 1, 2, 3, 5, 10, 20, 50, 100, 150, 200)
        val expected = longArrayOf(1, 5, 13, 29, 81, 317, 1257, 7845, 31417, 70681, 125629)
        for (k in radii.indices) {
            assertEquals(expected[k], VvSupport.diskCellCount(radii[k]), "N(${radii[k]}) from (A-1)")
        }
    }

    @Test
    fun clipDiskCellsMatchesDefinition() {
        assertEquals(81, VvSupport.clipDiskCells(100, 100, 5, 50, 50), "interior disk is not clipped")
        assertEquals(11, VvSupport.clipDiskCells(20, 20, 3, 0, 0), "disk anchored at the corner is clipped")
        assertEquals(0, VvSupport.clipDiskCells(20, 20, 3, -10, -10), "anchor far outside the grid")
        // Sum over all anchors equals the sum over disk offsets of (W - |u|)(L - |v|), the B-2 formula.
        var viaAnchors = 0L
        for (cx in 0 until 20) {
            for (cy in 0 until 20) {
                viaAnchors += VvSupport.clipDiskCells(20, 20, 3, cx, cy)
            }
        }
        var viaOffsets = 0L
        for (u in -3..3) {
            for (v in -3..3) {
                if (u * u + v * v <= 9) viaOffsets += (20 - abs(u)) * (20 - abs(v))
            }
        }
        assertEquals(viaOffsets, viaAnchors, "sum of clipDiskCells over all anchors")
    }

    @Test
    fun makeCarsUsesTheDocumentedDrawOrder() {
        val probe = Random(1)
        val expectedX = probe.nextDouble(100.0)
        val expectedY = probe.nextDouble(100.0)
        val cars = VvSupport.makeCars("RandomDirection", 100, 100, 5.0, 15.0, 0, 3, Random(1))
        assertEquals(3, cars.size)
        assertEquals(listOf(0, 1, 2), cars.map { it.id })
        assertEquals(expectedX, cars[0].position.x, 0.0, "first draw of the stream is the first car's x")
        assertEquals(expectedY, cars[0].position.y, 0.0, "second draw of the stream is the first car's y")
        for (car in cars) {
            assertTrue(car.position.x >= 0.0 && car.position.x < 100.0, "x in [0, 100): ${car.position.x}")
            assertTrue(car.position.y >= 0.0 && car.position.y < 100.0, "y in [0, 100): ${car.position.y}")
        }
        val again = VvSupport.makeCars("RandomDirection", 100, 100, 5.0, 15.0, 0, 3, Random(1))
        assertEquals(cars.map { it.position }, again.map { it.position }, "same seed gives the same cars")
    }

    @Test
    fun moveAllAdvancesCars() {
        val cars = VvSupport.makeCars("RandomDirection", 100, 100, 5.0, 15.0, 0, 5, Random(3))
        val before = cars.map { it.position.x to it.position.y }
        VvSupport.moveAll(cars, 0)
        assertEquals(before, cars.map { it.position.x to it.position.y }, "0 steps must not move any car")
        VvSupport.moveAll(cars, 10)
        val moved = cars.map { it.position.x to it.position.y }
        assertTrue(before != moved, "10 steps of RandomDirection must change at least one position")
        val replay = VvSupport.makeCars("RandomDirection", 100, 100, 5.0, 15.0, 0, 5, Random(3))
        VvSupport.moveAll(replay, 10)
        assertEquals(moved, replay.map { it.position.x to it.position.y }, "moveAll is deterministic")
    }
}
