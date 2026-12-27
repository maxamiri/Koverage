// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The experiment driver of `experiment-driver.md` (§12–§13): TC-D-1…TC-D-8, the
 * worked example of §14 byte for byte, and the checks of REQ-D-11 (order and parallelism),
 * REQ-D-13 (resume), REQ-D-14 (files) and REQ-D-12 (a failed run).
 *
 * The command-line cases run the driver as a separate JVM (`io.github.maxamiri.ExperimentDriverKt`),
 * as `CoreCliTest` runs `core`; `tcD5Resume` uses the in-process seam of [ExperimentDriverCli] to
 * stop the driver after configuration 0, as an interrupted run would be stopped.
 */
class ExperimentDriverTest {
    /** The result of one process: exit code, stdout and stderr. */
    private class Proc(val exit: Int, val stdout: String, val stderr: String)

    /** A stop thrown by the test seam after the first configuration (`tcD5Resume`). */
    private class Stop : RuntimeException("stop")

    /** The single line of TC-D-2 / §14: `1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,` + LF. */
    private val line7 = "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,\n"

    /** Runs [mainClass] in a new JVM (no in-process shortcut) and returns exit code, stdout, stderr. */
    private fun exec(mainClass: String, vararg args: String): Proc {
        val java = Paths.get(System.getProperty("java.home"), "bin", "java").toString()
        val command = listOf(java, "-cp", System.getProperty("java.class.path"), mainClass) + args
        val process = ProcessBuilder(command).start()
        val stdout = process.inputStream.readBytes().toString(StandardCharsets.UTF_8)
        val stderr = process.errorStream.readBytes().toString(StandardCharsets.UTF_8)
        assertTrue(process.waitFor(300, TimeUnit.SECONDS), "the process did not end: $command")
        return Proc(process.exitValue(), stdout, stderr)
    }

    /** The experiment driver as a separate process. */
    private fun driver(vararg args: String): Proc = exec("io.github.maxamiri.ExperimentDriverKt", *args)

    /** The driver on `--config <cfg> --out <out>` and [extra], as a separate process. */
    private fun runOn(cfg: Path, out: Path, vararg extra: String): Proc {
        val args = ArrayList<String>()
        args.addAll(listOf("--config", cfg.toString(), "--out", out.toString()))
        args.addAll(extra)
        return driver(*args.toTypedArray())
    }

    /** Asserts that [a] and [b] have the same bytes, with the message [what]. */
    private fun assertSameBytes(a: Path, b: Path, what: String) {
        assertTrue(Files.readAllBytes(a).contentEquals(Files.readAllBytes(b)), what)
    }

