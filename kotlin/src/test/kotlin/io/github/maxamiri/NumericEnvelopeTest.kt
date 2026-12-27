// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The numeric envelope (REQ-E-16, REQ-E-25).
 *
 * 1. [s12EnvelopeCaseComputesTheExactResult] runs the twin (`CoreCli`) at the envelope
 *    `W = L = 5000`, `T = 600`, `K <= 0` (the thesis envelope `W·L <= 25·10^6`, `T <= 600`): one
 *    device that does not move, `r = 50`. The result is checked against the closed form
 *    `N(r) = 4r + 1 + 4·Σ isqrt(r² - k²)` (7845 for r = 50) and against the summary
 *    identities of DEF-8 (`K <= 0`: `mode = union`, `window_sum = final_union`, `window_count = 1`,
 *    `percent_den = W·L`, `percent_num = 100·N`), not against a second implementation.
 * 2. [s12The100NPlusDBoundCannotBeReachedInsideTheValidatorsLimits] is the numeric argument
 *    M5 asks for: under the validator's own limits (`REQ-E-25`: `101·T·W·L <= 2^63 - 1`) the
 *    bound `100·N + D <= 2^63 - 1` holds for every admitted input, so no input inside those
 *    limits can reach it.
 * 3. [s12OneStepBeyondTheEnvelopeIsE25] drives the CLI one step beyond that envelope (the
 *    largest `T` it accepts for a 10^8-cell grid is 913 205 152; 913 205 153 is one more): the
 *    twin refuses it with `E25`, exit 2, one line, no output file.
 *
 * A last form of the check — an `IllegalArgumentException` naming
 * `100·N + D > 2^63 - 1` — has no entry point in the twin: `V` is a precondition of
 * `CoverageCore`, the CLI validator refuses an input outside `V` with `E25`, and the only
 * `IllegalArgumentException` the core raises is the `IntArray` limit `W·L <= 2^31 - 1`
 * (`CoreCliTest.kotlinGridEnvelopeIsReportedWithoutAnECode`, TC-87 (f)).
 */
class NumericEnvelopeTest {
    /** The `config_sha256` of the hand pseudo-line of the envelope trace. */
    private val envelopeConfigSha = KvTrace.configSha256("1,5000,5000,600,0,hand,0,0,0,none,-1,")

    /** Runs the `core` CLI in process (`CoreCli.run`); returns its exit code and its stderr text. */
    private fun cli(vararg args: String): Pair<Int, String> {
        val buffer = ByteArrayOutputStream()
        val exit = CoreCli.run(arrayOf(*args), PrintStream(buffer, true, "UTF-8"))
        return exit to buffer.toString("UTF-8")
    }

