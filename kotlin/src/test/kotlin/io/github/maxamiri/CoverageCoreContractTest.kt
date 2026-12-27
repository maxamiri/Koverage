// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Contract of the core's construction and of its `Long`-arithmetic percentage (the cases V3 and
 * V4).
 *
 * V3: the constructor arguments are validated — an area of 0 cells and a negative radius are
 * rejected. (The old coverage class's rejection of `history = 0` has no counterpart: in the engine
 * `K <= 0` is the union mode, and `K > T` is `E22`, checked in
 * `CoverageCore`'s `startEngine` against the trace duration; C7 of `CoverageCoreTest`.) V4: the
 * percentage is the exact rational `percent_num / percent_den` in `Long`, so a grid of `2^32`
 * cells cannot overflow: `100·1/2^32 = 2.3283064365386963e-8`, `100·2/4 = 50.0`,
 * `100·0/2^32 = 0.0`.
 */
class CoverageCoreContractTest {
    /**
     * V3: `CoverageCore(Area(0, 100), …)` is rejected with a message naming the area, and
     * `DiskRange(-1)` with `E21` (REQ-E-4). `K = 0` is accepted: it is the union mode.
     */
    @Test
    fun argumentsValidated() {
        val area = assertFailsWith<IllegalArgumentException>("an area of 0 cells must be rejected") {
            CoverageCore(Area(0, 100), DiskRange(5), 1)
        }
        assertEquals(true, area.message?.contains("area") == true, "the message must name the area")
        val radius = assertFailsWith<CoreException>("radius = -1 must be rejected") {
            DiskRange(-1)
        }
        assertEquals("E21", radius.code, "radius = -1 is E21")
        val union = CoverageCore(Area(100, 100), DiskRange(5), 0)
        assertEquals(0, union.history, "K = 0 is the union mode, not a construction error")
        println("V3: area 0 rejected (${area.message}); DiskRange(-1) is E21; K = 0 constructs")
    }

    /**
     * V4: the percentage pair uses `Long` cell totals, so a grid of `2^32` cells cannot overflow. Expected values: `100 * 1 / 2^32 = 2.3283064365386963e-8`, `100 * 2 / 4 = 50.0`,
     * `100 * 0 / 2^32 = 0.0`.
     */
    @Test
    fun percentageLargeTotal() {
        val bigTotal = 4_294_967_296L
        assertEquals(
            2.3283064365386963e-8,
            CoverageCore.percentNum(1).toDouble() / CoverageCore.percentDen(1, bigTotal).toDouble(),
            1e-18,
            "V4: 1 cell of 2^32",
        )
        assertEquals(
            50.0,
            CoverageCore.percentNum(2).toDouble() / CoverageCore.percentDen(1, 4).toDouble(),
            1e-18,
            "V4: 2 of 4 cells",
        )
        assertEquals(
            0.0,
            CoverageCore.percentNum(0).toDouble() / CoverageCore.percentDen(1, bigTotal).toDouble(),
            1e-18,
            "V4: 0 of 2^32 cells",
        )
        println("V4: percentNum(1) / percentDen(1, 2^32) = ${CoverageCore.percentNum(1).toDouble() / bigTotal}")
    }
}