    /** Runs [block] in a fresh temporary directory that is deleted afterwards. */
    private fun <T> withTempDir(block: (Path) -> T): T {
        val dir = Files.createTempDirectory("koverage-driver-test-")
        try {
            return block(dir)
        } finally {
            Files.walk(dir).use { stream ->
                stream.sorted(Collections.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun writeConfig(dir: Path, name: String, text: String): Path {
        val path = dir.resolve(name)
        Files.writeString(path, text, StandardCharsets.UTF_8)
        return path
    }

    private fun lines(path: Path): List<String> = Files.readAllLines(path, StandardCharsets.UTF_8)

    /** The fields of one CSV row, keeping the empty trailing fields. */
    private fun cells(line: String): List<String> = line.split(',')

    private fun results(prefix: Path): List<String> = lines(Path.of("$prefix.results.csv"))

    private fun runs(prefix: Path): List<String> = lines(Path.of("$prefix.runs.csv"))

    /** Asserts a driver error: exit [code], one stderr line `driver: <code>: …`, nothing on stdout. */
    private fun assertDriverError(p: Proc, code: String, prefix: Path?) {
        assertEquals(2, p.exit, "exit code of a driver error (stderr: ${p.stderr.trim()})")
        assertEquals("", p.stdout, "nothing is written to stdout (REQ-D-2)")
        val text = p.stderr.trim()
        assertEquals(1, text.lines().size, "exactly one stderr line (REQ-D-2): '$text'")
        assertTrue(text.startsWith("driver: $code: "), "REQ-D-2: the line is 'driver: $code: <detail>', was '$text'")
        if (prefix != null) {
            for (suffix in listOf(".results.csv", ".runs.csv", ".results.csv.part", ".runs.csv.part")) {
                assertFalse(Files.exists(Path.of("$prefix$suffix")), "REQ-D-2: $prefix$suffix left behind")
            }
        }
    }

    // ------------------------------------------------------ TC-D-1: seed rule and defaults

    @Test
    fun tcD1SeedRuleAndDefaults() {
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", "1,10,10,1,2,RandomWaypoint,0,0,0,42,-1,\n")
            val a = dir.resolve("stride10")
            val p = driver("--config", cfg.toString(), "--out", a.toString(), "--runs", "3", "--seed-stride", "10")
            assertEquals(0, p.exit, "exit 0 (stderr: ${p.stderr.trim()})")
            assertEquals("", p.stdout, "nothing on stdout")
            assertEquals(listOf("42", "52", "62"), runs(a).drop(2).map { cells(it)[4] }, "TC-D-1: seeds 42, 52, 62")

            val b = dir.resolve("default")
            val q = driver("--config", cfg.toString(), "--out", b.toString(), "--runs", "3")
            assertEquals(0, q.exit, "exit 0 without --seed-stride (stderr: ${q.stderr.trim()})")
            assertEquals(listOf("42", "52", "62"), runs(b).drop(2).map { cells(it)[4] }, "TC-D-1: default stride 10")

            val c = dir.resolve("runs1")
            assertDriverError(
                driver("--config", cfg.toString(), "--out", c.toString(), "--runs", "1"),
                "D01",
                c,
            )
            val d = dir.resolve("stride0")
            assertDriverError(
                driver("--config", cfg.toString(), "--out", d.toString(), "--runs", "3", "--seed-stride", "0"),
                "D01",
                d,
            )
            println("TC-D-1: seeds 42, 52, 62 with --seed-stride 10 and by default; --runs 1 and --seed-stride 0 D01")
        }
    }

    // -------------------------------------------------------------- TC-D-2: the worked example

    @Test
    fun tcD2WorkedExampleByteExact() {
        val expectedResults = listOf(
            "# koverage-driver-results v1 spec=1.0.0 codeVersion=1.0.0 " +
                "plan_sha256=04d260d494c7ddc02abca8c3e04bcc02005762a357ceec2238c9574fb1366c71",
            DriverRun.RESULTS_COLUMNS,
            "1.0.0,1.0.0,0,RandomWaypoint,2.1.0,xoshiro256starstar-1.0,disk,,1,10,10,1,2,-1,0,0,0,,7,1,2," +
                "12.500000,0.707107,0.980000,11.520000,13.480000,12.000000,13.000000,ok,",
        )
        val expectedRuns = listOf(
            "# koverage-driver-runs v1 spec=1.0.0 codeVersion=1.0.0 " +
                "plan_sha256=04d260d494c7ddc02abca8c3e04bcc02005762a357ceec2238c9574fb1366c71",
            DriverRun.RUNS_COLUMNS,
            "1.0.0,1.0.0,0,0,7,RandomWaypoint,2.1.0,xoshiro256starstar-1.0,disk," +
                "fee7baa91471fd0cdbaa4e464624fbc581517cce8259935f70e808428b7c3d1b,1300,100,13.000000,ok,",
            "1.0.0,1.0.0,0,1,8,RandomWaypoint,2.1.0,xoshiro256starstar-1.0,disk," +
                "9c286c0e90a1f53afb33a4c9fe0132886aaa6623cc295874f2fa2f62ea6c855c,1200,100,12.000000,ok,",
        )
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", line7)
            val out = dir.resolve("out")
            val p = driver("--config", cfg.toString(), "--out", out.toString(), "--runs", "2", "--seed-stride", "1")
            assertEquals(0, p.exit, "exit 0 (stderr: ${p.stderr.trim()})")
            assertEquals("", p.stdout, "nothing on stdout")
            assertEquals("", p.stderr, "no error line on success")

            assertEquals(expectedResults, results(out), "TC-D-2 / §14: the results file")
            assertEquals(expectedRuns, runs(out), "TC-D-2 / §14: the runs file")
            val resultsText = String(Files.readAllBytes(Path.of("$out.results.csv")), StandardCharsets.UTF_8)
            val runsText = String(Files.readAllBytes(Path.of("$out.runs.csv")), StandardCharsets.UTF_8)
            assertEquals(expectedResults.joinToString("\n") + "\n", resultsText, "the results file ends with LF")
            assertEquals(expectedRuns.joinToString("\n") + "\n", runsText, "the runs file ends with LF")
            assertFalse(resultsText.contains("\r"), "LF line ends")
            assertFalse(resultsText.startsWith("\uFEFF"), "no BOM")

            // REQ-D-14: no trace, no other file in the output directory; the configuration is untouched.
            val listed = Files.list(dir).use { s -> s.map { it.fileName.toString() }.sorted().toList() }
            assertEquals(listOf("cfg.csv", "out.results.csv", "out.runs.csv"), listed, "REQ-D-14: files written")
            assertEquals(
                line7,
                Files.readString(cfg, StandardCharsets.UTF_8),
                "REQ-D-14: the configuration is unchanged",
            )
            println("TC-D-2: byte-exact results and runs files (sha256 06e2feb8… and 0351c0b6…)")
        }
    }

    // ------------------------------------------------------- TC-D-3: six-decimal formatting

    @Test
    fun tcD3SixDecimals() {
        assertEquals("0.007812", DriverStatistics.sixDecimals(0.0078125), "REQ-D-7 example (half to even)")
        assertEquals("0.023438", DriverStatistics.sixDecimals(0.0234375), "REQ-D-7 example (half to even)")
        assertEquals("0.500000", DriverStatistics.sixDecimals(0.5), "REQ-D-7 example")
        assertEquals("12.500000", DriverStatistics.sixDecimals(12.5), "REQ-D-7 example")
        assertEquals("0.333333", DriverStatistics.sixDecimals(1.0 / 3.0), "REQ-D-7 example")
        assertEquals("0.000000", DriverStatistics.sixDecimals(0.0), "REQ-D-7: 0.000000")
        assertEquals("100.000000", DriverStatistics.sixDecimals(100.0), "REQ-D-7: 100.000000")

        // The strings of TC-D-2: y = 13 and 12.
        val tc2 = DriverStatistics.aggregate(doubleArrayOf(13.0, 12.0))
        assertEquals("12.500000", DriverStatistics.sixDecimals(tc2.mean))
        assertEquals("0.707107", DriverStatistics.sixDecimals(tc2.sd))
        assertEquals("0.980000", DriverStatistics.sixDecimals(tc2.halfWidth))
        assertEquals("11.520000", DriverStatistics.sixDecimals(tc2.ciLow))
        assertEquals("13.480000", DriverStatistics.sixDecimals(tc2.ciHigh))
        assertEquals("12.000000", DriverStatistics.sixDecimals(tc2.min))
        assertEquals("13.000000", DriverStatistics.sixDecimals(tc2.max))

        // The strings of TC-D-4: y = 5 and 12.
        val tc4 = DriverStatistics.aggregate(doubleArrayOf(5.0, 12.0))
        assertEquals("8.500000", DriverStatistics.sixDecimals(tc4.mean))
        assertEquals("4.949747", DriverStatistics.sixDecimals(tc4.sd))
        assertEquals("6.860000", DriverStatistics.sixDecimals(tc4.halfWidth))
        assertEquals("1.640000", DriverStatistics.sixDecimals(tc4.ciLow))
        assertEquals("15.360000", DriverStatistics.sixDecimals(tc4.ciHigh))
        assertEquals("5.000000", DriverStatistics.sixDecimals(tc4.min))
        assertEquals("12.000000", DriverStatistics.sixDecimals(tc4.max))
        println("TC-D-3: the REQ-D-7 examples and the strings of TC-D-2 and TC-D-4")
    }

    // --------------------------------------------- TC-D-4: a sampled range model through the driver

    @Test
    fun tcD4SampledRangeModel() {
        // The 15-field line of TC-D-4: `modelParams` (field 13) is empty,
        // `rangeModel` (14) is QuasiUnitDisk.
        val cfgLine = "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,,,QuasiUnitDisk," +
            "annulusProbability=0.4;rInner=1;rOuter=2\n"
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", cfgLine)
            val out = dir.resolve("out")
            val p = driver("--config", cfg.toString(), "--out", out.toString(), "--runs", "2", "--seed-stride", "1")
            assertEquals(0, p.exit, "exit 0 (stderr: ${p.stderr.trim()})")

            val r = runs(out).drop(2).map { cells(it) }
            assertEquals("7", r[0][4], "seed 7")
            assertEquals("a0a8a329183154e6514795a71c4c15606c41b09093830a9ec48ec58f9be4943c", r[0][9], "run 0 trace")
            assertEquals("500", r[0][10], "run 0 percentNum")
            assertEquals("100", r[0][11], "run 0 percentDen")
            assertEquals("5.000000", r[0][12], "run 0 coverage")
            assertEquals("8", r[1][4], "seed 8")
            assertEquals("9df7e81477706569db4c971793c59d5c113e4503c82ba740ee611a23890a918a", r[1][9], "run 1 trace")
            assertEquals("1200", r[1][10], "run 1 percentNum")
            assertEquals("100", r[1][11], "run 1 percentDen")
            assertEquals("12.000000", r[1][12], "run 1 coverage")

            val s = cells(results(out)[2])
            assertEquals("QuasiUnitDisk", s[6], "rangeModel")
            assertEquals("annulusProbability=0.4;rInner=1;rOuter=2", s[7], "rangeParams")
            assertEquals("8.500000", s[21], "meanCoverage")
            assertEquals("4.949747", s[22], "sdCoverage")
            assertEquals("6.860000", s[23], "ci95HalfWidth")
            assertEquals("1.640000", s[24], "ci95Low")
            assertEquals("15.360000", s[25], "ci95High")
            assertEquals("5.000000", s[26], "minCoverage")
            assertEquals("12.000000", s[27], "maxCoverage")
            assertEquals("ok", s[28], "status")
            assertEquals("", s[29], "errorMessage")
            println("TC-D-4: QuasiUnitDisk through the driver: 5 and 12, mean 8.5, sd 4.949747")
        }
    }

    // ------------------------------------------------------------------ TC-D-5: resume

    /** The two-configuration plan of TC-D-5. */
    private val twoConfigs = "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,\n1,10,10,2,2,RandomWaypoint,0,0,0,30,-1,\n"

    @Test
    fun tcD5Resume() {
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", twoConfigs)
            val a = dir.resolve("whole")
            val whole = driver("--config", cfg.toString(), "--out", a.toString(), "--runs", "2")
            assertEquals(0, whole.exit, "the uninterrupted run: exit 0 (stderr: ${whole.stderr.trim()})")
            val wholeResults = Files.readAllBytes(Path.of("$a.results.csv"))
            val wholeRuns = Files.readAllBytes(Path.of("$a.runs.csv"))

            // An interrupted run: the driver is stopped after configuration 0 has been written.
            val b = dir.resolve("resumed")
            var stopped = false
            try {
                val err = ByteArrayOutputStream()
                ExperimentDriverCli.run(
                    arrayOf("--config", cfg.toString(), "--out", b.toString(), "--runs", "2"),
                    PrintStream(err, true, "UTF-8"),
                ) { index -> if (index == 0) throw Stop() }
            } catch (e: Stop) {
                stopped = true
            }
            assertTrue(stopped, "the driver was stopped after configuration 0")
            assertFalse(Files.exists(Path.of("$b.results.csv")), "REQ-D-13: no final results before the end")
            assertFalse(Files.exists(Path.of("$b.runs.csv")), "REQ-D-13: no final runs before the end")
            val partResults = Files.readAllBytes(Path.of("$b.results.csv.part"))
            val partRuns = Files.readAllBytes(Path.of("$b.runs.csv.part"))

            // The .part files hold the two header lines and the rows of configuration 0 only.
            val partResultLines = String(partResults, StandardCharsets.UTF_8).split("\n")
            val partRunLines = String(partRuns, StandardCharsets.UTF_8).split("\n")
            assertEquals(4, partResultLines.size, "header, header, row 0, empty")
            assertEquals(5, partRunLines.size, "header, header, run 0, run 1, empty")
            assertEquals(lines(Path.of("$a.results.csv")).subList(0, 3), partResultLines.subList(0, 3))
            assertEquals(lines(Path.of("$a.runs.csv")).subList(0, 4), partRunLines.subList(0, 4))
            assertTrue(
                partRunLines[2].startsWith("1.0.0,1.0.0,0,0,7,"),
                "the first run of configuration 0 is written: '${partRunLines[2]}'",
            )

            // --resume finishes with the byte-identical files of the uninterrupted run.
            val resumed = driver("--config", cfg.toString(), "--out", b.toString(), "--runs", "2", "--resume")
            assertEquals(0, resumed.exit, "resume: exit 0 (stderr: ${resumed.stderr.trim()})")
            assertTrue(
                wholeResults.contentEquals(Files.readAllBytes(Path.of("$b.results.csv"))),
                "TC-D-5: the resumed results file is byte-identical to the uninterrupted one",
            )
            assertTrue(
                wholeRuns.contentEquals(Files.readAllBytes(Path.of("$b.runs.csv"))),
                "TC-D-5: the resumed runs file is byte-identical to the uninterrupted one",
            )

            // A .part pair whose line 1 is another plan: D03, both files unchanged.
            val c = dir.resolve("otherplan")
            val planSha = lines(Path.of("$a.results.csv"))[0].substringAfter("plan_sha256=")
            assertTrue(planSha.length == 64, "a plan hash of 64 hex digits")
            val otherResults = String(partResults, StandardCharsets.UTF_8).replace(planSha, "0".repeat(64))
            val otherRuns = String(partRuns, StandardCharsets.UTF_8).replace(planSha, "0".repeat(64))
            Files.writeString(Path.of("$c.results.csv.part"), otherResults, StandardCharsets.UTF_8)
            Files.writeString(Path.of("$c.runs.csv.part"), otherRuns, StandardCharsets.UTF_8)
            val beforeResults = Files.readAllBytes(Path.of("$c.results.csv.part"))
            val beforeRuns = Files.readAllBytes(Path.of("$c.runs.csv.part"))
            val other = driver("--config", cfg.toString(), "--out", c.toString(), "--runs", "2", "--resume")
            assertDriverError(other, "D03", null)
            assertTrue(
                beforeResults.contentEquals(Files.readAllBytes(Path.of("$c.results.csv.part"))),
                "TC-D-5: a mismatched plan leaves the results .part untouched",
            )
            assertTrue(
                beforeRuns.contentEquals(Files.readAllBytes(Path.of("$c.runs.csv.part"))),
                "TC-D-5: a mismatched plan leaves the runs .part untouched",
            )
            assertFalse(Files.exists(Path.of("$c.results.csv")), "no final file after a D03")

            // Without --resume, existing .part files are refused: D03 and nothing written.
            val d = dir.resolve("norefuse")
            Files.writeString(Path.of("$d.results.csv.part"), otherResults, StandardCharsets.UTF_8)
            Files.writeString(Path.of("$d.runs.csv.part"), otherRuns, StandardCharsets.UTF_8)
            val refused = driver("--config", cfg.toString(), "--out", d.toString(), "--runs", "2")
            assertDriverError(refused, "D03", null)
            assertEquals(
                otherResults,
                Files.readString(Path.of("$d.results.csv.part"), StandardCharsets.UTF_8),
                "a refused run leaves the .part files untouched",
            )

            // With --resume, a completed plan (both final files) is refused: D03.
            val again = driver("--config", cfg.toString(), "--out", a.toString(), "--runs", "2", "--resume")
            assertDriverError(again, "D03", null)

            // With --resume and neither .part file, the driver starts from configuration 0.
            val e = dir.resolve("fresh-resume")
            val fresh = driver("--config", cfg.toString(), "--out", e.toString(), "--runs", "2", "--resume")
            assertEquals(0, fresh.exit, "resume without .part files: exit 0 (stderr: ${fresh.stderr.trim()})")
            assertTrue(wholeResults.contentEquals(Files.readAllBytes(Path.of("$e.results.csv"))))
            assertTrue(wholeRuns.contentEquals(Files.readAllBytes(Path.of("$e.runs.csv"))))

            // An incomplete block in the runs .part is D03.
            val f = dir.resolve("incomplete")
            Files.writeString(Path.of("$f.results.csv.part"), String(partResults, StandardCharsets.UTF_8))
            Files.writeString(
                Path.of("$f.runs.csv.part"),
                partRunLines.subList(0, 3).joinToString("\n") + "\n",
            )
            val incomplete = driver("--config", cfg.toString(), "--out", f.toString(), "--runs", "2", "--resume")
            assertDriverError(incomplete, "D03", null)
            // All configurations already in the .part files (stopped before the rename): --resume renames.
            val g = dir.resolve("allpart")
            Files.writeString(Path.of("$g.results.csv.part"), String(wholeResults, StandardCharsets.UTF_8))
            Files.writeString(Path.of("$g.runs.csv.part"), String(wholeRuns, StandardCharsets.UTF_8))
            val renamed = driver("--config", cfg.toString(), "--out", g.toString(), "--runs", "2", "--resume")
            assertEquals(0, renamed.exit, "resume of a complete .part pair: exit 0 (stderr: ${renamed.stderr.trim()})")
            assertTrue(wholeResults.contentEquals(Files.readAllBytes(Path.of("$g.results.csv"))))
            assertTrue(wholeRuns.contentEquals(Files.readAllBytes(Path.of("$g.runs.csv"))))
            assertFalse(Files.exists(Path.of("$g.results.csv.part")), "the .part names are gone after the rename")
            println("TC-D-5: resume reproduces the uninterrupted files; mismatched plan and bad .part pairs are D03")
        }
    }