    private fun <T> withTempDir(block: (Path) -> T): T {
        val dir = Files.createTempDirectory("koverage-envelope-")
        try {
            return block(dir)
        } finally {
            Files.walk(dir).use { stream ->
                stream.sorted(Collections.reverseOrder<Path>()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    /** A valid `kvtrace 1` header with [devices] devices, [duration] time steps and no rows. */
    private fun headerOnlyTrace(path: Path, area: String, devices: Int, duration: Int) {
        val text = "kvtrace 1\n" +
            "area=$area\n" +
            "config_sha256=$envelopeConfigSha\n" +
            "devices=$devices\n" +
            "dt=1\n" +
            "duration=$duration\n" +
            "generator=hand\n" +
            "generator_version=1\n" +
            "params=\n" +
            "seed=none\n" +
            "t,id,x_cm,y_cm\n"
        Files.writeString(path, text, StandardCharsets.US_ASCII)
    }

    /** `N(r) = 4r + 1 + 4·Σ_{k=1..r} isqrt(r² - k²)` with a local integer square root. */
    private fun diskCount(radius: Int): Long {
        var total = 4L * radius + 1
        for (k in 1..radius) {
            val rest = radius.toLong() * radius - k.toLong() * k
            var root = 0L
            while ((root + 1) * (root + 1) <= rest) root++
            total += 4 * root
        }
        return total
    }

    @Test
    fun s12EnvelopeCaseComputesTheExactResult() {
        val count = diskCount(50)
        assertEquals(7845L, count, "N(50) = 7845")

        withTempDir { dir ->
            val trace = dir.resolve("envelope-5000x5000-t600.kvt")
            val meta = TraceMeta(
                areaX = 5000,
                areaY = 5000,
                configSha256 = envelopeConfigSha,
                devices = 1,
                duration = 600,
                generator = "hand",
                generatorVersion = "1",
                params = "",
                seed = "none",
            )
            val rows = (1..600).map { t -> TraceRow(t, 0, 250_000, 250_000) }
            KvTrace.write(trace, meta, rows)

            val out = dir.resolve("out")
            val (exit, stderr) = cli(
                "--trace", trace.toString(),
                "--area", "5000x5000", "--range", "disk", "--radius-m", "50",
                "--history", "-1", "--out", out.toString(),
            )
            assertEquals(0, exit, "the envelope run: exit code (stderr: $stderr)")
            assertEquals("", stderr, "the envelope run writes no stderr line")

            val series = Files.readAllLines(Paths.get("$out.series.csv"), StandardCharsets.US_ASCII)
            assertEquals(
                listOf(
                    "koverage-coverage-series v1",
                    "trace_sha256=${KvTrace.sha256Hex(Files.readAllBytes(trace))}",
                    "area=5000x5000",
                    "radius_m=50",
                    "history=-1",
                    "t,covered_cells,history_cells",
                ),
                series.take(6),
                "the series header",
            )
            assertEquals(6 + 600, series.size, "600 rows, one per time step")
            for (t in 1..600) {
                // the device stands still: S(t) is the same disk at the origin, the anchor is
                // (2500, 2500), r = 50 well inside the 5000 x 5000 grid, so D(c) = N(50) every time
                assertEquals("$t,7845,7845", series[5 + t], "series row t = $t (K <= 0: h(t) = u(t))")
            }

            val summary = Files.readAllLines(Paths.get("$out.summary.csv"), StandardCharsets.US_ASCII)
            val values = LinkedHashMap<String, String>()
            for (line in summary) {
                val eq = line.indexOf('=')
                if (eq > 0) values[line.substring(0, eq)] = line.substring(eq + 1)
            }
            assertEquals("600", values["duration"], "duration")
            assertEquals("25000000", values["total_cells"], "total_cells = W·L")
            assertEquals("union", values["mode"], "K <= 0 is the union mode")
            assertEquals("7845", values["window_sum"], "window_sum = final_union")
            assertEquals("1", values["window_count"], "window_count = 1")
            assertEquals("7845", values["final_union_cells"], "final_union_cells = N(50)")
            assertEquals("784500", values["percent_num"], "percent_num = 100·N")
            assertEquals("25000000", values["percent_den"], "percent_den = W·L")

            // M5: the summary integers fit signed 64-bit; the envelope case is far inside
            val n = values.getValue("final_union_cells").toLong()
            val d = values.getValue("percent_den").toLong()
            assertEquals(25_784_500L, 100L * n + d, "100·N + D at the envelope case")
            assertTrue(100L * n + d <= Long.MAX_VALUE, "100·N + D <= 2^63 - 1")
            assertTrue(101L * 600L * 25_000_000L <= Long.MAX_VALUE, "101·T·W·L = 1.515·10^12 <= 2^63 - 1")
            println("W=L=5000, T=600, r=50, K=-1: 600 rows of 7845, percent 784500/25000000 (100·N+D=25784500)")
        }
    }

    @Test
    fun s12The100NPlusDBoundCannotBeReachedInsideTheValidatorsLimits() {
        // M = (2^63 - 1) div 101 of REQ-E-25 (the largest cells count the validator can admit for T = 1)
        val limit = BigInteger.valueOf(Long.MAX_VALUE)
        val m = limit.divide(BigInteger.valueOf(101))
        assertEquals(BigInteger.valueOf(91_320_515_216_383_918L), m, "M = (2^63 - 1) div 101")

        // The thesis envelope: W·L <= 25·10^6, T <= 600.
        assertEquals(
            BigInteger.valueOf(1_515_000_000_000L),
            BigInteger.valueOf(101).multiply(BigInteger.valueOf(600)).multiply(BigInteger.valueOf(25_000_000L)),
            "101·T·W·L at the thesis envelope",
        )

        // E25 accepts an input iff W·L <= M div T (T >= 1); then W·L·T <= M and
        // 101·T·W·L <= 2^63 - 1. With Nsum <= T·W·L and D = C·W·L <= T·W·L (L-7):
        // 100·Nsum + D <= 100·T·W·L + T·W·L = 101·T·W·L <= 2^63 - 1.
        // The bounds below are the largest grids the validator can admit at each T: the
        // IntArray limit of the Kotlin core (2^31 - 1) and E25's M div T, whichever is smaller.
        for (t in listOf(1L, 2L, 600L, 1_000_000L, 999_999_999L)) {
            val cells = BigInteger.valueOf(2_147_483_647L).min(m.divide(BigInteger.valueOf(t))).toLong()
            val product = hundredAndOne(t, cells)
            assertTrue(product <= limit, "T=$t, W·L=$cells: 101·T·W·L = $product exceeds 2^63 - 1")
            val summary = hundredNPlusD(t, cells)
            assertTrue(summary <= limit, "T=$t, W·L=$cells: 100·N + D <= 101·T·W·L = $summary")
        }

        // Without E25 the grammar does allow an input whose 100·N + D overflows: T = 999 999 999
        // on the default 10^8-cell grid gives 101·T·W·L = 10 100 000 000 000 000 000 > 2^63 - 1.
        // E25 is the check that makes the M5 bound hold; no input inside its limits reaches it.
        val withoutE25 = hundredAndOne(999_999_999L, 100_000_000L)
        assertTrue(withoutE25 > limit, "the grammar alone allows 101·T·W·L = $withoutE25 > 2^63 - 1")

        // For the default 10^8-cell grid the largest T E25 accepts is 913 205 152; 913 205 153 is
        // one step beyond (the refusal of the next test).
        val boundary = 913_205_152L
        assertTrue(
            hundredAndOne(boundary, 100_000_000L) <= limit,
            "T = $boundary is inside the envelope for W·L = 10^8",
        )
        assertTrue(
            hundredAndOne(boundary + 1, 100_000_000L) > limit,
            "T = ${boundary + 1} is one step beyond the envelope for W·L = 10^8",
        )
        println("M = $m; under E25 every admitted input has 100·N + D <= 101·T·W·L <= 2^63 - 1")
    }

    /** `101·t·cells`, the L-7 upper bound of `100·N + D`, as a `BigInteger` (no overflow). */
    private fun hundredAndOne(t: Long, cells: Long): BigInteger =
        BigInteger.valueOf(101).multiply(BigInteger.valueOf(t)).multiply(BigInteger.valueOf(cells))

    /** `100·t·cells + cells`, the largest `100·N + D` an all-covered grid at `T = t` can give. */
    private fun hundredNPlusD(t: Long, cells: Long): BigInteger =
        BigInteger.valueOf(100).multiply(BigInteger.valueOf(t)).multiply(BigInteger.valueOf(cells))
            .add(BigInteger.valueOf(cells))

    @Test
    fun s12OneStepBeyondTheEnvelopeIsE25() {
        withTempDir { dir ->
            val trace = dir.resolve("e25.kvt")
            // valid header, devices = 0, area 10000x10000 (W·L = 10^8 = the default --max-cells),
            // duration = 913 205 153: 101·T·W·L = 9 223 372 045 300 000 000 > 2^63 - 1
            headerOnlyTrace(trace, "10000x10000", devices = 0, duration = 913_205_153)
            val out = dir.resolve("out")
            val (exit, stderr) = cli(
                "--trace", trace.toString(),
                "--area", "10000x10000", "--range", "disk", "--radius-m", "1",
                "--history", "-1", "--out", out.toString(),
            )
            assertEquals(2, exit, "the envelope refusal exits 2 (stderr: $stderr)")
            assertEquals("core: E25: 101*T*W*L exceeds 2^63-1", stderr.trim(), "the one E25 line (REQ-E-7)")
            assertTrue(!Files.exists(Paths.get("$out.series.csv")), "no series file on an E25 refusal")
            assertTrue(!Files.exists(Paths.get("$out.summary.csv")), "no summary file on an E25 refusal")
            println("W·L = 10^8, T = 913 205 153 (one step beyond 913 205 152) -> E25, exit 2")
        }
    }
}
