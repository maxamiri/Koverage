// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The Kotlin generators and the `traceGen` CLI against
 * `generators/random-waypoint.md`, `random-direction.md`, `enterprise-markov.md`,
 * `prng.md`, and the generator tests G1, G4 and TC-19, TC-35,
 * TC-43, TC-68 of `conformance.md` §3.
 */
class TraceGenTest {
    private val rwpLine5 = "5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,"
    private val rwpLine6 = "6,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,"
    private val rwpLine7 = "7,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,"
    private val rdLine5 = "5,5000,5000,600,50,RandomDirection,5,15,0,42,-1,"
    private val entLine5 = "5,5000,5000,600,50,Enterprise,5,15,0,42,-1,"
    private val gaussMarkovLine =
        "5,5000,5000,600,50,GaussMarkov,5,15,0,42,-1,,alpha=0.75;meanSpeed=10;velocityStdDev=2"
    private val boundlessLine =
        "5,5000,5000,600,50,Boundless,5,15,0,42,-1,,maxAccel=1.5;maxTurn=1.5707963267948966"
    private val smoothRandomLine = "5,5000,5000,600,50,SmoothRandom,5,15,0,42,-1,," +
        "prefSpeeds=5:0.25|10:0.25|15:0.25;maxAccel=1;minAccel=-1;speedChangeRate=0.016666666666666666;" +
        "directionChangeRate=0.016666666666666666;curveTimeMin=2;curveTimeMax=10"