    /**
     * TC-D-5: the runs already written are not executed again. The driver continues at
     * configuration c and keeps the rows of its `.part` files: a coverage value altered in the
     * `.part` runs file survives a resume unchanged (the driver does not recompute it).
     */
    @Test
    fun resumeKeepsTheRowsAlreadyWritten() {
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", twoConfigs)
            val b = dir.resolve("resumed")
            try {
                ExperimentDriverCli.run(
                    arrayOf("--config", cfg.toString(), "--out", b.toString(), "--runs", "2"),
                    PrintStream(ByteArrayOutputStream(), true, "UTF-8"),
                ) { index -> if (index == 0) throw Stop() }
            } catch (e: Stop) {
                // the interrupted run
            }
            val runsPart = Path.of("$b.runs.csv.part")
            val altered = Files.readString(runsPart, StandardCharsets.UTF_8)
                .replace(",1300,100,13.000000,ok,", ",1300,100,99.000000,ok,")
            assertTrue(altered != Files.readString(runsPart, StandardCharsets.UTF_8), "the fixture value was present")
            Files.writeString(runsPart, altered, StandardCharsets.UTF_8)

            val resumed = driver("--config", cfg.toString(), "--out", b.toString(), "--runs", "2", "--resume")
            assertEquals(0, resumed.exit, "resume: exit 0 (stderr: ${resumed.stderr.trim()})")
            val firstRun = cells(runs(b)[2])
            assertEquals("99.000000", firstRun[12], "the rows already written are kept, not recomputed")
            assertEquals("0", firstRun[2], "configuration 0")
            println("TC-D-5: resume continues at configuration 1 and keeps the rows of configuration 0")
        }
    }

    // --------------------------------------------------------- TC-D-6: a failed configuration

    @Test
    fun tcD6FailedConfiguration() {
        val cfgText = "1,10,10,1,2,RandomWaypoint,5,15,0,42,-1,,bogus=1\n" + line7
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", cfgText)
            val out = dir.resolve("out")
            val p = driver("--config", cfg.toString(), "--out", out.toString(), "--runs", "2")
            assertEquals(1, p.exit, "TC-D-6: exit 1 when a configuration has status error (stderr: ${p.stderr.trim()})")
            assertEquals("", p.stdout, "nothing on stdout")

            val s = results(out).drop(2).map { cells(it) }
            assertEquals(2, s.size, "one summary row per configuration")
            assertEquals("error", s[0][28], "the bad configuration is an error")
            for (i in 21..27) assertEquals("", s[0][i], "TC-D-6: the seven aggregate columns are empty (column $i)")
            assertTrue(s[0][29].isNotEmpty(), "TC-D-6: errorMessage is non-empty")
            assertTrue(s[0][29].contains("RandomWaypoint"), "the first stderr line of the generator: '${s[0][29]}'")
            assertEquals("ok", s[1][28], "the valid configuration is ok")
            assertEquals("13.000000", s[1][21], "the valid configuration's mean")

            val r = runs(out).drop(2).map { cells(it) }
            assertEquals(3, r.size, "the error row of configuration 0 and the two runs of configuration 1")
            assertEquals("0", r[0][2], "the error row is configuration 0")
            assertEquals("0", r[0][3], "runIndex 0")
            assertEquals("error", r[0][13], "status error")
            assertTrue(r[0][14].isNotEmpty(), "errorMessage filled")
            assertEquals("", r[0][9], "no traceSha256 on an error row")
            assertEquals("", r[0][10], "no percentNum on an error row")
            assertEquals("", r[0][11], "no percentDen on an error row")
            assertEquals("", r[0][12], "no coverage on an error row")
            assertEquals(listOf("1,0", "1,1"), r.drop(1).map { it[2] + "," + it[3] }, "the runs of configuration 1")
            assertEquals("ok", r[1][13])
            assertEquals("ok", r[2][13])
            assertEquals("13.000000", r[1][12])
            println("TC-D-6: a rejected line is an error row, the valid line is ok, exit 1")
        }
    }

    // --------------------------------------------------- TC-D-7: options and configuration errors

    @Test
    fun tcD7OptionsAndConfigurationErrors() {
        withTempDir { dir ->
            val good = writeConfig(dir, "good.csv", line7)
            var n = 0
            fun prefix(): Path {
                n += 1
                return dir.resolve("case$n")
            }

            // D01: the command line.
            val optionCases = listOf(
                listOf("missing --out"),
                listOf("--config", good.toString(), "--out", prefix().toString(), "--runs", "2", "--bogus", "x"),
                listOf("--config", good.toString(), "--out", prefix().toString(), "--runs", "0"),
                listOf("--config", good.toString(), "--out", prefix().toString(), "--runs", "1"),
                listOf("--config", good.toString(), "--out", prefix().toString(), "--runs", "2", "--seed-stride", "0"),
                listOf("--config", good.toString(), "--out", prefix().toString(), "--runs", "2", "--jobs", "0"),
                listOf("--config", good.toString(), "--out", prefix().toString(), "--runs", "02"),
                listOf("--config", good.toString(), "--out", prefix().toString(), "--runs", "2", "--runs", "2"),
                listOf("--config", good.toString(), "--out", prefix().toString(), "--runs"),
                listOf("--config", good.toString(), "--runs", "2"),
            )
            for (case in optionCases) {
                val p = if (case.size == 1) {
                    driver("--config", good.toString(), "--runs", "2")
                } else {
                    driver(*case.toTypedArray())
                }
                val pref = if (case.size == 1) null else Path.of(case[case.indexOf("--out") + 1])
                assertDriverError(p, "D01", pref)
            }

            // D02: the configuration file.
            val badLines = listOf(
                "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1", // 11 fields
                "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,,,disk,,x=1,extra", // 16 fields
                "1,10,10,1,2.5,RandomWaypoint,0,0,0,7,-1,", // non-integer radius
                "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,pos.log", // non-empty logFile
                "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,,,foo", // rangeModel=foo
                "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,,,disk,x=1", // rangeParams with disk
                "1,10,10,1,2,Bogus,0,0,0,7,-1,", // unknown mobility
                "1,10,10,1,2,bonnmotion,0,0,0,7,-1,", // a converter name is not a driver mobility
                "1,10,10,1,2,one,0,0,0,7,-1,", // a converter name is not a driver mobility
                "1,10,10,1,2,real,0,0,0,7,-1,", // a converter name is not a driver mobility
                "1,10,10,1,2,RandomWaypoint,0,0,0,9223372036854775807,-1,", // seed_i leaves the range
            )
            for (bad in badLines) {
                val cfg = writeConfig(dir, "bad$n.csv", bad + "\n")
                val pref = prefix()
                val p = driver("--config", cfg.toString(), "--out", pref.toString(), "--runs", "2")
                assertDriverError(p, "D02", pref)
            }
            println("TC-D-7: ${optionCases.size} D01 cases and ${badLines.size} D02 cases, exit 2, nothing written")
        }
    }

    // --------------------------------------- REQ-D-3: the mobility list and REQ-R-3

    /** REQ-D-3 item 3: the converter names are not driver mobilities: `D02`. */
    @Test
    fun converterNamesAreNotDriverMobilities() {
        withTempDir { dir ->
            for (name in listOf("bonnmotion", "one", "real")) {
                val cfg = writeConfig(dir, "cfg-$name.csv", "1,10,10,1,2,$name,0,0,0,7,-1,\n")
                val out = dir.resolve("out-$name")
                val p = driver("--config", cfg.toString(), "--out", out.toString(), "--runs", "2")
                assertDriverError(p, "D02", out)
                assertTrue(
                    p.stderr.contains("unknown mobility '$name'"),
                    "the line says the mobility is unknown: '${p.stderr.trim()}'",
                )
            }
            println("REQ-D-3 item 3: bonnmotion, one, real are D02 at validation (exit 2, nothing written)")
        }
    }

    /** REQ-D-3: a sampled parameter value that violates REQ-R-3 is a run error. */
    @Test
    fun sampledParameterViolationIsARunError() {
        // rOuter = 0 violates REQ-R-3. The line passes the configuration validation (it is not D02);
        // the reach layer rejects it during the first run (REQ-D-12): status error, exit 1.
        val line = "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,,,QuasiUnitDisk," +
            "annulusProbability=0.4;rInner=1;rOuter=0\n"
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", line)
            val out = dir.resolve("out")
            val p = driver("--config", cfg.toString(), "--out", out.toString(), "--runs", "2")
            assertEquals(1, p.exit, "exit 1, not a D02 (stderr: ${p.stderr.trim()})")
            val s = cells(results(out)[2])
            assertEquals("error", s[28], "status error")
            for (i in 21..27) assertEquals("", s[i], "the seven aggregate columns are empty (column $i)")
            assertTrue(s[29].contains("rOuter"), "the reach layer's message names rOuter: '${s[29]}'")
            val r = runs(out).drop(2).map { cells(it) }
            assertEquals(1, r.size, "one error row; the remaining run is not executed")
            assertEquals("error", r[0][13], "the run row is an error")
            assertTrue(r[0][14].contains("rOuter"), "the run error message names rOuter: '${r[0][14]}'")
            println("REQ-R-3 parameter violation: a run error, exit 1, not D02: ${s[29]}")
        }
    }

    // ---------------------------------------------------------------- TC-D-8: determinism

    @Test
    fun tcD8Determinism() {
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", line7)
            val one = dir.resolve("j1")
            val four = dir.resolve("j4")
            val again = dir.resolve("j1-again")
            assertEquals(0, runOn(cfg, one, "--runs", "2", "--seed-stride", "1", "--jobs", "1").exit)
            assertEquals(0, runOn(cfg, four, "--runs", "2", "--seed-stride", "1", "--jobs", "4").exit)
            assertEquals(0, runOn(cfg, again, "--runs", "2", "--seed-stride", "1").exit)
            for (suffix in listOf(".results.csv", ".runs.csv")) {
                assertSameBytes(
                    Path.of("$one$suffix"),
                    Path.of("$four$suffix"),
                    "TC-D-8: --jobs 1 and --jobs 4 give byte-identical $suffix",
                )
                assertSameBytes(
                    Path.of("$one$suffix"),
                    Path.of("$again$suffix"),
                    "TC-D-8: the same plan twice gives byte-identical $suffix",
                )
            }

            // A plan of three configurations of different sizes: the rows stay in configIndex order.
            val cfg3 = writeConfig(
                dir,
                "cfg3.csv",
                "1,10,10,3,2,RandomWaypoint,0,0,0,7,-1,\n" +
                    "2,10,10,1,2,RandomWaypoint,0,0,0,7,-1,\n" +
                    "1,10,10,1,3,RandomWaypoint,0,0,0,7,-1,\n",
            )
            val a = dir.resolve("c3-j1")
            val b = dir.resolve("c3-j4")
            assertEquals(0, runOn(cfg3, a, "--runs", "3", "--jobs", "1").exit)
            assertEquals(0, runOn(cfg3, b, "--runs", "3", "--jobs", "4").exit)
            for (suffix in listOf(".results.csv", ".runs.csv")) {
                assertSameBytes(
                    Path.of("$a$suffix"),
                    Path.of("$b$suffix"),
                    "TC-D-8: a three-configuration plan with --jobs 1 and --jobs 4 is byte-identical ($suffix)",
                )
            }
            assertEquals(listOf("0", "1", "2"), results(a).drop(2).map { cells(it)[2] }, "configIndex order")
            assertEquals(
                listOf("0", "0", "0", "1", "1", "1", "2", "2", "2"),
                runs(a).drop(2).map { cells(it)[2] },
                "the runs file is in configIndex order, runIndex within a configuration",
            )
            assertEquals(
                listOf("0,0", "0,1", "0,2", "1,0", "1,1", "1,2", "2,0", "2,1", "2,2"),
                runs(a).drop(2).map { cells(it)[2] + "," + cells(it)[3] },
                "runIndex 0…R−1 within each configuration",
            )
            println("TC-D-8: --jobs 1 and --jobs 4 identical; the same plan twice identical")
        }
    }

    // ------------------------------------------------------------ further checks of REQ-D-n

    /** REQ-D-12: a failed engine run is an error row with the first stderr line of the engine. */
    @Test
    fun failedEngineRunIsAnErrorRow() {
        // area 20000x20000 = 4·10^8 cells exceeds the engine's default --max-cells 10^8 (E26):
        // the generator succeeds and the engine fails.
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", "1,20000,20000,1,2,RandomWaypoint,0,0,0,7,-1,\n")
            val out = dir.resolve("out")
            val p = driver("--config", cfg.toString(), "--out", out.toString(), "--runs", "2")
            assertEquals(1, p.exit, "exit 1 (stderr: ${p.stderr.trim()})")
            val r = runs(out).drop(2).map { cells(it) }
            assertEquals(1, r.size, "one error row, the remaining run not executed")
            assertEquals("error", r[0][13])
            assertTrue(r[0][14].startsWith("core: E26: "), "the first stderr line of the engine: '${r[0][14]}'")
            assertTrue(r[0][9].isEmpty(), "no traceSha256 on an error row")
            assertEquals("RandomWaypoint", r[0][5], "the generator is named")
            assertEquals("2.1.0", r[0][6], "the generator version is known from the generated trace")
            val s = cells(results(out)[2])
            assertEquals("error", s[28])
            for (i in 21..27) assertEquals("", s[i], "the seven aggregate columns are empty on an error row")
            assertTrue(s[29].isNotEmpty(), "the summary errorMessage is filled")
            println("failed engine run: ${r[0][14]}")
        }
    }

    /** REQ-D-12: a failed generator run is an error row with the first stderr line of the generator. */
    @Test
    fun failedGeneratorRunIsAnErrorRow() {
        // history = 3 with duration = 1: the generator rejects the line (E02).
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", "1,10,10,1,2,RandomWaypoint,0,0,0,7,3,\n")
            val out = dir.resolve("out")
            val p = driver("--config", cfg.toString(), "--out", out.toString(), "--runs", "2")
            assertEquals(1, p.exit, "exit 1 (stderr: ${p.stderr.trim()})")
            val r = runs(out).drop(2).map { cells(it) }
            assertEquals(1, r.size, "one error row")
            assertEquals("error", r[0][13])
            assertTrue(r[0][14].startsWith("E02: "), "the first stderr line of the generator: '${r[0][14]}'")
            assertEquals("", r[0][6], "generatorVersion is empty when no trace was generated")
            assertEquals("", r[0][7], "rng is empty when no trace was generated")
            assertEquals("", r[0][9], "no traceSha256 on an error row")
            println("failed generator run: ${r[0][14]}")
        }
    }

    /** REQ-D-3: comments and blank lines are ignored; the configuration index counts only rows. */
    @Test
    fun commentsAndBlankLinesAreIgnored() {
        val text = "# a comment\n\n   # indented comment\n" + line7 + "\n" + line7
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", text)
            val out = dir.resolve("out")
            val p = driver("--config", cfg.toString(), "--out", out.toString(), "--runs", "2")
            assertEquals(0, p.exit, "exit 0 (stderr: ${p.stderr.trim()})")
            assertEquals(listOf("0", "1"), results(out).drop(2).map { cells(it)[2] }, "configIndex 0 and 1")
            assertEquals(
                listOf("00", "01", "10", "11"),
                runs(out).drop(2).map { cells(it)[2] + cells(it)[3] },
                "two configurations of two runs each",
            )
            println("REQ-D-3: comments and blank lines skipped; configIndex follows the rows")
        }
    }

    /** REQ-D-8: the plan depends only on the configuration file, --runs and --seed-stride. */
    @Test
    fun planDoesNotDependOnJobsOrResume() {
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", line7)
            val a = dir.resolve("a")
            val b = dir.resolve("b")
            assertEquals(0, runOn(cfg, a, "--runs", "2", "--seed-stride", "1").exit)
            assertEquals(0, runOn(cfg, b, "--runs", "2", "--seed-stride", "1", "--jobs", "3").exit)
            val shaA = lines(Path.of("$a.results.csv"))[0].substringAfter("plan_sha256=")
            val shaB = lines(Path.of("$b.results.csv"))[0].substringAfter("plan_sha256=")
            assertEquals(shaA, shaB, "REQ-D-8: the plan hash is the same with --jobs 3")
            println("REQ-D-8: the plan hash does not depend on --jobs")
        }
    }

    /** The `IKTM` mobility: the generator is the committed Python tool `tools/iktm_trace.py`. */
    @Test
    fun iktmGeneratorThroughTheDriver() {
        val pool = "kotlin/src/test/resources/iktm/iktm_fixture_10.csv"
        val sha = "85b16e4e1bf00083fe5782cbe9cb792f44d9f9ed91a1041ba14311f0e8d53d90"
        val line = "1,10,10,2,2,IKTM,0,0,0,7,-1,,poolFile=$pool;poolSha256=$sha\n"
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", line)
            val out = dir.resolve("out")
            val p = driver("--config", cfg.toString(), "--out", out.toString(), "--runs", "2")
            assertEquals(0, p.exit, "exit 0 (stderr: ${p.stderr.trim()})")
            val r = runs(out).drop(2).map { cells(it) }
            assertEquals(2, r.size)
            for (row in r) {
                assertEquals("IKTM", row[5], "generator")
                assertEquals("1.2", row[6], "generatorVersion (iktm.md)")
                assertEquals("xoshiro256starstar-1.0", row[7], "rng")
                assertEquals("ok", row[13])
                assertEquals(64, row[9].length, "traceSha256")
            }
            assertEquals(listOf("7", "17"), r.map { it[4] }, "seeds 7 and 17")
            assertEquals("ok", cells(results(out)[2])[28])
            println("IKTM through the driver: generator IKTM 1.2, seeds 7 and 17")
        }
    }

    /** REQ-D-15: a row names the versions; REQ-D-11: the two runs of the same plan are identical. */
    @Test
    fun rowsNameTheVersions() {
        withTempDir { dir ->
            val cfg = writeConfig(dir, "cfg.csv", line7)
            val out = dir.resolve("out")
            assertEquals(0, runOn(cfg, out, "--runs", "2", "--seed-stride", "1").exit)
            val s = cells(results(out)[2])
            assertEquals("1.0.0", s[0], "specVersion")
            assertEquals(KoverageVersion.CODE_VERSION, s[1], "codeVersion")
            assertEquals("RandomWaypoint", s[3], "generator")
            assertEquals("2.1.0", s[4], "generatorVersion")
            assertEquals("xoshiro256starstar-1.0", s[5], "rng")
            assertEquals("disk", s[6], "rangeModel")
            assertEquals("7", s[18], "startSeed")
            assertEquals("1", s[19], "seedStride")
            assertEquals("2", s[20], "runCount")
            for (row in runs(out).drop(2).map { cells(it) }) {
                assertEquals(64, row[9].length, "traceSha256 is 64 hex digits")
                assertEquals("1.0.0", row[0])
                assertEquals(KoverageVersion.CODE_VERSION, row[1])
            }
            println("REQ-D-15: the rows name the spec, code, generator, PRNG, settings and trace versions")
        }
    }
}
