// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Static metric invariants of the coverage definition , on the engine (`CoverageCore`) and the trace generators.
 *
 * I5 checks the range of the result over three models, three car counts, two radii and three
 * histories. I6–I8 are hand-made traces (no generator): more sinks, a larger radius and a longer
 * history window can only add covered cells. I9 runs the cumulative metric (`history = -1`) with
 * two durations on the same seed.
 *
 * A run is the core on the generated trace of a line (`VvSupport.coverageRun`); several sinks on one
 * grid are the `T = 1` rows of ids `0…N−1` of one trace.
 */
class CoverageInvariantsTest {
    /** Number of worker threads used for the independent runs of I5. */
    private val threads = minOf(4, Runtime.getRuntime().availableProcessors())

    /** A thesis-like configuration (W = L = 5000, radius 50, speeds 5-15 m/s, wait 0). */
    private fun config(
        model: String,
        carCount: Int,
        radius: Double,
        history: Int,
        duration: Int,
        seed: Long = 0L,
    ): SimulationConfig = SimulationConfig(
        carCount = carCount,
        area = Area(5000, 5000),
        duration = duration,
        radius = radius,
        mobilityModelType = model,
        tripMinSpeed = 5.0,
        tripMaxSpeed = 15.0,
        waitTime = 0,
        seed = seed,
        history = history,
        logFile = "",
    )

    /** The metadata of a hand-made `kvtrace 1` trace. */
    private fun meta(w: Int, l: Int, devices: Int, duration: Int): TraceMeta = TraceMeta(
        areaX = w,
        areaY = l,
        configSha256 = "427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b",
        devices = devices,
        duration = duration,
        generator = "hand",
        generatorVersion = "1",
        params = "",
        seed = "none",
    )

