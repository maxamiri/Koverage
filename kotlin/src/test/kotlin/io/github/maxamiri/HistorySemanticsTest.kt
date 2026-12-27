// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.util.BitSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * History semantics of the engine .
 *
 * H1 and H2 drive the core (`CoverageCore`) on hand-made traces and check the window: a time's
 * marks are its instantaneous count, the history column is the union over the last `K` times
 * (T8), and with `K = 3` the oldest of four steps is forgotten. H3 checks the cumulative variant
 * used by the thesis (`history <= 0`); H4a checks that `history > duration` is rejected and H4b that `history = duration` is valid and equals the cumulative union.
 *
 * The cases H1–H4 keep the expected numbers of the earlier simulator, which marked `(x, y)` at time `t = 0…`; a trace has no row at `t = 0` (REQ-T-7), so
 * the marks are rows `t = 1…T` of the same positions. All counts are exact integers (small
 * grids); no randomness is involved in H1, H2 and H4.
 */
class HistorySemanticsTest {
    /** Cardinality of the union of disks of radius [r] anchored at [anchors], by a [BitSet]. */
    private fun unionCardinality(anchors: List<Pair<Int, Int>>, w: Int, l: Int, r: Int): Int {
        val bits = BitSet(w * l)
        for ((cx, cy) in anchors) {
            for (i in maxOf(0, cx - r)..minOf(w - 1, cx + r)) {
                for (j in maxOf(0, cy - r)..minOf(l - 1, cy + r)) {
                    val dx = i - cx
                    val dy = j - cy
                    if (dx * dx + dy * dy <= r * r) bits.set(i * l + j)
                }
            }
        }
        return bits.cardinality()
    }

    /** The metadata of a hand-made `kvtrace 1` trace of one device. */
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

    /** One device of radius 5 at the anchors (metres) `positions[k]` at time `t = k + 1`, `K = 3`. */
    private fun oneDevicePath(w: Int, l: Int, positions: List<Pair<Int, Int>>): CoverageResult {
        val rows = positions.mapIndexed { k, p -> TraceRow(k + 1, 0, p.first * 100, p.second * 100) }
        return CoverageCore(Area(w, l), DiskRange(5), 3).run(meta(w, l, positions.size), rows)
    }

    /** A thesis-like generator configuration with the given history and duration. */
    private fun config(history: Int, duration: Int, seed: Long = 0L): SimulationConfig = SimulationConfig(
        carCount = 5,
        area = Area(5000, 5000),
        duration = duration,
        radius = 50.0,
        mobilityModelType = "RandomWaypoint",
        tripMinSpeed = 5.0,
        tripMaxSpeed = 15.0,
        waitTime = 0,
        seed = seed,
        history = history,
        logFile = "",
    )

    /**
     * H1: a time's marks are the instantaneous count, and the history column is the window.
     *
     * `CoverageCore(Area(100, 100), DiskRange(5), 3)`; one device at (20, 20) at t = 1 and at
     * (50, 50) at t = 2 and t = 3. Each disk is 81 cells (interior, radius 5; N(5) = 81, A-1) and
     * the two disks are disjoint. At t = 1 covered = history = 81; at t = 2 covered = 81 (the
     * marks of t = 2 only) and history = 162 (the window {1, 2} holds both marks); at t = 3 the
     * window is {1, 2, 3} and holds both positions again: history = 162.
     */
    @Test
    fun slotClearedOnNewTime() {
        val result = oneDevicePath(100, 100, listOf(20 to 20, 50 to 50, 50 to 50))
        assertEquals(81L, result.series[0].coveredCells, "t=1 instantaneous = 1 disk")
        assertEquals(81L, result.series[0].historyCells, "t=1 history = 1 disk")
        assertEquals(81L, result.series[1].coveredCells, "t=2 instantaneous = 1 disk")
        assertEquals(162L, result.series[1].historyCells, "t=2 history = 2 disks")
        assertEquals(162L, result.series[2].historyCells, "t=3 history = the window {1, 2, 3}")
        println(
            "H1: instant(1)=${result.series[0].coveredCells} hist(1)=${result.series[0].historyCells} " +
                "instant(2)=${result.series[1].coveredCells} hist(2)=${result.series[1].historyCells} " +
                "(81, 81, 81, 162 cells)",
        )
    }