    private fun withTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("tracegen")
        try {
            block(dir)
        } finally {
            Files.newDirectoryStream(dir).use { stream -> for (p in stream) Files.deleteIfExists(p) }
            Files.deleteIfExists(dir)
        }
    }

    private fun sha256(path: Path): String = KvTrace.sha256Hex(Files.readAllBytes(path))

    /** Runs the CLI in-process; returns `(exit code, stdout, stderr)`. */
    private fun cli(vararg args: String): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = TraceGenCli.run(arrayOf(*args), PrintStream(out, true, "UTF-8"), PrintStream(err, true, "UTF-8"))
        return Triple(code, out.toString("UTF-8"), err.toString("UTF-8"))
    }

    // ------------------------------------------------------------------ G1 / TC-35: determinism

    /**
     * G1 / TC-35: the same line twice gives identical bytes; the SHA-256 recorded here is of the
     * trace (one stream per device, `generator_version` 2.1.0/2.2.0).
     */
    @Test
    fun g1DeterminismAndRecordedSha256() {
        val lines = listOf(
            rwpLine5 to "0d7a9c87ceec3016562bd929779632b73858b8258bb1b89597c97beaa0781f9a",
            rwpLine6 to "0164896777273042782df9bce179150551ba4c628897e404a6d4fa0c1a24de7d",
            rwpLine7 to "113de5e71b0c4c33be54e7f35334d72e23744474f2f06f8dfa70ebbe882336ff",
            rdLine5 to "125c1e6e794f3fcc29f57da3ab49ffeaee5d804657b0920162516bd1f5e6a434",
            entLine5 to "5b3f36008b47ac91a7e047033d15e06dc4f2abe55791d18e209757d921a0cd20",
            // the three parameterised reference lines of conformance.md §7 (generator_version 2.2.0)
            gaussMarkovLine to "78cbb4cb575f8583e9aa6e74d8760d1accd12dfed5c0b9f8cf69a6b18a0f9851",
            boundlessLine to "dad5cb779651f0520d0c9ff489a5178238e04dd33f1fe29a7f401100bda30d4c",
            smoothRandomLine to "b072855634bdbb60f43913771a9acacfc26ce016ff511d4420d8bc0af43c478a",
        )
        withTempDir { dir ->
            for ((line, recorded) in lines) {
                val first = dir.resolve("a.kvt")
                val second = dir.resolve("b.kvt")
                KvTraceGen.generate(line, first)
                KvTraceGen.generate(line, second)
                assertTrue(Files.readAllBytes(first).contentEquals(Files.readAllBytes(second)), "G1: $line twice")
                assertEquals(recorded, sha256(first), "G1/TC-35: recorded sha256 of $line")
                println("G1 $line -> ${sha256(first)} bytes=${Files.size(first)}")
            }
        }
    }

    // --------------------------------------------------------------- G3 / TC-19 / TC-43: metadata

    /**
     * TC-19: the metadata of the generator trace of the same line in spec mode: `generator_version`
     * 2.1.0 (RandomWaypoint), `rng` xoshiro256starstar-1.0 (REQ-P-3), the same `config_sha256`.
     */
    @Test
    fun tc19MetadataOfTheGeneratorTrace() {
        withTempDir { dir ->
            val trace = dir.resolve("t.kvt")
            val meta = KvTraceGen.generate(rwpLine5, trace)
            assertEquals(
                listOf(
                    "area=5000x5000",
                    "config_sha256=eef5f10b76c47af4d6bd540ddfc0ab505649132a2075c352374278635f284431",
                    "devices=5",
                    "dt=1",
                    "duration=600",
                    "generator=RandomWaypoint",
                    "generator_version=2.1.0",
                    "params=maxSpeed=15;minSpeed=5;waitTime=0",
                    "rng=xoshiro256starstar-1.0",
                    "seed=42",
                ),
                KvTrace.metadataLines(meta),
                "TC-19: the metadata block of the RandomWaypoint trace",
            )
        }
    }

    /**
     * TC-43: the metadata of each Kotlin generator's reference line: RandomWaypoint 2.1.0;
     * RandomDirection, Enterprise and the parameterised generators (GaussMarkov, Boundless,
     * SmoothRandom) 2.2.0 (they call `StrictMath.sin`/`cos`); `rng`
     * xoshiro256starstar-1.0; `params` and `config_sha256` exact and recomputed from the line (G3).
     */
    @Test
    fun tc43MetadataOfEachGenerator() {
        val cases = listOf(
            MetaCase(
                rwpLine5,
                "2.1.0",
                "eef5f10b76c47af4d6bd540ddfc0ab505649132a2075c352374278635f284431",
                "maxSpeed=15;minSpeed=5;waitTime=0",
            ),
            MetaCase(
                rdLine5,
                "2.2.0",
                "a85c11d640aab1bd6699f30c9948895816adb106a69e427fcb1e0d2c473fb365",
                "maxSpeed=15;minSpeed=5;waitTime=0",
            ),
            MetaCase(
                entLine5,
                "2.2.0",
                "7b2ee5a3b0c099169ec3f67d919cfcd7c7574d6fa04a7544fcb8a79e26b9f838",
                "maxSpeed=15;minSpeed=5;waitTime=0",
            ),
            MetaCase(
                gaussMarkovLine,
                "2.2.0",
                "2423948af21ea504632c9b4588207d5483074a6124d3985708a2110de9e6c6e8",
                "alpha=0.75;maxSpeed=15;meanSpeed=10;minSpeed=5;velocityStdDev=2;waitTime=0",
            ),
            MetaCase(
                boundlessLine,
                "2.2.0",
                "b89ef52993468f9ade5dcaccb93358a834c8a4d64ba600f1665ce7c6e858c7e8",
                "maxAccel=1.5;maxSpeed=15;maxTurn=1.5707963267948966;minSpeed=5;waitTime=0",
            ),
            MetaCase(
                smoothRandomLine,
                "2.2.0",
                "8ec176c6b73a7b090315e8cce6506d5a3b45651f766b4b1beacb1e9f7d5abbcd",
                "curveTimeMax=10;curveTimeMin=2;directionChangeRate=0.016666666666666666;maxAccel=1;" +
                    "maxSpeed=15;minAccel=-1;minSpeed=5;prefSpeeds=5:0.25|10:0.25|15:0.25;" +
                    "speedChangeRate=0.016666666666666666;waitTime=0",
            ),
        )
        withTempDir { dir ->
            for (c in cases) {
                val trace = dir.resolve("t.kvt")
                val meta = KvTraceGen.generate(c.line, trace)
                val model = meta.generator
                val lines = KvTrace.metadataLines(meta)
                assertTrue("generator=$model" in lines, "TC-43: generator name of ${c.line}")
                assertTrue("generator_version=${c.version}" in lines, "TC-43: generator_version ${c.version}")
                assertTrue("rng=xoshiro256starstar-1.0" in lines, "TC-43: rng for ${c.line}")
                assertTrue("params=${c.params}" in lines, "TC-43: params for ${c.line}")
                assertEquals(c.sha, meta.configSha256, "TC-43: config_sha256 of ${c.line}")
                assertEquals(KvTrace.configSha256(c.line), meta.configSha256, "TC-43: recomputed config_sha256")
                assertEquals(KvTrace.paramsString(c.line), meta.params, "TC-43: recomputed params")
                assertEquals("xoshiro256starstar-1.0", meta.rng, "TC-43: rng metadata")
            }
        }
    }

    /** One TC-43 case: the line, its `generator_version`, `config_sha256` and `params` string. */
    private data class MetaCase(val line: String, val version: String, val sha: String, val params: String)

    /**
     * TC-68: the tiny RandomWaypoint trace `1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,` (speeds 0) and
     * the same line with `seed=8`: the SHA-256, the byte count and the single row of
     * `conformance.md` §3.4, with `generator_version=2.1.0` and `rng=xoshiro256starstar-1.0`.
     */
    @Test
    fun tc68StreamMetadataAndBytes() {
        val seed7 = "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,"
        val seed8 = "1,10,10,1,2,RandomWaypoint,0,0,0,8,-1,"
        withTempDir { dir ->
            val t7 = dir.resolve("t7.kvt")
            val meta7 = KvTraceGen.generate(seed7, t7)
            assertEquals(276, Files.size(t7), "TC-68: bytes of the seed-7 trace")
            assertEquals("fee7baa91471fd0cdbaa4e464624fbc581517cce8259935f70e808428b7c3d1b", sha256(t7))
            val text7 = String(Files.readAllBytes(t7), StandardCharsets.US_ASCII)
            assertTrue(text7.endsWith("t,id,x_cm,y_cm\n1,0,700,278\n"), "TC-68: the single row of seed 7")
            assertEquals("2.1.0", meta7.generatorVersion)
            assertEquals("xoshiro256starstar-1.0", meta7.rng)
            assertEquals(
                "533435489a6199978d03f6df0b6b4bb80f4a2c86ddc41c301f734fea3f35e217",
                meta7.configSha256,
                "TC-68: config_sha256 of seed 7",
            )
            val t8 = dir.resolve("t8.kvt")
            val meta8 = KvTraceGen.generate(seed8, t8)
            assertEquals("9c286c0e90a1f53afb33a4c9fe0132886aaa6623cc295874f2fa2f62ea6c855c", sha256(t8))
            val text8 = String(Files.readAllBytes(t8), StandardCharsets.US_ASCII)
            assertTrue(text8.endsWith("t,id,x_cm,y_cm\n1,0,821,604\n"), "TC-68: the single row of seed 8")
            assertEquals("61f5bcfa746d6c1166ce19e7ffdeb3f34cd9df743d96004d62cc0ab4d97ef751", meta8.configSha256)
        }
    }

    // ------------------------------------------------- modelParams of the parameterised models

    /**
     * The 13th column for the parameterised models: `KvTraceGen.config` accepts their `modelParams`
     * and keeps refusing it for RandomWaypoint, RandomDirection and Enterprise; an unknown key
     * and an out-of-range value are refused by the model (chapters §2); `prefSpeeds` accepts
     * `v:p|...` and refuses the invalid forms of `generators/smooth-random.md` §2; a 12-column
     * line takes the chapter defaults.
     */
    @Test
    fun modelParamsAreAcceptedForTheT010ModelsOnly() {
        val gm = KvTraceGen.config(gaussMarkovLine)
        assertEquals(mapOf("alpha" to "0.75", "meanSpeed" to "10", "velocityStdDev" to "2"), gm.modelParams)
        val bs = KvTraceGen.config(boundlessLine)
        assertEquals(mapOf("maxAccel" to "1.5", "maxTurn" to "1.5707963267948966"), bs.modelParams)
        val sr = KvTraceGen.config(smoothRandomLine)
        assertEquals("5:0.25|10:0.25|15:0.25", sr.modelParams["prefSpeeds"])
        assertEquals(7, sr.modelParams.size, "SmoothRandom: the seven modelParams keys")

        for (model in listOf("RandomWaypoint", "RandomDirection", "Enterprise")) {
            val line = "1,10,10,1,2,$model,0,0,0,7,-1,,foo=1"
            assertFailsWith<IllegalArgumentException>("modelParams refused for $model") { KvTraceGen.config(line) }
        }

        // An unknown key for a parameterised model, an out-of-range value and a bad prefSpeeds token.
        assertFailsWith<IllegalArgumentException>("unknown key") {
            KvTraceGen.generateRows("1,10,10,1,2,GaussMarkov,0,0,0,7,-1,,foo=1")
        }
        assertFailsWith<IllegalArgumentException>("alpha out of range") {
            KvTraceGen.generateRows("1,10,10,1,2,GaussMarkov,0,0,0,7,-1,,alpha=1.5")
        }
        assertFailsWith<IllegalArgumentException>("maxAccel negative") {
            KvTraceGen.generateRows("1,10,10,1,2,Boundless,5,15,0,7,-1,,maxAccel=-1")
        }
        assertFailsWith<IllegalArgumentException>("prefSpeeds sum above 1") {
            KvTraceGen.generateRows(
                "1,10,10,1,2,SmoothRandom,5,15,0,7,-1,,prefSpeeds=5:0.6|10:0.6",
            )
        }

        // parsePrefSpeeds.
        assertEquals(
            listOf(Pair(5.0, 0.25), Pair(10.0, 0.25), Pair(15.0, 0.25)),
            ModelParams.parsePrefSpeeds("5:0.25|10:0.25|15:0.25", 15.0),
            "parsePrefSpeeds of the reference line, sorted by speed",
        )
        for (text in listOf("5", "5:0", "20:0.1", "5:0.6|10:0.6", "5:0.25|5:0.25")) {
            assertFailsWith<IllegalArgumentException>("prefSpeeds '$text' must throw") {
                ModelParams.parsePrefSpeeds(text, 15.0)
            }
        }

        // A 12-column line (or an empty 13th column) is accepted for the parameterised models: defaults.
        for (model in listOf("GaussMarkov", "Boundless", "SmoothRandom")) {
            val rows = KvTraceGen.generateRows("1,1000,1000,2,50,$model,5,15,0,42,-1,").rows
            assertEquals(2, rows.size, "the default-parameter run of $model has 2 rows")
            assertTrue(rows[0].xCm in 0..100_000 && rows[0].yCm in 0..100_000, "$model inside the area")
        }
        println("modelParams: accepted for GaussMarkov, Boundless, SmoothRandom; refused elsewhere")
    }

    // ------------------------------------------------------------------ G4: the CLI failures

    /** G4: exit 2, one stderr line starting `E`, and no output file. */
    @Test
    fun g4CliFailures() {
        withTempDir { dir ->
            val out = dir.resolve("x.kvt")
            val cases = listOf(
                // unknown model
                arrayOf("--line", "1,10,10,1,2,Foo,0,0,0,7,-1,", "--out", out.toString()),
                // an 11-field line
                arrayOf("--line", "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1", "--out", out.toString()),
                // missing --out
                arrayOf("--line", "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,"),
                // --out to an unwritable path (the directory does not exist)
                arrayOf(
                    "--line",
                    "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,",
                    "--out",
                    dir.resolve("missing").resolve("x.kvt").toString(),
                ),
                // an option that is not defined, a duplicate and a missing value
                arrayOf("--line", "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,", "--out", out.toString(), "--fast"),
                arrayOf(
                    "--out",
                    out.toString(),
                    "--out",
                    out.toString(),
                    "--line",
                    "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,",
                ),
                arrayOf("--line"),
                arrayOf("--line", "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,", "--out", out.toString(), "--legacy"),
                // a modelParams token for a model that takes none
                arrayOf("--line", "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,,foo=1", "--out", out.toString()),
            )
            for (args in cases) {
                val (code, stdout, stderr) = cli(*args)
                assertEquals(2, code, "G4: exit 2 for ${args.joinToString(" ")}")
                assertEquals(1, stderr.trim().lines().size, "G4: one stderr line for ${args.joinToString(" ")}")
                assertTrue(stderr.startsWith("E"), "G4: stderr starts with E, was '$stderr'")
                assertEquals("", stdout, "G4: nothing on stdout on failure")
                assertTrue(!Files.exists(out), "G4: no output file for ${args.joinToString(" ")}")
            }
        }
    }

    /** The CLI on success: exit 0, `wrote <path> rows=<N*T> config_sha256=<hex>`, the trace written. */
    @Test
    fun cliWritesTheSameTraceAndPrintsTheSummaryLine() {
        withTempDir { dir ->
            val out = dir.resolve("x.kvt")
            val line = "1,10,10,1,2,RandomWaypoint,0,0,0,7,-1,"
            val (code, stdout, stderr) = cli("--out", out.toString(), "--line", line)
            assertEquals(0, code, "exit 0")
            assertEquals("", stderr, "no stderr line on success")
            assertEquals(
                "wrote $out rows=1 config_sha256=533435489a6199978d03f6df0b6b4bb80f4a2c86ddc41c301f734fea3f35e217",
                stdout.trim(),
            )
            assertEquals("fee7baa91471fd0cdbaa4e464624fbc581517cce8259935f70e808428b7c3d1b", sha256(out))

            // --out - writes the trace bytes to stdout and the summary line to stderr.
            val dash = cli("--line", line, "--out", "-")
            assertEquals(0, dash.first, "exit 0 for --out -")
            assertEquals(String(Files.readAllBytes(out), StandardCharsets.US_ASCII), dash.second)
            assertTrue(dash.third.startsWith("wrote - rows=1 "), "the summary line of --out -")
        }
    }

    /**
     * The same bytes from the in-memory and the file path: the rows of `generateRows` rendered with
     * `KvTrace.render` are the bytes `generate` writes; and the
     * core on the in-memory rows returns the trace SHA-256 of the file.
     */
    @Test
    fun inMemoryAndFilePathsGiveTheSameBytes() {
        val lines = listOf(rwpLine5, rdLine5, entLine5)
        withTempDir { dir ->
            for (line in lines) {
                val trace = dir.resolve("t.kvt")
                KvTraceGen.generate(line, trace)
                val inMemory = KvTraceGen.generateRows(line)
                val text = String(Files.readAllBytes(trace), StandardCharsets.US_ASCII)
                assertEquals(
                    text,
                    KvTrace.render(inMemory.meta, inMemory.rows),
                    "in-memory bytes of $line",
                )
                val cfg = KvTraceGen.config(line)
                val core = CoverageCore(cfg.area, DiskRange(cfg.radius.toInt()), cfg.history)
                val fromFile = core.run(trace, dir.resolve("out"))
                val fromMemory = core.run(inMemory.meta, inMemory.rows)
                assertEquals(fromFile.traceSha256, fromMemory.traceSha256, "the same trace sha256 for $line")
                assertEquals(fromFile.percentNum, fromMemory.percentNum, "percent_num of $line")
                assertEquals(fromFile.percentDen, fromMemory.percentDen, "percent_den of $line")
                assertEquals(fromFile.series, fromMemory.series, "series of $line")
            }
        }
    }

    // ------------------------------------------------- trace-level step rules of the chapters

    /**
     * The step rules of the generator chapters on the spec-mode traces: RandomDirection moves
     * exactly its speed every step (RD-1, speed = 5 m/s so the step is 500 cm before quantisation),
     * RandomWaypoint and Enterprise never displace more than their maximum speed in one step
     * (RWP-2, EM-3), and every position is inside the area. Tolerance 3 cm on a step: each
     * coordinate is quantised by less than 1 cm (`trace-format.md` REQ-T-9, L-1).
     */
    @Test
    fun specModeTracesObeyTheStepRules() {
        val cases = listOf(
            Triple("1,1000,1000,40,10,RandomDirection,5,5,0,7,-1,", 500.0, true),
            Triple("1,1000,1000,40,10,RandomWaypoint,5,15,0,7,-1,", 1500.0, false),
            Triple("1,1000,1000,40,10,Enterprise,5,15,0,7,-1,", 1500.0, false),
        )
        for ((line, maxStepCm, exact) in cases) {
            val rows = KvTraceGen.generateRows(line).rows
            var previous: TraceRow? = null
            var moving = 0
            for (row in rows) {
                assertTrue(row.xCm in 0..100_000 && row.yCm in 0..100_000, "inside the area: $line")
                val p = previous
                if (p != null) {
                    val dx = (row.xCm - p.xCm).toDouble()
                    val dy = (row.yCm - p.yCm).toDouble()
                    val step = Math.sqrt(dx * dx + dy * dy)
                    assertTrue(step <= maxStepCm + 3.0, "step $step cm of $line at t=${row.t}")
                    if (exact) {
                        assertTrue(
                            kotlin.math.abs(step - maxStepCm) <= 3.0,
                            "RD step $step cm should be $maxStepCm cm ($line, t=${row.t})",
                        )
                    }
                    if (step > 1.0) moving++
                }
                previous = row
            }
            assertTrue(moving > 0, "the car moves on $line")
            println("step rules $line: $moving moving steps, max $maxStepCm cm")
        }
    }

    // ----------------------------------------------------------------------------- TC-44 scan

    /** TC-44: no `Math.random()` in the generators. */
    @Test
    fun noMathRandomInTheGenerators() {
        val needle = "Math." + "random"
        val files = listOf(
            "TraceGen.kt",
            "MobilityModel.kt",
            "RandomWaypoint.kt",
            "RandomDirection.kt",
            "Enterprise.kt",
            "SimulationConfig.kt",
        )
        for (name in files) {
            val text = String(
                Files.readAllBytes(Paths.get("kotlin/src/main/kotlin/io/github/maxamiri", name)),
                StandardCharsets.US_ASCII,
            )
            assertTrue(!text.contains(needle), "$name must not call $needle()")
        }
        println("TC-44: no $needle() in the ${files.size} generator sources")
    }
}
