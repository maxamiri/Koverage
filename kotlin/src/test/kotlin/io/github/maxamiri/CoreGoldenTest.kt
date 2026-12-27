// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Golden example of `conformance.md` §2 and §2.1 at core level (C2, TC-2…TC-4, TC-70).
 *
 * The six SHA-256 of §2 (series and summary, K = -1, 1, 2) must be the bytes of the core's
 * output files; the v2 files of the `kvtrace 2` example must be the bytes of §2.1.
 */
class CoreGoldenTest {
    private val formats: Path = Paths.get("kotlin/src/test/resources/formats")

    private fun sha256(file: Path): String = KvTrace.sha256Hex(Files.readAllBytes(file))

    private fun <T> withTempDir(block: (Path) -> T): T {
        val dir = Files.createTempDirectory("koverage-golden-")
        try {
            return block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    /** C2: the golden trace with K = -1, 1, 2 gives the six SHA-256 of `conformance.md` §2. */
    @Test
    fun c2GoldenTraceThreeSettings() {
        val cases = listOf(
            Triple(
                -1,
                "fb7e5453626c9427f4f8eb49b45d96d72caabf0f0e45f364b1cae60ca2b757ee",
                "82f56b2a55bcf53a42905995f3c504259e022a1f90d55553b0fe508c0e8d2d1f",
            ),
            Triple(
                1,
                "ca7b2280a6087b9ff9f23ca7f4e1f3a9a8bf71299996018475d71e06aed0b0a3",
                "5b171e0d6e2ee7c7d2244087ac0a2f0da8be76d44686fe411d822301051f22de",
            ),
            Triple(
                2,
                "e4df362925a824f2a91260864def51fa775260b3ea01e64ccc39c1962081dbb3",
                "83ffa67ae7e0eadc948963188d117126f1ec5418c070b68bb8b0efb74d032786",
            ),
        )
        withTempDir { dir ->
            for ((k, seriesSha, summarySha) in cases) {
                val prefix = dir.resolve("golden-$k")
                val result = CoverageCore(Area(10, 10), DiskRange(1), k).run(formats.resolve("golden.kvt"), prefix)
                assertEquals(seriesSha, sha256(Path.of("$prefix.series.csv")), "series SHA-256 of K = $k")
                assertEquals(summarySha, sha256(Path.of("$prefix.summary.csv")), "summary SHA-256 of K = $k")
                assertEquals(2, result.series.size, "two series rows of K = $k")
                println("C2: K=$k series $seriesSha summary $summarySha")
            }
        }
    }

    /** C2: the golden rows and the summary values of §2 for K = -1, 1, 2 (DEF-8, L-8). */
    @Test
    fun c2GoldenValues() {
        val golden = formats.resolve("golden.kvt")
        withTempDir { dir ->
            val kMinus1 = CoverageCore(Area(10, 10), DiskRange(1), -1).run(golden, dir.resolve("m1"))
            assertEquals(listOf(SeriesRow(1, 5, 5), SeriesRow(2, 5, 8)), kMinus1.series)
            assertEquals("union", kMinus1.mode)
            assertEquals(800L, kMinus1.percentNum)
            assertEquals(100L, kMinus1.percentDen)
            assertEquals(8L, kMinus1.finalUnionCells)

            val k1 = CoverageCore(Area(10, 10), DiskRange(1), 1).run(golden, dir.resolve("k1"))
            assertEquals(listOf(SeriesRow(1, 5, 5), SeriesRow(2, 5, 5)), k1.series)
            assertEquals("window_mean", k1.mode)
            assertEquals(1000L, k1.percentNum)
            assertEquals(200L, k1.percentDen)

            val k2 = CoverageCore(Area(10, 10), DiskRange(1), 2).run(golden, dir.resolve("k2"))
            assertEquals(listOf(SeriesRow(1, 5, 5), SeriesRow(2, 5, 8)), k2.series)
            assertEquals("window_mean", k2.mode)
            assertEquals(800L, k2.percentNum)
            assertEquals(100L, k2.percentDen)
        }
        println("C2: the golden values of K = -1, 1, 2 (800/100, 1000/200, 800/100) exact")
    }

    /**
     * The `kvtrace 2` example of §2.1 (TC-70): reach 150 at anchor (2,5) covers the nine cells
     * with d2 <= 2; reach 0 at (3,6) covers the one cell (3,6); u(2) = 9. The two v2 files have
     * the SHA-256 of §2.1.
     */
    @Test
    fun tc70ReachExampleOfSection21() {
        withTempDir { dir ->
            val prefix = dir.resolve("reach")
            val result = CoverageCore(Area(10, 10), ReachRange(), -1).run(formats.resolve("golden-reach.kvt"), prefix)
            assertEquals(listOf(SeriesRow(1, 9, 9), SeriesRow(2, 1, 9)), result.series)
            assertEquals(9L, result.finalUnionCells)
            assertEquals(
                "377f7f6c7f6b7eb01e2f5a0bf15c0aff4a3a6949f87def50b75123bcdf9dd1eb",
                sha256(Path.of("$prefix.series.csv")),
                "series SHA-256 of the kvtrace 2 example",
            )
            assertEquals(
                "c71459b5991c30abe8675acfdff24a5f940e32cdb3225db65bfabca120305466",
                sha256(Path.of("$prefix.summary.csv")),
                "summary SHA-256 of the kvtrace 2 example",
            )
            val series = Files.readAllLines(Path.of("$prefix.series.csv"))
            assertEquals("koverage-coverage-series v2", series[0])
            assertEquals("range=reach", series[3])
            assertEquals(listOf("1,9,9", "2,1,9"), series.drop(6))
            println("TC-70: the v2 example of §2.1: 377f7f6c… and c71459b5…")
        }
    }

    /** L-9: the golden trace as a `kvtrace 2` with `reach_cm = 100` gives the golden disk result. */
    @Test
    fun reachWithReach100EqualsTheDiskModel() {
        val meta = TraceMeta(
            areaX = 10,
            areaY = 10,
            configSha256 = "427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b",
            devices = 1,
            duration = 2,
            generator = "hand",
            generatorVersion = "1",
            params = "",
            seed = "none",
            version = 2,
            reachModel = "LogDistance",
        )
        val rows = listOf(TraceRow(1, 0, 250, 550, 100), TraceRow(2, 0, 300, 600, 100))
        val reach = CoverageCore(Area(10, 10), ReachRange(), -1).run(meta, rows)
        withTempDir { dir ->
            val disk = CoverageCore(Area(10, 10), DiskRange(1), -1)
                .run(formats.resolve("golden.kvt"), dir.resolve("disk"))
            assertEquals(disk.series, reach.series, "reach 100 = disk r = 1 (L-9)")
            assertEquals(8L, reach.finalUnionCells)
            assertEquals(800L, reach.percentNum)
            assertTrue(reach.series.first().coveredCells == 5L)
        }
        println("L-9: reach_cm=100 equals the disk r=1 counts (1,5,5 / 2,5,8)")
    }
}