    /**
     * Evaluates [task] for every item of [items] on a fixed pool of [threads] threads and returns the
     * results in item order. The runs of I5 are independent (each builds its own generator line),
     * so running them concurrently changes no value; the results are collected in configuration order.
     */
    private fun <T> inPool(items: List<T>, workers: Int = threads, task: (T) -> Double): List<Double> {
        val pool = Executors.newFixedThreadPool(workers)
        return try {
            val futures = items.map { item -> Callable<Double> { task(item) } }
            pool.invokeAll(futures).map { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    /**
     * I5: every coverage is a percentage in [0, 100] and is not NaN while `duration > history`
     * (duration 20, history -1, 1 or 10).
     *
     * 3 models x n in {1, 3, 10} x radius in {50, 100} x history in {-1, 1, 10}; W = L = 5000,
     * duration 20, seed 0. The 54 independent runs are evaluated on a small thread pool to keep the
     * class within its time budget; each is one generator run through `CoverageCore`.
     */
    @Test
    fun coverageInRange() {
        val models = listOf("RandomWaypoint", "RandomDirection", "Enterprise")
        val carCounts = intArrayOf(1, 3, 10)
        val radii = doubleArrayOf(50.0, 100.0)
        val histories = intArrayOf(-1, 1, 10)
        val configs = ArrayList<SimulationConfig>()
        for (model in models) {
            for (n in carCounts) {
                for (radius in radii) {
                    for (history in histories) {
                        configs.add(config(model, n, radius, history, 20))
                    }
                }
            }
        }
        assertEquals(54, configs.size, "3 models x 3 car counts x 2 radii x 3 histories")
        val results = inPool(configs) { VvSupport.percentage(VvSupport.coverageRun(it)) }
        for (k in configs.indices) {
            val cfg = configs[k]
            val value = results[k]
            val label = "${cfg.mobilityModelType} n=${cfg.carCount} r=${cfg.radius} history=${cfg.history}"
            assertFalse(value.isNaN(), "I5: $label returned NaN although duration > history")
            assertTrue(value >= 0.0, "I5: $label coverage $value < 0")
            assertTrue(value <= 100.0, "I5: $label coverage $value > 100")
        }
        val min = results.minOrNull()
        val max = results.maxOrNull()
        println("I5: ${results.size} runs in range, min=$min max=$max (threads=$threads)")
        assertEquals(54, results.size)
    }

    /**
     * I6: adding a sink never decreases the cumulative coverage.
     *
     * The 20 fixed points (1000 + 200 i, 900 + 37 i), i = 0..19, are the rows of one time
     * (`T = 1`) of ids 0..19; the coverage of the prefix of the first i + 1 sinks is the
     * instantaneous count of a trace of `i + 1` devices with the same rows (`K = -1`). The
     * recorded sequence must be non-decreasing.
     */
    @Test
    fun monotoneInSinks() {
        val w = 5000
        val l = 5000
        val rows = (0 until 20).map { i -> TraceRow(1, i, (1000 + 200 * i) * 100, (900 + 37 * i) * 100) }
        val values = DoubleArray(20)
        for (i in 0 until 20) {
            val prefix = rows.subList(0, i + 1)
            val result = CoverageCore(Area(w, l), DiskRange(50), -1).run(meta(w, l, i + 1, 1), prefix)
            values[i] = result.series[0].coveredCells.toDouble()
            if (i > 0) {
                assertTrue(
                    values[i] >= values[i - 1],
                    "I6: coverage fell from ${values[i - 1]} to ${values[i]} after adding sink $i",
                )
            }
        }
        println("I6: covered cells after each of 20 sinks = ${values.joinToString(prefix = "[", postfix = "]")}")
    }

    /**
     * I7: a larger radius never decreases the coverage of the same 20 marks.
     *
     * Separate runs with radii {10, 20, 30, 40} on the I6 trace (20 devices, `T = 1`); for every
     * prefix of sinks the count must be non-decreasing in r (the lattice disk of radius r is a
     * subset of that of radius r' > r).
     */
    @Test
    fun monotoneInRadius() {
        val radii = intArrayOf(10, 20, 30, 40)
        val w = 5000
        val l = 5000
        val rows = (0 until 20).map { i -> TraceRow(1, i, (1000 + 200 * i) * 100, (900 + 37 * i) * 100) }
        val values = Array(radii.size) { DoubleArray(20) }
        for (k in radii.indices) {
            for (i in 0 until 20) {
                val prefix = rows.subList(0, i + 1)
                val result = CoverageCore(Area(w, l), DiskRange(radii[k]), -1).run(meta(w, l, i + 1, 1), prefix)
                values[k][i] = result.series[0].coveredCells.toDouble()
            }
        }
        for (i in 0 until 20) {
            for (k in 1 until radii.size) {
                assertTrue(
                    values[k][i] >= values[k - 1][i],
                    "I7: radius ${radii[k]} gives ${values[k][i]} < ${values[k - 1][i]} " +
                        "of radius ${radii[k - 1]} after ${i + 1} sinks",
                )
            }
        }
        println(
            "I7: final covered cells for r=${radii.toList()} = " +
                radii.indices.joinToString(prefix = "[", postfix = "]") { values[it][19].toString() },
        )
    }

    /**
     * I8: a longer history window never decreases the coverage of the same 16 marks.
     *
     * One device at (300 + 280 t, 400 + 250 t) for t = 0..15 is the trace of 16 times (`t = 1..16`
     * hold the position of t − 1). For H = 1..16 a separate run with `K = H` is compared at its
     * final time: the window holds the last H times, so the count grows with H for H = 2..16.
     * H = 1 holds only the last time step (the instantaneous count): its value is the disk of the
     * last position (4500, 4150) and it is excluded from the monotonicity loop.
     */
    @Test
    fun monotoneInHistory() {
        val w = 5000
        val l = 5000
        val positions = (0..15).map { k -> (300 + 280 * k) to (400 + 250 * k) }
        val rows = positions.mapIndexed { k, p -> TraceRow(k + 1, 0, p.first * 100, p.second * 100) }
        val counts = LongArray(17)
        for (h in 1..16) {
            val result = CoverageCore(Area(w, l), DiskRange(50), h).run(meta(w, l, 1, 16), rows)
            counts[h] = result.series[15].historyCells
        }
        for (h in 2 until 16) {
            assertTrue(
                counts[h + 1] >= counts[h],
                "I8: history ${h + 1} gives ${counts[h + 1]} < ${counts[h]} of history $h",
            )
        }
        val last = positions[15]
        val lastMarkOnly = CoverageCore(Area(w, l), DiskRange(50), 1)
            .run(meta(w, l, 1, 1), listOf(TraceRow(1, 0, last.first * 100, last.second * 100)))
            .series[0].coveredCells
        assertEquals(
            lastMarkOnly,
            counts[1],
            "I8: H=1 holds only the last time step (the disk at (4500, 4150))",
        )
        assertTrue(counts[1] < counts[16], "I8: H=1 (${counts[1]}) must be below H=16 (${counts[16]})")
        println(
            "I8: history cells for H=1..16 = " +
                (1..16).joinToString(prefix = "[", postfix = "]") { counts[it].toString() } +
                "; last-mark disk only = $lastMarkOnly",
        )
    }

    /**
     * I9: a longer duration never decreases the cumulative coverage (`history = -1`).
     *
     * RWP, n = 5, r = 50, W = L = 5000, seed 0, duration 50 vs 100, on the generated trace of the
     * same line: the first 50 steps of both runs are identical (same seed), and the cumulative
     * union only grows.
     */
    @Test
    fun monotoneInDuration() {
        val shortRun = VvSupport.percentage(VvSupport.coverageRun(config("RandomWaypoint", 5, 50.0, -1, 50)))
        val longRun = VvSupport.percentage(VvSupport.coverageRun(config("RandomWaypoint", 5, 50.0, -1, 100)))
        assertTrue(longRun >= shortRun - 1e-12, "I9: c(100)=$longRun < c(50)=$shortRun")
        println("I9: history=-1, duration 50 -> $shortRun, duration 100 -> $longRun")
    }
}