    /**
     * H2: the window of `K = 3` times forgets the oldest step.
     *
     * One device at A (20, 20) t = 1, B (40, 20) t = 2, C (60, 20) t = 3, D (80, 20) t = 4; all
     * disks are 81 cells and pairwise disjoint (centres 20 m apart, radius 5). At t = 3 the
     * window is `lo(3) = 1 … 3` (A, B, C: 243 cells). At t = 4 it is `lo(4) = 2 … 4`, so the
     * three times hold B, C and D: 3 * 81 = 243 cells. A's cells are gone — the union of A, B,
     * C and D would be 324 — which is checked through the window count and independently with a
     * [BitSet].
     */
    @Test
    fun windowDropsOldest() {
        val result = oneDevicePath(100, 100, listOf(20 to 20, 40 to 20, 60 to 20, 80 to 20))
        assertEquals(81L, result.series[3].coveredCells, "t=4 instantaneous = D only")
        assertEquals(243L, result.series[2].historyCells, "t=3: A, B, C")
        assertEquals(243L, result.series[3].historyCells, "B, C, D: 3 * 81 cells")
        val expected = unionCardinality(listOf(40 to 20, 60 to 20, 80 to 20), 100, 100, 5)
        assertEquals(expected, 243, "explicit union of B, C, D is 243 cells")
        assertEquals(
            324,
            unionCardinality(listOf(20 to 20, 40 to 20, 60 to 20, 80 to 20), 100, 100, 5),
            "a window of four times would hold 324 cells; A is not in the window at t = 4",
        )
        println("H2: window union at t=4 = ${result.series[3].historyCells} cells (expected 243)")
    }

    /**
     * H3: `history <= 0` is the cumulative union over the whole run.
     *
     * The generated trace of the same configuration line with `history = -1` and with `history = 0`
     * (the trace bytes do not depend on `history`) must give the same value, and that value must
     * be `100 * card(union_t S_t) / (W L)`. The direct union is rebuilt here from
     * `VvSupport.streamCars` and checked against an independent [BitSet].
     */
    @Test
    fun nonPositiveHistoryIsCumulative() {
        val duration = 5
        val negative = VvSupport.percentage(VvSupport.coverageRun(config(history = -1, duration = duration)))
        val zero = VvSupport.percentage(VvSupport.coverageRun(config(history = 0, duration = duration)))
        assertEquals(negative, zero, 1e-12, "history=-1 and history=0 must return the same value")

        val cars = VvSupport.streamCars(VvSupport.lineOf(config(history = -1, duration = duration)))
        val anchors = ArrayList<Pair<Int, Int>>()
        for (t in 1..duration) {
            for (car in cars) {
                car.move()
                anchors.add(car.position.x.toInt() to car.position.y.toInt())
            }
        }
        val expected = 100.0 * unionCardinality(anchors, 5000, 5000, 50) / 25_000_000.0
        assertEquals(expected, negative, 1e-12, "equals 100 * card(union_t S_t) / (W L)")
        println("H3: history=-1: $negative, history=0: $zero, 100*card(union)/(WL) = $expected")
    }

    /**
     * H4a: `history > duration` is rejected: the generator
     * line is validated by `SimulationConfig` when it is parsed (`KvTraceGen.config`), so
     * `history = 11, duration = 10` throws `IllegalArgumentException` whose message names the
     * `history` field; the SmartIoT2025 version did not check this combination and returned NaN for it.
     * On a trace of duration 10 the core reports `E22` (C7 of `CoverageCoreTest`).
     */
    @Test
    fun historyGreaterThanDurationThrows() {
        val line = "5,5000,5000,10,50,RandomWaypoint,5,15,0,0,11,"
        val error = assertFailsWith<IllegalArgumentException>("H4a: history > duration must throw") {
            KvTraceGen.config(line)
        }
        assertTrue(
            error.message?.contains("history") == true,
            "H4a: message must contain 'history', was: ${error.message}",
        )
        println("H4a: history=11, duration=10 threw ${error.message}")
    }

    /**
     * H4b: `history = duration` is valid and equals the cumulative union.
     *
     * With `history = 10, duration = 10` the single window value is taken at t = T = 10 and is the
     * union over t = 1..10, i.e. the same cell set and the same value as `history = -1` for the same
     * seed (exact equality, tolerance 1e-12; metric M1 of the spec: `R_T = R_{<=0}`).
     */
    @Test
    fun historyEqualToDurationIsCumulativeUnion() {
        val withHistory = VvSupport.percentage(VvSupport.coverageRun(config(history = 10, duration = 10)))
        val cumulative = VvSupport.percentage(VvSupport.coverageRun(config(history = -1, duration = 10)))
        assertEquals(
            cumulative,
            withHistory,
            1e-12,
            "H4b: history=10, duration=10 must equal history=-1 ($withHistory vs $cumulative)",
        )
        println("H4b: history=10, duration=10 -> $withHistory; history=-1 -> $cumulative")
    }
}
