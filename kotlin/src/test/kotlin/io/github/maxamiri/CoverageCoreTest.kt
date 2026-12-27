// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.nio.file.Files
import java.nio.file.Path
import java.util.BitSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Core-level tests C1 and C3–C9 of the engine (engine.md DEF-1…DEF-13).
 *
 * The traces are hand-made (small grids, one row per (t, id)); C9 uses the thesis-size
 * N = 20, T = 600, 5000 x 5000 run built with `VvSupport.streamCars`.
 * C2 (the golden example's six SHA-256) is in `CoreGoldenTest`; the comparison with an independent
 * count is in `CoverageOracleTest`.
 */
class CoverageCoreTest {
    private val handSha = "427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b"

    /** The metadata of a hand-made trace; `version = 2` carries `reach_model=LogDistance`. */
    private fun meta(w: Int, l: Int, devices: Int, duration: Int, version: Int = 1): TraceMeta = TraceMeta(
        areaX = w,
        areaY = l,
        configSha256 = handSha,
        devices = devices,
        duration = duration,
        generator = "hand",
        generatorVersion = "1",
        params = "",
        seed = "none",
        version = version,
        reachModel = if (version == 2) "LogDistance" else null,
    )

    /** Runs one hand-made `kvtrace 1` trace (one row per (t, id)) of one single row or more. */
    private fun runDisk(
        w: Int,
        l: Int,
        radius: Int,
        history: Int,
        devices: Int,
        duration: Int,
        rows: List<TraceRow>,
    ): CoverageResult = CoverageCore(Area(w, l), DiskRange(radius), history).run(meta(w, l, devices, duration), rows)

    /** Runs a one-row trace on a `w x l` grid with the disk of radius [radius] and the anchor at ([xCm], [yCm]). */
    private fun diskSingleRow(w: Int, l: Int, radius: Int, xCm: Int, yCm: Int): CoverageResult =
        runDisk(w, l, radius, -1, 1, 1, listOf(TraceRow(1, 0, xCm, yCm)))

    private fun <T> withTempDir(block: (Path) -> T): T {
        val dir = Files.createTempDirectory("koverage-core-")
        try {
            return block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun read(file: Path): String = String(Files.readAllBytes(file), Charsets.US_ASCII)

    // ---------------------------------------------------------------- C1: disk counts

    /**
     * C1 (V&V M1 vectors, TC-6, TC-7, TC-9): the disk counts of the single-row traces and the
     * radius sweep N(r) = 4r + 1 + 4 sum isqrt(r^2 - k^2) at the centre of 5000 x 5000.
     */
    @Test
    fun c1DiskCountsFollowTheVvVectors() {
        assertEquals(7845L, diskSingleRow(5000, 5000, 50, 2500 * 100, 2500 * 100).series[0].coveredCells)
        assertEquals(2012L, diskSingleRow(5000, 5000, 50, 0, 0).series[0].coveredCells)
        assertEquals(3872L, diskSingleRow(5000, 5000, 50, 5000 * 100, 2500 * 100).series[0].coveredCells)
        val sweep = listOf(
            0 to 1L, 1 to 5L, 2 to 13L, 3 to 29L, 5 to 81L, 10 to 317L,
            20 to 1257L, 50 to 7845L, 100 to 31417L, 150 to 70681L, 200 to 125629L,
        )
        for ((r, expected) in sweep) {
            val covered = diskSingleRow(5000, 5000, r, 2500 * 100, 2500 * 100).series[0].coveredCells
            assertEquals(expected, covered, "N($r)")
            assertEquals(expected, VvSupport.diskCellCount(r), "formula N($r)")
        }
        println("C1: the V&V disk vectors and the radius sweep N(0..200) exact")
    }

    // ---------------------------------------------------------------- C3: window aging

    /**
     * C3 (TC-10): a 5 x 1 strip, r = 0, rows (0, 50), (100, 50), (200, 50), K in {1, 2, 3, -1}.
     * history_cells 1,1,1 / 1,2,2 / 1,2,3 / 1,2,3; window_sum 3, 4, 3; window_count 3, 2, 1.
     */
    @Test
    fun c3WindowAging() {
        val rows = listOf(
            TraceRow(1, 0, 0, 50),
            TraceRow(2, 0, 100, 50),
            TraceRow(3, 0, 200, 50),
        )
        val expected = mapOf(
            1 to Pair(listOf(1L, 1L, 1L), 3L to 3L),
            2 to Pair(listOf(1L, 2L, 2L), 4L to 2L),
            3 to Pair(listOf(1L, 2L, 3L), 3L to 1L),
            -1 to Pair(listOf(1L, 2L, 3L), 3L to 1L),
        )
        for ((k, value) in expected) {
            val result = runDisk(5, 1, 0, k, 1, 3, rows)
            assertEquals(listOf(1L, 1L, 1L), result.series.map { it.coveredCells }, "covered, K=$k")
            assertEquals(value.first, result.series.map { it.historyCells }, "history_cells, K=$k")
            assertEquals(value.second.first, result.windowSum, "window_sum, K=$k")
            assertEquals(value.second.second, result.windowCount, "window_count, K=$k")
            assertEquals(3L, result.finalUnionCells, "final_union_cells, K=$k")
            assertEquals(if (k >= 1) "window_mean" else "union", result.mode, "mode, K=$k")
        }
        println("C3: window aging on the 5 x 1 strip exact for K = 1, 2, 3, -1")
    }

    // ---------------------------------------------------------------- C4: boundary anchors

    /**
     * C4 (TC-6): 10 x 10, r = 1, one row each: (1000,550), (999,550), (100,550), (1000,1000),
     * (0,0) cover 1, 4, 5, 0, 3 cells (far edge, T5/T14, clipping).
     */
    @Test
    fun c4BoundaryAnchors() {
        val cases = listOf(
            longArrayOf(1000, 550, 1),
            longArrayOf(999, 550, 4),
            longArrayOf(100, 550, 5),
            longArrayOf(1000, 1000, 0),
            longArrayOf(0, 0, 3),
        )
        for ((xCm, yCm, expected) in cases) {
            val result = diskSingleRow(10, 10, 1, xCm.toInt(), yCm.toInt())
            assertEquals(expected, result.series[0].coveredCells, "anchor ($xCm, $yCm)")
        }
        println("C4: boundary anchors 1, 4, 5, 0, 3 cells")
    }

    // ---------------------------------------------------------------- C5: coincident devices

    /**
     * C5 (TC-11, T7): the golden rows duplicated as 3 devices at the same position give the same
     * counts as one device; two devices at (250,550) and (300,600) at one time cover 8 cells.
     */
    @Test
    fun c5CoincidentDevicesAndIds() {
        val single = runDisk(10, 10, 1, -1, 1, 2, listOf(TraceRow(1, 0, 250, 550), TraceRow(2, 0, 300, 600)))
        val tripled = ArrayList<TraceRow>()
        for (t in 1..2) {
            val (x, y) = if (t == 1) 250 to 550 else 300 to 600
            for (id in 0 until 3) tripled.add(TraceRow(t, id, x, y))
        }
        val three = runDisk(10, 10, 1, -1, 3, 2, tripled)
        assertEquals(single.series, three.series, "three coincident devices give the same series")
        assertEquals(single.finalUnionCells, three.finalUnionCells, "three coincident devices, final union")

        val twoInOne = runDisk(10, 10, 1, -1, 2, 1, listOf(TraceRow(1, 0, 250, 550), TraceRow(1, 1, 300, 600)))
        assertEquals(8L, twoInOne.series[0].coveredCells, "two devices at the two golden anchors in one time")
        assertEquals(8L, twoInOne.finalUnionCells)
        println("C5: coincident devices and the union of two anchors exact")
    }

    // ---------------------------------------------------------------- C6: empty inputs

    /**
     * C6 (TC-13, REQ-E-23): the three empty traces (N=0,T=0; N=0,T=3; N=1,T=0) with K=-1. The
     * series is empty for T=0 and has T rows t,0,0 for N=0; the summary has total_cells = W·L,
     * final_union_cells = 0, percent_num = 0, percent_den = W·L.
     */
    @Test
    fun c6EmptyInputs() {
        withTempDir { dir ->
            val cases = listOf(
                Triple(0, 0, emptyList<TraceRow>()),
                Triple(0, 3, emptyList<TraceRow>()),
                Triple(1, 0, emptyList<TraceRow>()),
            )
            val traces = listOf("n0t0", "n0t3", "n1t0")
            for ((index, c) in cases.withIndex()) {
                val (devices, duration, rows) = c
                val trace = dir.resolve("${traces[index]}.kvt")
                KvTrace.write(trace, meta(10, 10, devices, duration, version = 1), rows)
                val prefix = dir.resolve(traces[index])
                val result = CoverageCore(Area(10, 10), DiskRange(1), -1).run(trace, prefix)
                assertEquals(duration, result.series.size, "series rows of ${traces[index]}")
                assertTrue(
                    result.series.all { it.coveredCells == 0L && it.historyCells == 0L },
                    "zeros of ${traces[index]}",
                )
                assertEquals(0L, result.finalUnionCells, "final_union_cells of ${traces[index]}")
                assertEquals(0L, result.percentNum, "percent_num of ${traces[index]}")
                assertEquals(100L, result.percentDen, "percent_den = W·L of ${traces[index]}")
                assertEquals("union", result.mode)
                val summary = read(dir.resolve("${traces[index]}.summary.csv"))
                assertTrue(summary.contains("percent_num=0\npercent_den=100\n"), "summary of ${traces[index]}")
                if (duration == 0) {
                    assertEquals(0, result.series.size, "T = 0 has no series rows")
                } else {
                    for (t in 1..duration) {
                        assertEquals(SeriesRow(t, 0, 0), result.series[t - 1], "row t=$t of ${traces[index]}")
                    }
                }
            }
        }
        println("C6: the three empty traces give T zero rows and percent 0/100")
    }

    // ---------------------------------------------------------------- C7: invalid settings

    /**
     * C7 (TC-14, settings errors of the core): area 10x11 is E20, K = 3 with T = 2 is E22,
     * radius -1 and 1.5 are E21, an unknown range name is E23; no output file is left.
     *
     * The CLI maps the codes to exit 2 (4 for E23); the core throws [CoreException]
     * with the code and the `core: E<nn>: <detail>` message.
     */
    @Test
    fun c7InvalidSettings() {
        val golden = Path.of("kotlin/src/test/resources/formats/golden.kvt")
        withTempDir { dir ->
            val e20 = assertFailsWith<CoreException> {
                CoverageCore(Area(10, 11), DiskRange(1), -1).run(golden, dir.resolve("e20"))
            }
            assertEquals("E20", e20.code)
            assertEquals("core: E20: ", e20.message!!.substring(0, 11))
            assertFalse(Files.exists(dir.resolve("e20.series.csv")))
            assertFalse(Files.exists(dir.resolve("e20.series.csv.part")))

            val e22 = assertFailsWith<CoreException> {
                CoverageCore(Area(10, 10), DiskRange(1), 3).run(golden, dir.resolve("e22"))
            }
            assertEquals("E22", e22.code)
            assertFalse(Files.exists(dir.resolve("e22.summary.csv")))

            val e21a = assertFailsWith<CoreException> { DiskRange(-1) }
            assertEquals("E21", e21a.code)
            val e21b = assertFailsWith<CoreException> {
                RangeModels.from("disk", mapOf("radius_m" to "1.5"))
            }
            assertEquals("E21", e21b.code)
            val e23 = assertFailsWith<CoreException> { RangeModels.from("foo") }
            assertEquals("E23", e23.code)
            val e27a = assertFailsWith<CoreException> {
                CoverageCore(Area(10, 10), ReachRange(), -1).run(golden, dir.resolve("e27a"))
            }
            assertEquals("E27", e27a.code)
            val reachGolden = Path.of("kotlin/src/test/resources/formats/golden-reach.kvt")
            val e27b = assertFailsWith<CoreException> {
                CoverageCore(Area(10, 10), DiskRange(1), -1).run(reachGolden, dir.resolve("e27b"))
            }
            assertEquals("E27", e27b.code)
            assertTrue(RangeModels.from("disk", mapOf("radius_m" to "1")) is DiskRange)
            assertTrue(RangeModels.from("reach") is ReachRange)
            assertFalse(Files.exists(dir.resolve("e27a.series.csv")))
            assertFalse(Files.exists(dir.resolve("e27b.summary.csv")))
        }
        println("C7: E20, E22, E21 (-1 and 1.5), E23, E27; no output file left")
    }

    // ---------------------------------------------------------------- in-memory path

    /**
     * The in-memory path gives exactly the result of reading the same trace bytes from a file:
     * DEF-9 equality included.
     */
    @Test
    fun inMemoryTraceEqualsTheTraceFile() {
        val m = meta(10, 10, 1, 2)
        val rows = listOf(TraceRow(1, 0, 250, 550), TraceRow(2, 0, 300, 600))
        val memory = CoverageCore(Area(10, 10), DiskRange(1), -1).run(m, rows)
        withTempDir { dir ->
            val trace = dir.resolve("hand.kvt")
            KvTrace.write(trace, m, rows)
            val file = CoverageCore(Area(10, 10), DiskRange(1), -1).run(trace, dir.resolve("out"))
            assertEquals(file, memory, "the in-memory path equals the file path")
        }
        println("in-memory: the rendered trace path equals reading the file (DEF-9)")
    }

    // ---------------------------------------------------------------- C8: 64-bit arithmetic

    /**
     * C8 (TC-12, TC-30): `Area(50000, 50000)` has `total_cells = 2 500 000 000` and, for
     * `U_T = 10^9`, `percent_num = 100 000 000 000`, `percent_den = 2 500 000 000` — the summary
     * arithmetic of DEF-8 is 64-bit (no Int32 overflow).
     */
    @Test
    fun c8WideArithmetic() {
        val area = Area(50_000, 50_000)
        val totalCells = area.width.toLong() * area.height.toLong()
        assertEquals(2_500_000_000L, totalCells)
        assertEquals(100_000_000_000L, CoverageCore.percentNum(1_000_000_000L))
        assertEquals(2_500_000_000L, CoverageCore.percentDen(1L, totalCells))
        assertTrue(100_000_000_000L > Int.MAX_VALUE.toLong())
        println("C8: total_cells 2500000000, percent_num 100000000000, percent_den 2500000000 in Long")
    }

    // ---------------------------------------------------------------- C9: thesis-size run

    /**
     * C9 (TC-20): a generated N = 20, T = 600, 5000 x 5000, r = 100, K = -1 run (12 000 rows)
     * completes; the core result equals the exact union count of an independent [BitSet] oracle
     * on the same anchors, and the generator's own trace of the same line gives the same
     * value.
     *
     * The cars are made by `VvSupport.streamCars` with seed 42; the
     * trace has 12 000 rows; its text is about 252 kB.
     */
    @Test
    fun c9ThesisSizeRun() {
        val line = "20,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,"
        val cars = VvSupport.streamCars(line)
        val rows = ArrayList<TraceRow>(20 * 600)
        val bits = BitSet(25_000_000)
        val r2 = 100L * 100L
        for (time in 1..600) {
            for (car in cars) {
                car.move()
                val xCm = KvTrace.toCm(car.position.x)
                val yCm = KvTrace.toCm(car.position.y)
                rows.add(TraceRow(time, car.id, xCm, yCm))
                val ax = xCm / 100
                val ay = yCm / 100
                for (i in maxOf(0, ax - 100)..minOf(4999, ax + 100)) {
                    val dx = (i - ax).toLong()
                    for (j in maxOf(0, ay - 100)..minOf(4999, ay + 100)) {
                        val dy = (j - ay).toLong()
                        if (dx * dx + dy * dy <= r2) bits.set(i * 5000 + j)
                    }
                }
            }
        }
        assertEquals(12_000, rows.size)
        val text = KvTrace.render(meta(5000, 5000, 20, 600), rows)
        assertTrue(text.length in 240_000..270_000, "the trace text is about 252 kB, was ${text.length} bytes")

        val started = System.nanoTime()
        val coreResult = CoverageCore(Area(5000, 5000), DiskRange(100), -1).run(meta(5000, 5000, 20, 600), rows)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val coreValue = coreResult.percentNum.toDouble() / coreResult.percentDen.toDouble()
        val exact = 100.0 * bits.cardinality() / 25_000_000.0
        assertEquals(exact, coreValue, 0.0, "core value = the BitSet union of the anchors")
        assertEquals(bits.cardinality().toLong(), coreResult.finalUnionCells, "final_union_cells")
        val generated = VvSupport.coverageRun(line)
        assertEquals(
            VvSupport.percentage(generated),
            coreValue,
            0.0,
            "the generator's trace of the same line gives the same union",
        )
        assertEquals(25_000_000L, coreResult.totalCells)
        println("C9: 20 cars, T=600, 5000x5000, r=100: 12000 rows, core $elapsedMs ms, value $coreValue")
    }
}
