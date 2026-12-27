// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The `core` CLI (`Core.kt`):
 * `engine.md` §2.1 (REQ-E-1…REQ-E-7), §2.2 (REQ-E-8, REQ-E-20), and the CLI cases of
 * `conformance.md` §3: TC-2…TC-4 (golden C2), TC-13 (empty inputs), TC-14 (invalid settings),
 * TC-20/C9 (thesis-size run), TC-23 (error line, clean failure), TC-24 (only two files),
 * TC-26 (exit codes), TC-29 (settings precedence), TC-70 (reach end to end) and TC-71
 * (E25, E26, E27 and their precedence).
 *
 * Every run is a separate JVM: `java -cp <the test classpath> io.github.maxamiri.CoreKt …`,
 * with `io.github.maxamiri.TraceGenKt` as a second process for the end-to-end test. The golden
 * SHA-256 values are those of `conformance.md` §2 and §2.1.
 */
class CoreCliTest {
    private val formats: Path = Paths.get("kotlin/src/test/resources/formats")
    private val golden: Path = formats.resolve("golden.kvt")
    private val goldenReach: Path = formats.resolve("golden-reach.kvt")

    /** The result of one process: exit code, stdout and stderr. */
    private class Proc(val exit: Int, val stdout: String, val stderr: String)

    /** Runs [mainClass] in a new JVM (no in-process shortcut) and returns exit code, stdout, stderr. */
    private fun exec(mainClass: String, vararg args: String): Proc {
        val java = Paths.get(System.getProperty("java.home"), "bin", "java").toString()
        val command = listOf(java, "-cp", System.getProperty("java.class.path"), mainClass) + args
        val process = ProcessBuilder(command).start()
        val stdout = process.inputStream.readBytes().toString(StandardCharsets.UTF_8)
        val stderr = process.errorStream.readBytes().toString(StandardCharsets.UTF_8)
        assertTrue(process.waitFor(180, TimeUnit.SECONDS), "the process did not end: $command")
        return Proc(process.exitValue(), stdout, stderr)
    }

    /** The `core` CLI as a separate process. */
    private fun core(vararg args: String): Proc = exec("io.github.maxamiri.CoreKt", *args)

    /** The `traceGen` CLI as a separate process. */
    private fun traceGen(vararg args: String): Proc = exec("io.github.maxamiri.TraceGenKt", *args)

    private fun sha256(path: Path): String = KvTrace.sha256Hex(Files.readAllBytes(path))

    private fun lines(path: Path): List<String> = Files.readAllLines(path, StandardCharsets.US_ASCII)

    /** The `key=value` lines of the summary file of [prefix] (REQ-E-11). */
    private fun summaryValues(prefix: Path): Map<String, String> {
        val values = LinkedHashMap<String, String>()
        for (line in lines(Path.of("$prefix.summary.csv"))) {
            val eq = line.indexOf('=')
            if (eq > 0) values[line.substring(0, eq)] = line.substring(eq + 1)
        }
        return values
    }

