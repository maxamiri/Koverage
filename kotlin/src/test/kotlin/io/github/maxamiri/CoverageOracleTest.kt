// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.util.BitSet
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The core against an independent count of the covered cells, on generated traces of thesis size.
 *
 * For each line every `covered_cells` and `history_cells` of the series, `final_union_cells` and
 * the percentage equal those of [CountOracle], which applies the definitions directly and shares
 * no code with `CoverageCore`.
 */
class CoverageOracleTest {
    /**
     * Definition-level oracle for the counts: per-time cell sets from the disk predicate of
     * DEF-3/DEF-13, a BitSet union for `u(t)` and, for `1 <= K < T`, the last-visit window is
     * kept as a ring of K cell lists with a counter per cell. Independent of `CoverageCore`'s
     * `last[]`/`bucket[]` algorithm.
     */
    private class CountOracle(config: SimulationConfig, rows: List<TraceRow>) {
        val covered: LongArray = LongArray(config.duration + 1)
        val history: LongArray = LongArray(config.duration + 1)
        val finalUnion: Long

        init {
            val w = config.area.width
            val l = config.area.height
            val radius = config.radius.toInt()
            val k = config.history
            val n = config.carCount
            val total = w * l
            val unionBits = BitSet(total)
            val sBits = BitSet(total)
            val r2 = radius.toLong() * radius.toLong()
            if (k in 1 until config.duration) {
                val counts = ByteArray(total)
                var windowCount = 0L
                val ring = arrayOfNulls<IntArray>(k)
                for (t in 1..config.duration) {
                    val cells = diskSet(rows, t, n, w, l, radius, r2, sBits)
                    covered[t] = sBits.cardinality().toLong()
                    unionBits.or(sBits)
                    for (c in cells) {
                        if (counts[c].toInt() == 0) windowCount++
                        counts[c] = (counts[c] + 1).toByte()
                    }
                    if (t - k >= 1) {
                        val old = ring[(t - k - 1) % k]
                        checkNotNull(old) { "window ring slot" }
                        for (c in old) {
                            val v = counts[c].toInt() - 1
                            counts[c] = v.toByte()
                            if (v == 0) windowCount--
                        }
                    }
                    ring[(t - 1) % k] = cells
                    history[t] = windowCount
                }
            } else {
                for (t in 1..config.duration) {
                    diskSet(rows, t, n, w, l, radius, r2, sBits)
                    covered[t] = sBits.cardinality().toLong()
                    unionBits.or(sBits)
                    history[t] = unionBits.cardinality().toLong()
                }
            }
            finalUnion = unionBits.cardinality().toLong()
        }

        /** Marks the cells of time [t] in [sBits] and returns the sorted cell indices. */
        private fun diskSet(
            rows: List<TraceRow>,
            t: Int,
            n: Int,
            w: Int,
            l: Int,
            radius: Int,
            r2: Long,
            sBits: BitSet,
        ): IntArray {
            sBits.clear()
            for (id in 0 until n) {
                val row = rows[(t - 1) * n + id]
                val ax = row.xCm / 100
                val ay = row.yCm / 100
                val i0 = maxOf(0, ax - radius)
                val i1 = minOf(w - 1, ax + radius)
                val j0 = maxOf(0, ay - radius)
                val j1 = minOf(l - 1, ay + radius)
                for (i in i0..i1) {
                    val dx = (i - ax).toLong()
                    for (j in j0..j1) {
                        val dy = (j - ay).toLong()
                        if (dx * dx + dy * dy <= r2) sBits.set(i * l + j)
                    }
                }
            }
            val cells = IntArray(sBits.cardinality())
            var index = 0
            var c = sBits.nextSetBit(0)
            while (c >= 0) {
                cells[index++] = c
                c = sBits.nextSetBit(c + 1)
            }
            return cells
        }
    }

    private fun check(line: String) {
        val config = KvTraceGen.config(line)
        val rows = KvTraceGen.generateRows(line).rows
        val core = VvSupport.coverageRun(line)
        val oracle = CountOracle(config, rows)
        for (t in 1..config.duration) {
            assertEquals(oracle.covered[t], core.series[t - 1].coveredCells, "covered_cells t=$t of $line")
            assertEquals(oracle.history[t], core.series[t - 1].historyCells, "history_cells t=$t of $line")
        }
        assertEquals(oracle.finalUnion, core.finalUnionCells, "final_union_cells of $line")
        val total = config.area.width.toLong() * config.area.height
        assertEquals(total, core.totalCells, "total_cells of $line")
        val k = config.history
        val sum = if (k < 1) oracle.finalUnion else (k..config.duration).sumOf { oracle.history[it] }
        val count = if (k < 1) 1 else config.duration - k + 1
        assertEquals(100.0 * sum / (total * count), VvSupport.percentage(core), 1e-12, "percentage of $line")
    }

    /** The union over the whole run, for 5, 6 and 7 vehicles. */
    @Test
    fun unionOfTheWholeRun() {
        check("5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,")
        check("6,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,")
        check("7,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,")
    }

    /** A sliding window of 30 s, and a window as long as the run. */
    @Test
    fun windows() {
        check("5,5000,5000,600,50,RandomWaypoint,5,15,0,42,30,")
        check("5,5000,5000,600,50,RandomWaypoint,5,15,0,42,600,")
    }

    /** A small area, where the disks are often cut by the border. */
    @Test
    fun smallArea() {
        check("3,1000,1000,50,10,RandomWaypoint,1,3,0,7,-1,")
    }
}