    private fun <T> withTempDir(block: (Path) -> T): T {
        val dir = Files.createTempDirectory("koverage-corecli-")
        try {
            return block(dir)
        } finally {
            Files.walk(dir).use { stream ->
                stream.sorted(Collections.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    /** Asserts a failed run: exit [code], one stderr line starting [prefix], stdout empty, no output file. */
    private fun assertFailure(p: Proc, code: Int, prefix: String, outPrefix: Path) {
        assertEquals(code, p.exit, "exit code of a failed run (stderr: ${p.stderr.trim()})")
        assertEquals("", p.stdout, "stdout of a failed run (REQ-E-21)")
        assertEquals(1, p.stderr.trim().lines().size, "exactly one stderr line (REQ-E-7): '${p.stderr}'")
        assertTrue(p.stderr.startsWith(prefix), "stderr starts with '$prefix', was '${p.stderr.trim()}'")
        assertTrue(!Files.exists(Path.of("$outPrefix.series.csv")), "no series file on failure")
        assertTrue(!Files.exists(Path.of("$outPrefix.summary.csv")), "no summary file on failure")
        assertTrue(!Files.exists(Path.of("$outPrefix.series.csv.part")), "no series .part file on failure")
        assertTrue(!Files.exists(Path.of("$outPrefix.summary.csv.part")), "no summary .part file on failure")
    }

    /** A valid `kvtrace 1` header with [devices] devices, [duration] time steps and no rows. */
    private fun headerOnlyTrace(path: Path, area: String, devices: Int, duration: Int) {
        val text = "kvtrace 1\n" +
            "area=$area\n" +
            "config_sha256=$GOLDEN_CONFIG_SHA\n" +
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

    // --------------------------------------------------- C2 / TC-2…TC-4: golden, three settings

    /**
     * C2 / TC-2, TC-3, TC-4: the golden trace with K = −1, 1, 2 through the CLI gives the six
     * SHA-256 of `conformance.md` §2, and both files are byte-identical to the files of the
     * in-process `CoverageCore`. Stdout is empty and stderr has no line.
     */
    @Test
    fun c2GoldenTraceThreeSettingsThroughTheCli() {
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
                val prefix = dir.resolve("golden-k$k")
                val p = core(
                    "--trace", golden.toString(),
                    "--area", "10x10",
                    "--radius-m", "1",
                    "--history", "$k",
                    "--out", prefix.toString(),
                )
                assertEquals(0, p.exit, "exit 0 for K = $k (stderr: ${p.stderr.trim()})")
                assertEquals("", p.stdout, "REQ-E-21: nothing on stdout for K = $k")
                assertEquals("", p.stderr, "no stderr line on success for K = $k")
                assertEquals(seriesSha, sha256(Path.of("$prefix.series.csv")), "series SHA-256 of K = $k")
                assertEquals(summarySha, sha256(Path.of("$prefix.summary.csv")), "summary SHA-256 of K = $k")

                val inProcess = dir.resolve("in-process-k$k")
                CoverageCore(Area(10, 10), DiskRange(1), k).run(golden, inProcess)
                assertTrue(
                    Files.readAllBytes(Path.of("$prefix.series.csv"))
                        .contentEquals(Files.readAllBytes(Path.of("$inProcess.series.csv"))),
                    "the CLI series is byte-identical to the in-process series for K = $k",
                )
                assertTrue(
                    Files.readAllBytes(Path.of("$prefix.summary.csv"))
                        .contentEquals(Files.readAllBytes(Path.of("$inProcess.summary.csv"))),
                    "the CLI summary is byte-identical to the in-process summary for K = $k",
                )
                println("C2 via the CLI, K=$k: $seriesSha $summarySha")
            }
        }
    }

    // ------------------------------------------------------- TC-70: the reach model end to end

    /**
     * TC-70: the `kvtrace 2` example of `conformance.md` §2.1 with `--area 10x10 --history -1`
     * and no `--radius-m` gives the two v2 files of §2.1 (`377f7f6c…`, `c71459b5…`); the golden
     * trace rewritten as `kvtrace 2` with `reach_cm = 100` in both rows gives the golden `disk`
     * result (`1,5,5` / `2,5,8`, union 8, `800/100`).
     */
    @Test
    fun tc70ReachModelEndToEndThroughTheCli() {
        withTempDir { dir ->
            val prefix = dir.resolve("reach")
            val p = core(
                "--trace",
                goldenReach.toString(),
                "--area",
                "10x10",
                "--history",
                "-1",
                "--out",
                prefix.toString(),
            )
            assertEquals(0, p.exit, "exit 0 of the §2.1 example (stderr: ${p.stderr.trim()})")
            assertEquals("", p.stdout, "REQ-E-21: nothing on stdout")
            assertEquals(
                "377f7f6c7f6b7eb01e2f5a0bf15c0aff4a3a6949f87def50b75123bcdf9dd1eb",
                sha256(Path.of("$prefix.series.csv")),
                "series SHA-256 of the kvtrace 2 example (§2.1)",
            )
            assertEquals(
                "c71459b5991c30abe8675acfdff24a5f940e32cdb3225db65bfabca120305466",
                sha256(Path.of("$prefix.summary.csv")),
                "summary SHA-256 of the kvtrace 2 example (§2.1)",
            )
            val series = lines(Path.of("$prefix.series.csv"))
            assertEquals("koverage-coverage-series v2", series[0])
            assertEquals("range=reach", series[3])
            assertEquals(listOf("1,9,9", "2,1,9"), series.drop(6), "the two series rows of §2.1")

            // The golden trace as a kvtrace 2 with reach_cm = 100: the disk model with r = 1 (L-9).
            val reach100 = dir.resolve("golden-reach100.kvt")
            Files.writeString(
                reach100,
                "kvtrace 2\n" +
                    "area=10x10\n" +
                    "config_sha256=$GOLDEN_CONFIG_SHA\n" +
                    "devices=1\n" +
                    "dt=1\n" +
                    "duration=2\n" +
                    "generator=hand\n" +
                    "generator_version=1\n" +
                    "params=\n" +
                    "reach_model=LogDistance\n" +
                    "seed=none\n" +
                    "t,id,x_cm,y_cm,reach_cm\n" +
                    "1,0,250,550,100\n" +
                    "2,0,300,600,100\n",
                StandardCharsets.US_ASCII,
            )
            val diskPrefix = dir.resolve("reach100")
            val q = core(
                "--trace",
                reach100.toString(),
                "--area",
                "10x10",
                "--history",
                "-1",
                "--out",
                diskPrefix.toString(),
            )
            assertEquals(0, q.exit, "exit 0 of the reach-100 trace (stderr: ${q.stderr.trim()})")
            val reach100Series = lines(Path.of("$diskPrefix.series.csv"))
            assertEquals("koverage-coverage-series v2", reach100Series[0], "v2 series header of a reach run")
            assertEquals("range=reach", reach100Series[3], "the range line of a reach run")
            assertEquals(
                listOf("1,5,5", "2,5,8"),
                reach100Series.drop(6),
                "reach_cm = 100 gives the golden disk rows (L-9)",
            )
            val summary = summaryValues(diskPrefix)
            assertEquals("8", summary.getValue("final_union_cells"), "union of the reach-100 trace")
            assertEquals("800", summary.getValue("percent_num"), "percent_num of the reach-100 trace")
            assertEquals("100", summary.getValue("percent_den"), "percent_den of the reach-100 trace")
            println("TC-70 via the CLI: the v2 example 377f7f6c… / c71459b5…, and reach 100 = disk r = 1")
        }
    }

    // --------------------------------------------------- TC-24: only the two output files are new

    /** TC-24 / REQ-E-20: the trace is unchanged and only `<prefix>.series.csv` and `.summary.csv` are new. */
    @Test
    fun tc24OnlyTheTwoOutputFilesAreWritten() {
        withTempDir { dir ->
            val trace = dir.resolve("t.kvt")
            Files.copy(golden, trace)
            val before = Files.readAllBytes(trace)
            val prefix = dir.resolve("out")
            val p = core(
                "--trace", trace.toString(),
                "--area", "10x10",
                "--radius-m", "1",
                "--history", "-1",
                "--out", prefix.toString(),
            )
            assertEquals(0, p.exit, "exit 0 (stderr: ${p.stderr.trim()})")
            assertTrue(before.contentEquals(Files.readAllBytes(trace)), "REQ-E-20: the trace is unchanged")
            val names = Files.list(dir).use { stream -> stream.map { it.fileName.toString() }.sorted().toList() }
            assertEquals(
                listOf("out.series.csv", "out.summary.csv", "t.kvt"),
                names,
                "TC-24: only the two output files are new in the directory",
            )
            println("TC-24: only out.series.csv and out.summary.csv are new; the trace is unchanged")
        }
    }

    // ---------------------------------------------------------------- TC-23: error line, no file

    /**
     * TC-23: a parse error gives one `kvtrace: E<nn> line <n>: <detail>` line (REQ-T-15) and a
     * settings error one `core: E<nn>: <detail>` line (REQ-E-7); exit 2; no `.csv` and no `.part`.
     */
    @Test
    fun tc23ErrorLineAndCleanFailureThroughTheCli() {
        withTempDir { dir ->
            val parsePrefix = dir.resolve("parse")
            val parseError = core(
                "--trace", formats.resolve("errors/e11-x-too-big.kvt").toString(),
                "--area", "10x10",
                "--radius-m", "1",
                "--history", "-1",
                "--out", parsePrefix.toString(),
            )
            assertFailure(parseError, 2, "kvtrace: E11 line 12: ", parsePrefix)

            val parsePrefix2 = dir.resolve("parse2")
            val headerError = core(
                "--trace", formats.resolve("errors/e01-bom.kvt").toString(),
                "--area", "10x10",
                "--radius-m", "1",
                "--history", "-1",
                "--out", parsePrefix2.toString(),
            )
            assertFailure(headerError, 2, "kvtrace: E01 line 1: ", parsePrefix2)

            val settingsPrefix = dir.resolve("settings")
            val settingsError = core(
                "--trace", golden.toString(),
                "--area", "10x11",
                "--radius-m", "1",
                "--history", "-1",
                "--out", settingsPrefix.toString(),
            )
            assertFailure(settingsError, 2, "core: E20: area 10x11 does not match the trace area 10x10", settingsPrefix)
            println("TC-23: a parse error is one kvtrace: line, a settings error one core: line; no file left")
        }
    }

    // -------------------------------------------------------------------- TC-26: the exit-code matrix

    /** TC-26 / REQ-E-6: valid 0; parse error 2; settings error 2; unknown range model 4. */
    @Test
    fun tc26ExitCodeMatrix() {
        withTempDir { dir ->
            val valid = core(
                "--trace", golden.toString(),
                "--area", "10x10",
                "--radius-m", "1",
                "--history", "-1",
                "--out", dir.resolve("valid").toString(),
            )
            assertEquals(0, valid.exit, "exit 0 for a valid run")
            assertEquals("", valid.stderr, "no stderr line for a valid run")

            val parse = core(
                "--trace", formats.resolve("errors/e11-x-too-big.kvt").toString(),
                "--area", "10x10",
                "--radius-m", "1",
                "--history", "-1",
                "--out", dir.resolve("parse").toString(),
            )
            assertFailure(parse, 2, "kvtrace: E11 line 12: ", dir.resolve("parse"))

            val settings = core(
                "--trace", golden.toString(),
                "--area", "10x11",
                "--radius-m", "1",
                "--history", "-1",
                "--out", dir.resolve("settings").toString(),
            )
            assertFailure(settings, 2, "core: E20: ", dir.resolve("settings"))

            val range = core(
                "--trace", golden.toString(),
                "--area", "10x10",
                "--radius-m", "1",
                "--history", "-1",
                "--range", "foo",
                "--out", dir.resolve("range").toString(),
            )
            assertFailure(range, 4, "core: E23: unknown range model 'foo'", dir.resolve("range"))
            println("TC-26: exit codes 0 (valid), 2 (parse error), 2 (settings error), 4 (unknown range)")
        }
    }

    // -------------------------------------------------------------------- TC-14: invalid settings

    /**
     * TC-14: `K = 3` with `T = 2` → E22; `--area 10x11` → E20; `--radius-m -1` → E21;
     * `--radius-m 1.5` → E21; `--range foo` → E23 (exit 4); missing `--out` → E24; exit 2
     * otherwise; no output file.
     */
    @Test
    fun tc14InvalidSettingsThroughTheCli() {
        val cases = listOf(
            Triple(
                listOf("--area", "10x10", "--radius-m", "1", "--history", "3"),
                2,
                "core: E22: history 3 exceeds duration 2",
            ),
            Triple(
                listOf("--area", "10x11", "--radius-m", "1", "--history", "-1"),
                2,
                "core: E20: area 10x11 does not match the trace area 10x10",
            ),
            Triple(
                listOf("--area", "10x10", "--radius-m", "-1", "--history", "-1"),
                2,
                "core: E21: radius must be an integer in 0..1000000, was -1",
            ),
            Triple(
                listOf("--area", "10x10", "--radius-m", "1.5", "--history", "-1"),
                2,
                "core: E21: radius must be an integer in 0..1000000, was 1.5",
            ),
            Triple(
                listOf("--area", "10x10", "--radius-m", "1", "--history", "-1", "--range", "foo"),
                4,
                "core: E23: unknown range model 'foo'",
            ),
        )
        withTempDir { dir ->
            var index = 0
            for ((args, code, prefix) in cases) {
                val out = dir.resolve("case${index++}")
                val p = core("--trace", golden.toString(), "--out", out.toString(), *args.toTypedArray())
                assertFailure(p, code, prefix, out)
            }
            val out = dir.resolve("no-out")
            val p = core(
                "--trace",
                golden.toString(),
                "--area",
                "10x10",
                "--radius-m",
                "1",
                "--history",
                "-1",
            )
            assertFailure(p, 2, "core: E24: missing --out", out)
            println("TC-14: E22, E20, E21 (-1), E21 (1.5), E23 (exit 4), E24 (no --out); no output file")
        }
    }

    // ------------------------------------------------------------------- TC-29: settings precedence

    /** TC-29 / REQ-E-7: `--area 10x11` and `K = 3` with `T = 2` give E20 (area before history). */
    @Test
    fun tc29SettingsPrecedence() {
        withTempDir { dir ->
            val out = dir.resolve("precedence")
            val p = core(
                "--trace", golden.toString(),
                "--area", "10x11",
                "--radius-m", "1",
                "--history", "3",
                "--out", out.toString(),
            )
            assertFailure(p, 2, "core: E20: ", out)
            println("TC-29: --area 10x11 and K = 3 with T = 2 give E20 (area before history)")
        }
    }

    // ------------------------------------------------------------- TC-71: E25, E26, E27 and order

    /**
     * TC-71 of `conformance.md` §3.4: (a) the envelope E25 before E26; (b) `--max-cells 99` →
     * E26, `100` → accepted, `0` and `1.5` → E26; (c) `10001x10000` → E26 by default,
     * `10000x10000` → accepted; (d) the `kvtrace 2` example with `--range disk --radius-m 1`
     * or with `--radius-m 1`, and the golden trace with `--range reach` → E27; (e) `--area
     * 10x11` and `--max-cells 99` → E20 (before E26).
     */
    @Test
    fun tc71EnvelopeMaxCellsAndRangeOptions() {
        withTempDir { dir ->
            // (a) E25 before E26: a valid header, area 21474836x21474836, duration 999999999.
            val e25Trace = dir.resolve("e25.kvt")
            headerOnlyTrace(e25Trace, "21474836x21474836", devices = 0, duration = 999_999_999)
            val a = dir.resolve("a")
            val aRun = core(
                "--trace", e25Trace.toString(),
                "--area", "21474836x21474836",
                "--radius-m", "1",
                "--history", "-1",
                "--out", a.toString(),
            )
            assertFailure(aRun, 2, "core: E25: 101*T*W*L exceeds 2^63-1", a)

            // (b) --max-cells on the golden trace.
            val b1 = dir.resolve("b1")
            assertFailure(
                core(
                    "--trace", golden.toString(),
                    "--area", "10x10", "--radius-m", "1", "--history", "-1",
                    "--max-cells", "99",
                    "--out", b1.toString(),
                ),
                2,
                "core: E26: grid 10x10 = 100 cells exceeds max-cells 99",
                b1,
            )
            val b2 = dir.resolve("b2")
            val accepted = core(
                "--trace", golden.toString(),
                "--area", "10x10", "--radius-m", "1", "--history", "-1",
                "--max-cells", "100",
                "--out", b2.toString(),
            )
            assertEquals(0, accepted.exit, "W·L = m is allowed (--max-cells 100), stderr: ${accepted.stderr}")
            val b3 = dir.resolve("b3")
            assertFailure(
                core(
                    "--trace", golden.toString(),
                    "--area", "10x10", "--radius-m", "1", "--history", "-1",
                    "--max-cells", "0",
                    "--out", b3.toString(),
                ),
                2,
                "core: E26: ",
                b3,
            )
            val b4 = dir.resolve("b4")
            assertFailure(
                core(
                    "--trace", golden.toString(),
                    "--area", "10x10", "--radius-m", "1", "--history", "-1",
                    "--max-cells", "1.5",
                    "--out", b4.toString(),
                ),
                2,
                "core: E26: ",
                b4,
            )

            // (c) the default --max-cells 100000000 with 10001x10000 and 10000x10000.
            val big = dir.resolve("big.kvt")
            headerOnlyTrace(big, "10001x10000", devices = 0, duration = 1)
            val c1 = dir.resolve("c1")
            assertFailure(
                core(
                    "--trace", big.toString(),
                    "--area", "10001x10000", "--radius-m", "1", "--history", "-1",
                    "--out", c1.toString(),
                ),
                2,
                "core: E26: grid 10001x10000 = 100010000 cells exceeds max-cells 100000000",
                c1,
            )
            val ok = dir.resolve("ok.kvt")
            headerOnlyTrace(ok, "10000x10000", devices = 0, duration = 1)
            val c2 = dir.resolve("c2")
            val okRun = core(
                "--trace", ok.toString(),
                "--area", "10000x10000", "--radius-m", "1", "--history", "-1",
                "--out", c2.toString(),
            )
            assertEquals(0, okRun.exit, "W·L = 10^8 is accepted by default, stderr: ${okRun.stderr}")

            // (d) the trace version and the range options: E27.
            val d1 = dir.resolve("d1")
            assertFailure(
                core(
                    "--trace", goldenReach.toString(),
                    "--area", "10x10", "--history", "-1",
                    "--range", "disk", "--radius-m", "1",
                    "--out", d1.toString(),
                ),
                2,
                "core: E27: --range disk with a kvtrace 2 trace",
                d1,
            )
            val d2 = dir.resolve("d2")
            assertFailure(
                core(
                    "--trace", goldenReach.toString(),
                    "--area", "10x10", "--history", "-1",
                    "--radius-m", "1",
                    "--out", d2.toString(),
                ),
                2,
                "core: E27: --radius-m with a kvtrace 2 trace",
                d2,
            )
            val d3 = dir.resolve("d3")
            assertFailure(
                core(
                    "--trace", golden.toString(),
                    "--area", "10x10", "--history", "-1",
                    "--range", "reach",
                    "--out", d3.toString(),
                ),
                2,
                "core: E27: --range reach with a kvtrace 1 trace",
                d3,
            )

            // (e) E20 before E26.
            val e = dir.resolve("e")
            assertFailure(
                core(
                    "--trace", golden.toString(),
                    "--area", "10x11", "--radius-m", "1", "--history", "-1",
                    "--max-cells", "99",
                    "--out", e.toString(),
                ),
                2,
                "core: E20: ",
                e,
            )
            println("TC-71: E25 before E26; --max-cells 99/100/0/1.5; 10001x10000 vs 10000x10000; E27; E20 before E26")
        }
    }

    // ---------------------------------------------------- the Kotlin implementation envelope

    /**
     * The Kotlin implementation envelope (`IMPLEMENTING.md` §1, `conformance.md` §1): the core
     * accepts `W·L <= 2^31 − 1` only (`last` is an `IntArray`) and the spec assigns no E-code to
     * the condition. With `--max-cells` above `2^31 − 1` the settings checks pass and the core's
     * `require` fails: the CLI reports the message as one `core: ` line and exits 2, with no
     * output file.
     */
    @Test
    fun kotlinGridEnvelopeIsReportedWithoutAnECode() {
        withTempDir { dir ->
            val trace = dir.resolve("env.kvt")
            headerOnlyTrace(trace, "50000x50000", devices = 0, duration = 1)

            val byDefault = dir.resolve("default")
            assertFailure(
                core(
                    "--trace", trace.toString(),
                    "--area", "50000x50000", "--radius-m", "1", "--history", "-1",
                    "--out", byDefault.toString(),
                ),
                2,
                "core: E26: grid 50000x50000 = 2500000000 cells exceeds max-cells 100000000",
                byDefault,
            )

            val out = dir.resolve("envelope")
            val p = core(
                "--trace", trace.toString(),
                "--area", "50000x50000", "--radius-m", "1", "--history", "-1",
                "--max-cells", "2500000000",
                "--out", out.toString(),
            )
            assertFailure(
                p,
                2,
                "core: the grid 50000x50000 = 2500000000 cells exceeds the IntArray limit",
                out,
            )
            println("envelope: W·L = 2 500 000 000 with --max-cells 2500000000 -> one core: line, exit 2")
        }
    }

    /**
     * A failure of the environment (REQ-E-6: outside the contract): a trace path that does not
     * exist is reported as one `core: <reason>` line with exit 1, not as an `E<nn>` validation
     * error, and no output file is written.
     */
    @Test
    fun environmentFailureIsExitOneWithoutAnECode() {
        withTempDir { dir ->
            val out = dir.resolve("no-trace")
            val p = core(
                "--trace",
                dir.resolve("missing.kvt").toString(),
                "--area",
                "10x10",
                "--radius-m",
                "1",
                "--history",
                "-1",
                "--out",
                out.toString(),
            )
            assertEquals(1, p.exit, "exit 1 for a missing trace file")
            assertEquals("", p.stdout, "stdout of a failed run")
            assertEquals(1, p.stderr.trim().lines().size, "one stderr line")
            assertTrue(
                p.stderr.startsWith("core: NoSuchFileException: "),
                "the line names the reason, was '${p.stderr.trim()}'",
            )
            assertTrue(!Files.exists(Path.of("$out.series.csv")), "no series file")
            assertTrue(!Files.exists(Path.of("$out.summary.csv")), "no summary file")
            println("environment: a missing trace file is exit 1, one core: line, no output file")
        }
    }

    // -------------------------------------------------------------- TC-13: the empty inputs

    /**
     * TC-13 / C6 / REQ-E-23: `T = 0` (header only, no rows), `N = 0, T = 3` (three rows
     * `1,0,0` / `2,0,0` / `3,0,0`), `N = 1, T = 0`, `K = −1`: exit 0, `final_union_cells = 0`,
     * `percent_num = 0`, `percent_den = W·L`.
     */
    @Test
    fun tc13EmptyInputsThroughTheCli() {
        val cases = listOf(
            Triple("empty-n0-t0.kvt", emptyList<String>(), "duration=0"),
            Triple("n0-t3.kvt", listOf("1,0,0", "2,0,0", "3,0,0"), "duration=3"),
            Triple("n1-t0.kvt", emptyList<String>(), "duration=0"),
        )
        withTempDir { dir ->
            for ((name, rows, durationLine) in cases) {
                val prefix = dir.resolve(name)
                val p = core(
                    "--trace", formats.resolve("valid/$name").toString(),
                    "--area", "10x10",
                    "--radius-m", "1",
                    "--history", "-1",
                    "--out", prefix.toString(),
                )
                assertEquals(0, p.exit, "exit 0 for $name (stderr: ${p.stderr.trim()})")
                val series = lines(Path.of("$prefix.series.csv"))
                assertEquals("koverage-coverage-series v1", series[0], "v1 series header of $name")
                assertEquals("t,covered_cells,history_cells", series[5], "column header of $name")
                assertEquals(rows, series.drop(6), "the series rows of $name")
                val summary = lines(Path.of("$prefix.summary.csv"))
                assertEquals(13, summary.size, "thirteen summary lines of $name")
                assertTrue(durationLine in summary, "$durationLine in $name")
                assertEquals("window_sum=0", summary[8], "window_sum of $name")
                assertEquals("final_union_cells=0", summary[10], "final_union_cells of $name")
                assertEquals("percent_num=0", summary[11], "percent_num of $name")
                assertEquals("percent_den=100", summary[12], "percent_den of $name")
                println("TC-13 $name: ${rows.size} series rows, union 0, 0/100")
            }
        }
    }

    // --------------------------------------------------------- TC-20 / C9: the thesis-size run

    /**
     * TC-20 / C9: the generated N = 20, T = 600, 5000×5000 trace with `r = 100`, `K = −1`
     * (12 000 rows) run through the CLI: it completes and both output files are byte-identical to
     * those of the in-process `CoverageCore` on the same trace.
     */
    @Test
    fun tc20ThesisSizeRunThroughTheCli() {
        val line = "20,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,"
        withTempDir { dir ->
            val trace = dir.resolve("t20.kvt")
            val gen = traceGen("--line", line, "--out", trace.toString())
            assertEquals(0, gen.exit, "traceGen exit 0 (stderr: ${gen.stderr.trim()})")
            assertEquals(12_000, lines(trace).size - 12, "12 000 data rows of the thesis-size trace")

            val prefix = dir.resolve("cli")
            val started = System.nanoTime()
            val p = core(
                "--trace", trace.toString(),
                "--area", "5000x5000",
                "--radius-m", "100",
                "--history", "-1",
                "--out", prefix.toString(),
            )
            val cliMillis = (System.nanoTime() - started) / 1_000_000
            assertEquals(0, p.exit, "exit 0 of the thesis-size run (stderr: ${p.stderr.trim()})")
            assertEquals("", p.stdout, "REQ-E-21: nothing on stdout")

            val inProcess = dir.resolve("in-process")
            CoverageCore(Area(5000, 5000), DiskRange(100), -1).run(trace, inProcess)
            assertTrue(
                Files.readAllBytes(Path.of("$prefix.series.csv"))
                    .contentEquals(Files.readAllBytes(Path.of("$inProcess.series.csv"))),
                "C9: the CLI series is byte-identical to the in-process series",
            )
            assertTrue(
                Files.readAllBytes(Path.of("$prefix.summary.csv"))
                    .contentEquals(Files.readAllBytes(Path.of("$inProcess.summary.csv"))),
                "C9: the CLI summary is byte-identical to the in-process summary",
            )
            val summary = summaryValues(prefix)
            assertEquals("600", summary.getValue("duration"), "duration of the thesis-size run")
            assertEquals("25000000", summary.getValue("total_cells"), "total_cells of the thesis-size run")
            assertEquals("union", summary.getValue("mode"), "mode of K = −1")
            assertEquals(600, lines(Path.of("$prefix.series.csv")).size - 6, "600 series rows")
            println("TC-20/C9: N=20, T=600, 5000x5000, r=100, K=-1 through the CLI in $cliMillis ms")
        }
    }

    // ------------------------------------------------------------- the two CLIs end to end

    /**
     * `traceGen`, then `core`, as separate processes, for every Kotlin generator and for the
     * history modes: the summary and the series equal the in-process result of the same line.
     */
    @Test
    fun traceGenAndCoreEndToEnd() {
        val lines = listOf(
            "5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,",
            "6,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,",
            "7,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,",
            "5,5000,5000,600,50,RandomWaypoint,5,15,0,42,30,",
            "5,5000,5000,600,50,RandomWaypoint,5,15,0,42,600,",
            "3,1000,1000,50,10,RandomWaypoint,1,3,0,7,-1,",
            "5,5000,5000,600,50,GaussMarkov,5,15,0,42,-1,,alpha=0.75;meanSpeed=10;velocityStdDev=2",
            "5,5000,5000,600,50,Boundless,5,15,0,42,-1,,maxAccel=1.5;maxTurn=1.5707963267948966",
            "5,5000,5000,600,50,SmoothRandom,5,15,0,42,-1,," +
                "prefSpeeds=5:0.25|10:0.25|15:0.25;maxAccel=1;minAccel=-1;" +
                "speedChangeRate=0.016666666666666666;directionChangeRate=0.016666666666666666;" +
                "curveTimeMin=2;curveTimeMax=10",
        )
        withTempDir { dir ->
            for (line in lines) {
                val cfg = KvTraceGen.config(line)
                val trace = dir.resolve("trace.kvt")
                val gen = traceGen("--line", line, "--out", trace.toString())
                assertEquals(0, gen.exit, "traceGen exit 0 for $line: ${gen.stderr.trim()}")
                assertEquals("", gen.stderr, "no stderr line of traceGen for $line")

                val prefix = dir.resolve("out")
                val p = core(
                    "--trace", trace.toString(),
                    "--area", "${cfg.area.width}x${cfg.area.height}",
                    "--radius-m", "${cfg.radius.toInt()}",
                    "--history", "${cfg.history}",
                    "--out", prefix.toString(),
                )
                assertEquals(0, p.exit, "core exit 0 for $line: ${p.stderr.trim()}")
                assertEquals("", p.stderr, "no stderr line of core for $line")

                val expected = VvSupport.coverageRun(line)
                val summary = summaryValues(prefix)
                assertEquals("${expected.percentNum}", summary.getValue("percent_num"), "percent_num of $line")
                assertEquals("${expected.percentDen}", summary.getValue("percent_den"), "percent_den of $line")
                assertEquals("${cfg.duration}", summary.getValue("duration"), "duration of $line")
                val windows = if (cfg.history < 1) 1 else cfg.duration - cfg.history + 1
                assertEquals("$windows", summary.getValue("window_count"), "window_count of $line (DEF-8)")
                assertEquals(
                    expected.series.map { "${it.t},${it.coveredCells},${it.historyCells}" },
                    lines(Path.of("$prefix.series.csv")).drop(6),
                    "the series of $line",
                )
            }
        }
    }

    // ------------------------------------------------------------------ E24: the option errors

    /**
     * REQ-E-1 and REQ-E-7: an unknown option, a duplicated option, a missing value and a missing
     * required option (`--trace`, `--area`, `--history`, `--out`, and `--radius-m` for the disk
     * model) are E24 (exit 2); the line ends with the usage text of `CoreCli.USAGE`.
     */
    @Test
    fun e24OptionErrorsAndUsageText() {
        withTempDir { dir ->
            val out = dir.resolve("out")
            val good = listOf(
                "--trace", golden.toString(),
                "--area", "10x10",
                "--radius-m", "1",
                "--history", "-1",
                "--out", out.toString(),
            )
            val cases = listOf(
                "unknown option" to arrayOf(*good.toTypedArray(), "--fast", "1"),
                "duplicate option" to arrayOf(*good.toTypedArray(), "--area", "10x10"),
                "missing value" to arrayOf(*good.toTypedArray(), "--max-cells"),
                "missing --trace" to good.filterIndexed { i, _ -> i !in 0..1 }.toTypedArray(),
                "missing --area" to good.filterIndexed { i, _ -> i !in 2..3 }.toTypedArray(),
                "missing --history" to good.filterIndexed { i, _ -> i !in 6..7 }.toTypedArray(),
                "missing --out" to good.filterIndexed { i, _ -> i !in 8..9 }.toTypedArray(),
                "missing --radius-m for disk" to good.filterIndexed { i, _ -> i !in 4..5 }.toTypedArray(),
            )
            for ((what, args) in cases) {
                val p = core(*args)
                assertFailure(p, 2, "core: E24: ", out)
                assertTrue(
                    p.stderr.trim().endsWith(CoreCli.USAGE),
                    "$what: the E24 line ends with the usage text, was '${p.stderr.trim()}'",
                )
            }
            // The usage text is the one the task report records; no other option exists.
            assertEquals(
                "usage: core --trace <path> --area WxL --history <int> --out <prefix> " +
                    "[--range disk|reach] [--radius-m <int>] [--max-cells <int>]",
                CoreCli.USAGE,
                "the usage text of the CLI",
            )
            println("E24: the seven option errors of REQ-E-1, each one line ending with the usage text")
        }
    }

    private companion object {
        // The `config_sha256` of the golden trace and of the hand-made traces of §2.
        const val GOLDEN_CONFIG_SHA = "427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b"
    }
}
