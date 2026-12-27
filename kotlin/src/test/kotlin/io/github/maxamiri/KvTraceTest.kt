// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.math.floor
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tests of the trace codec (`trace-format.md` §1–§8): TR1–TR5, the G3-style metadata (TC-19), the error corpus of
 * REQ-T-15 (E01–E13), the golden trace of `conformance.md` §2 and the `kvtrace 2` example of
 * §2.1 (TC-69), `toCm` (TC-16), the config hash vectors (TC-17) and the `kvb1` round trip
 * (TC-18). The corpus and the manifest `errors.tsv` are in `kotlin/src/test/resources/formats/` and
 * are shared with the Python tests of `tools/`.
 */
class KvTraceTest {
    private val formats: Path = Paths.get("kotlin/src/test/resources/formats")

    private val goldenText = listOf(
        "kvtrace 1",
        "area=10x10",
        "config_sha256=427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b",
        "devices=1",
        "dt=1",
        "duration=2",
        "generator=hand",
        "generator_version=1",
        "params=",
        "seed=none",
        "t,id,x_cm,y_cm",
        "1,0,250,550",
        "2,0,300,600",
        "",
    ).joinToString("\n")

    private val goldenReachText = listOf(
        "kvtrace 2",
        "area=10x10",
        "config_sha256=427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b",
        "devices=1",
        "dt=1",
        "duration=2",
        "generator=hand",
        "generator_version=1",
        "params=",
        "reach_model=LogDistance",
        "seed=none",
        "t,id,x_cm,y_cm,reach_cm",
        "1,0,250,550,150",
        "2,0,300,600,0",
        "",
    ).joinToString("\n")

    /** The metadata of the golden trace (`conformance.md` §2). */
    private fun goldenMeta(): TraceMeta = TraceMeta(
        areaX = 10,
        areaY = 10,
        configSha256 = HAND_CONFIG_SHA,
        devices = 1,
        duration = 2,
        generator = "hand",
        generatorVersion = "1",
        params = "",
        seed = "none",
    )

    private fun goldenRows(): List<TraceRow> = listOf(TraceRow(1, 0, 250, 550), TraceRow(2, 0, 300, 600))

    /** The metadata of the `kvtrace 2` example (`conformance.md` §2.1). */
    private fun goldenReachMeta(): TraceMeta = goldenMeta().copy(version = 2, reachModel = "LogDistance")

    private fun goldenReachRows(): List<TraceRow> = listOf(TraceRow(1, 0, 250, 550, 150), TraceRow(2, 0, 300, 600, 0))

    private fun corpusBytes(name: String): ByteArray = Files.readAllBytes(formats.resolve(name))

    // ---------------------------------------------------------------- TR1: bytes of the golden traces

    @Test
    fun tr1GoldenTraceFromFieldsIsTheGoldenBytes() {
        val text = KvTrace.render(goldenMeta(), goldenRows())
        assertEquals(goldenText, text, "the golden trace text of conformance.md §2")
        val bytes = text.toByteArray(StandardCharsets.US_ASCII)
        assertEquals(218, bytes.size, "the golden trace has 218 bytes")
        assertEquals(GOLDEN_SHA, KvTrace.sha256Hex(bytes), "the SHA-256 of the golden trace")
        assertEquals(HAND_CONFIG_SHA, KvTrace.configSha256(HAND_LINE), "config_sha256 of the hand pseudo-line")
        assertEquals(goldenText, String(corpusBytes("golden.kvt"), StandardCharsets.US_ASCII))
        assertEquals(GOLDEN_SHA, KvTrace.sha256Hex(corpusBytes("golden.kvt")), "the golden file of the corpus")
        println("TR1: golden trace ${bytes.size} bytes sha256 ${KvTrace.sha256Hex(bytes)}")
    }

    @Test
    fun tr1GoldenTraceRoundTripThroughReaderAndWriter() {
        val parsed = KvTraceReader().readAll(formats.resolve("golden.kvt"))
        assertEquals(goldenMeta(), parsed.meta, "the metadata of the golden trace")
        assertEquals(goldenRows(), parsed.rows, "the two rows of the golden trace")
        assertEquals(goldenText, KvTrace.render(parsed.meta, parsed.rows), "render(read(golden)) = golden")
        withTempDir { dir ->
            val out = dir.resolve("golden.kvt")
            KvTrace.write(out, parsed.meta, parsed.rows)
            assertTrue(
                corpusBytes("golden.kvt").contentEquals(Files.readAllBytes(out)),
                "the writer reproduces the golden bytes",
            )
        }
    }

    @Test
    fun tr1Kvtrace2ExampleIsTheGoldenReachBytes() {
        val text = KvTrace.render(goldenReachMeta(), goldenReachRows())
        assertEquals(goldenReachText, text, "the kvtrace 2 example of conformance.md §2.1")
        val bytes = text.toByteArray(StandardCharsets.US_ASCII)
        assertEquals(257, bytes.size, "the kvtrace 2 example has 257 bytes")
        assertEquals(GOLDEN_REACH_SHA, KvTrace.sha256Hex(bytes), "the SHA-256 of the kvtrace 2 example")
        assertTrue(corpusBytes("golden-reach.kvt").contentEquals(bytes), "the kvtrace 2 file of the corpus")
        val parsed = KvTraceReader().readAll(formats.resolve("golden-reach.kvt"))
        assertEquals(goldenReachMeta(), parsed.meta, "the metadata of the kvtrace 2 example")
        assertEquals(goldenReachRows(), parsed.rows, "the reach_cm values of the kvtrace 2 example")
        println("TR1: kvtrace 2 example ${bytes.size} bytes sha256 ${KvTrace.sha256Hex(bytes)}")
    }

    @Test
    fun tr1ValidCorpusRoundTrips() {
        val files = Files.newDirectoryStream(formats.resolve("valid"), "*.kvt").use { it.toList() }
        assertTrue(files.size >= 10, "the valid corpus must have the expected files, has ${files.size}")
        for (file in files.sortedBy { it.fileName.toString() }) {
            val original = Files.readAllBytes(file)
            val parsed = KvTraceReader().readAll(file)
            assertEquals('\n'.code.toByte(), original.last(), "every trace ends in LF: ${file.fileName}")
            assertEquals(parsed.meta.devices * parsed.meta.duration, parsed.rows.size, "rows of ${file.fileName}")
            assertEquals(
                String(original, StandardCharsets.US_ASCII),
                KvTrace.render(parsed.meta, parsed.rows),
                "render(read(${file.fileName})) = ${file.fileName}",
            )
            withTempDir { dir ->
                val out = dir.resolve(file.fileName.toString())
                KvTrace.write(out, parsed.meta, parsed.rows)
                assertTrue(original.contentEquals(Files.readAllBytes(out)), "write(read(${file.fileName})) = file")
            }
            for (row in parsed.rows) {
                if (parsed.meta.version == 1) {
                    assertEquals(null, row.reachCm, "kvtrace 1 rows have no reach_cm")
                } else {
                    assertNotNull(row.reachCm, "kvtrace 2 rows have reach_cm")
                }
            }
        }
        println("TR1: ${files.size} valid corpus traces round trip byte for byte")
    }

    // ---------------------------------------------------------------- TR2: config hash and params

    @Test
    fun tr2ConfigSha256AndParamsVectors() {
        val vectors = listOf(
            Triple(
                "1,10,10,2,0,hand,0,0,0,none,-1,",
                "427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b",
                "",
            ),
            Triple(
                "5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,",
                "eef5f10b76c47af4d6bd540ddfc0ab505649132a2075c352374278635f284431",
                "maxSpeed=15;minSpeed=5;waitTime=0",
            ),
            Triple(
                "6,5000,5000,600,100,RandomWaypoint,5,15,0,42,-1,",
                "fcc7b0f3868804229682c4aa88baae0799148f7eae4a13a15168987d4a8ef1d5",
                "maxSpeed=15;minSpeed=5;waitTime=0",
            ),
            Triple(
                "5,5000,5000,600,50,GaussMarkov,5,15,0,42,-1,,alpha=0.75;meanSpeed=10;velocityStdDev=2",
                "2423948af21ea504632c9b4588207d5483074a6124d3985708a2110de9e6c6e8",
                "alpha=0.75;maxSpeed=15;meanSpeed=10;minSpeed=5;velocityStdDev=2;waitTime=0",
            ),
            Triple(
                "5,5000,5000,600,50,SmoothRandom,5,15,0,42,-1,,prefSpeeds=5:0.25|10:0.25|15:0.25;maxAccel=1;" +
                    "minAccel=-1;speedChangeRate=0.016666666666666666;" +
                    "directionChangeRate=0.016666666666666666;curveTimeMin=2;curveTimeMax=10",
                "8ec176c6b73a7b090315e8cce6506d5a3b45651f766b4b1beacb1e9f7d5abbcd",
                "curveTimeMax=10;curveTimeMin=2;directionChangeRate=0.016666666666666666;maxAccel=1;" +
                    "maxSpeed=15;minAccel=-1;minSpeed=5;prefSpeeds=5:0.25|10:0.25|15:0.25;" +
                    "speedChangeRate=0.016666666666666666;waitTime=0",
            ),
        )
        for ((line, sha, params) in vectors) {
            assertEquals(sha, KvTrace.configSha256(line), "config_sha256 of $line")
            assertEquals(params, KvTrace.paramsString(line), "params of $line")
        }
        // REQ-T-5: the merge is not applied when generator is `hand`; the REQ-T-11
        // table and the golden trace of conformance.md §2 have params = "".
        assertEquals("", KvTrace.paramsString(HAND_LINE))
        val canonical = KvTrace.canonicalConfigText(HAND_LINE)
        assertEquals(
            "koverage-generator-config v1\nareaX=10\nareaY=10\ncarCount=1\nduration=2\nmaxSpeed=0\n" +
                "minSpeed=0\nmobility=hand\nmodelParams=\nseed=none\nwaitTime=0\n",
            canonical,
            "the canonical config text of the hand pseudo-line",
        )
        println("TR2: 5 config_sha256 and params vectors exact")
    }

    // ---------------------------------------------------------------- TR3 / TC-16: toCm

    @Test
    fun tr3ToCmVectorsAndRandomDoubles() {
        val vectors = listOf(
            0.0 to 0, 0.999 to 99, 1.0 to 100, 9.999 to 999, 12.345678 to 1234, 4999.999999 to 499999,
            1.5 to 150, 2.0 to 200, 10.0 to 1000, 5000.0 to 500000, 21474836.0 to 2147483600,
        )
        for ((x, expected) in vectors) {
            assertEquals(expected, KvTrace.toCm(x), "toCm($x)")
        }
        val random = Random(20261220)
        var checked = 0
        for (i in 0 until 1_000_000) {
            val x = random.nextDouble() * 5000.0
            val q = KvTrace.toCm(x)
            assertEquals(floor(x).toInt(), q / 100, "toCm($x) div 100 must be floor(x)")
            val residual = 100.0 * x - q
            assertTrue(residual >= 0.0 && residual < 1.0 + 1.0e-9, "100x - toCm(x) = $residual for x = $x")
            checked++
        }
        assertEquals(1_000_000, checked)
        println("TR3/TC-16: ${vectors.size} vectors and $checked random doubles in [0, 5000]")
    }

    // ---------------------------------------------------------------- TC-86: the domain of toCm

    @Test
    fun tc86ToCmRefusesValuesOutsideItsDomain() {
        for (x in listOf(-0.001, 21_474_837.0)) {
            assertFailsWith<IllegalArgumentException>("toCm($x) must be refused (REQ-T-9)") { KvTrace.toCm(x) }
        }
        println("TC-86: toCm(-0.001) and toCm(21474837.0) are refused")
    }

    // ---------------------------------------------------------------- TR4: the error corpus

    @Test
    fun tr4ErrorCorpusCodesAndLines() {
        val cases = readErrorManifest()
        assertTrue(cases.size >= 100, "the error corpus must have its files, has ${cases.size}")
        val seenCodes = HashSet<String>()
        for ((name, code, line) in cases) {
            val bytes = corpusBytes("errors/$name")
            val error = assertFailsWith<KvTraceException>("$name must be rejected with $code") {
                KvTraceReader().parse(bytes)
            }
            assertEquals(code, error.code, "code of $name ($error)")
            assertEquals(line, error.line, "line of $name ($error)")
            assertEquals("kvtrace: $code line $line: ${error.detail}", error.message, "message format of $name")
            seenCodes.add(error.code)
        }
        assertEquals(
            (1..13).map { "E%02d".format(it) }.toSet(),
            seenCodes,
            "the corpus must cover every code E01–E13",
        )
        println("TR4: ${cases.size} malformed files rejected with the expected code and line; codes $seenCodes")
    }

    @Test
    fun tc15ParserRejections() {
        // The examples of TC-15 (conformance.md §3.1), each mapped to a corpus file: CR, kvtrace 3,
        // unknown key, keys out of order, dt=2, missing seed, bad header, leading zero, t=0 row,
        // duplicate id, id >= N, x_cm > 100W, extra row, E13 reach_cm > 10^8.
        val cases = listOf(
            Triple("e01-crlf-line4.kvt", "E01", 4),
            Triple("e02-kvtrace-3.kvt", "E02", 1),
            Triple("e03-unknown-key.kvt", "E03", 11),
            Triple("e03-out-of-order.kvt", "E03", 6),
            Triple("e05-dt-2.kvt", "E05", 5),
            Triple("e04-missing-seed.kvt", "E04", 10),
            Triple("e06-header-names.kvt", "E06", 11),
            Triple("e07-leading-zero.kvt", "E07", 12),
            Triple("e08-t-zero.kvt", "E08", 12),
            Triple("e08-duplicate-row.kvt", "E08", 13),
            Triple("e10-id-one-device.kvt", "E10", 12),
            Triple("e11-x-too-big.kvt", "E11", 12),
            Triple("e12-extra-row.kvt", "E12", 14),
            Triple("e13-reach-too-big.kvt", "E13", 13),
        )
        for ((name, code, line) in cases) {
            val error = assertFailsWith<KvTraceException>(name) { KvTraceReader().parse(corpusBytes("errors/$name")) }
            assertEquals(code, error.code, "TC-15: $name")
            assertEquals(line, error.line, "TC-15: $name")
        }
        println("TC-15: ${cases.size} parser rejections with the specified code and line")
    }

    @Test
    fun tc22ParserPrecedence() {
        val error = assertFailsWith<KvTraceException> {
            KvTraceReader().parse(corpusBytes("errors/precedence-e05-line3-before-line7.kvt"))
        }
        assertEquals("E05", error.code, "TC-22: the line-3 code wins over the line-7 code")
        assertEquals(3, error.line, "TC-22: line 3")
    }

    @Test
    fun tc27EncodingErrors() {
        val names = listOf(
            "e01-crlf-line4.kvt",
            "e01-bom.kvt",
            "e01-no-final-lf.kvt",
            "e01-tab.kvt",
            "e01-utf8.kvt",
        )
        for (name in names) {
            val error = assertFailsWith<KvTraceException>(name) { KvTraceReader().parse(corpusBytes("errors/$name")) }
            assertEquals("E01", error.code, "TC-27: $name")
        }
    }

    @Test
    fun tc28MetadataGrammarErrors() {
        val cases = listOf(
            "e05-dt-2.kvt" to "E05",
            "e04-missing-seed.kvt" to "E04",
            "e05-seed-plus.kvt" to "E05",
            "e05-area-zero.kvt" to "E05",
        )
        for ((name, code) in cases) {
            val error = assertFailsWith<KvTraceException>(name) { KvTraceReader().parse(corpusBytes("errors/$name")) }
            assertEquals(code, error.code, "TC-28: $name")
        }
    }

    @Test
    fun tc69Kvtrace2Parser() {
        val accepted = KvTraceReader().readAll(formats.resolve("golden-reach.kvt"))
        assertEquals(2, accepted.rows.size, "TC-69: the 257-byte example is accepted")
        val rejected = listOf(
            "e13-reach-too-big.kvt" to ("E13" to 13),
            "e04-missing-reach-model.kvt" to ("E04" to 11),
            "e05-reach-model-unknown.kvt" to ("E05" to 10),
            "e06-header-v1-in-v2.kvt" to ("E06" to 12),
            "e07-four-fields-in-v2.kvt" to ("E07" to 13),
            "e03-reach-model-in-v1.kvt" to ("E03" to 10),
        )
        for ((name, expected) in rejected) {
            val error = assertFailsWith<KvTraceException>(name) { KvTraceReader().parse(corpusBytes("errors/$name")) }
            assertEquals(expected.first, error.code, "TC-69: $name")
            assertEquals(expected.second, error.line, "TC-69: $name")
        }
        println("TC-69: the kvtrace 2 example accepted; ${rejected.size} rejections as specified")
    }

    // ---------------------------------------------------------------- G3-style metadata (TC-19)

    @Test
    fun tc19MetadataOfAGeneratorTrace() {
        val line = "5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,"
        val meta = TraceMeta(
            areaX = 5000,
            areaY = 5000,
            configSha256 = KvTrace.configSha256(line),
            devices = 5,
            duration = 600,
            generator = "RandomWaypoint",
            generatorVersion = "2.1.0",
            params = KvTrace.paramsString(line),
            seed = "42",
            rng = "xoshiro256starstar-1.0",
        )
        val expected = listOf(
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
        )
        assertEquals(expected, KvTrace.metadataLines(meta), "TC-19 metadata lines (G3)")
        withTempDir { dir ->
            val out = dir.resolve("g3.kvt")
            KvTraceWriter(out, meta).use { writer ->
                for (t in 1..meta.duration) for (id in 0 until meta.devices) writer.row(t, id, id * 100, t * 10)
            }
            val parsed = KvTraceReader().readAll(out)
            assertEquals(meta, parsed.meta, "TC-19: the metadata round trips")
            assertEquals(3000, parsed.rows.size, "TC-19: devices x duration rows")
            val text = String(Files.readAllBytes(out), StandardCharsets.US_ASCII)
            assertTrue(text.startsWith("kvtrace 1\n" + expected.joinToString("\n") + "\n"), "TC-19: header block")
        }
        println("TC-19: the metadata of a RandomWaypoint trace exact, 3000 rows round trip")
    }

    // ---------------------------------------------------------------- TR5 / TC-18: kvb1

    @Test
    fun tr5Kvb1RoundTrip() {
        withTempDir { dir ->
            val golden = dir.resolve("golden.kvt")
            KvTrace.write(golden, goldenMeta(), goldenRows())
            val kvb = dir.resolve("golden.kvb1")
            val (exit, out, err) = runPython("tools/kvb2kvt.py", golden.toString(), kvb.toString())
            assertEquals(0, exit, "kvb2kvt encode failed: $out$err")
            val binary = Files.readAllBytes(kvb)
            assertEquals("KVB1", String(binary.copyOfRange(0, 4), StandardCharsets.US_ASCII), "magic")
            val m = (binary[4].toInt() and 0xFF) or ((binary[5].toInt() and 0xFF) shl 8) or
                ((binary[6].toInt() and 0xFF) shl 16) or ((binary[7].toInt() and 0xFF) shl 24)
            assertEquals(184, m, "M: the metadata lines and the column header, with LFs")
            assertEquals(16, binary.size - 8 - m, "payload 8 * 1 * 2 = 16 bytes")
            assertEquals(16, 8 * goldenMeta().devices * goldenMeta().duration)
            val text = dir.resolve("golden.txt")
            val (exit2, out2, err2) = runPython("tools/kvb2kvt.py", kvb.toString(), text.toString())
            assertEquals(0, exit2, "kvb2kvt decode failed: $out2$err2")
            assertTrue(corpusBytes("golden.kvt").contentEquals(Files.readAllBytes(text)), "kvb1 -> text = golden")
            // Kotlin writer -> Python reader (`kvtrace_io.py check`), TR5.
            val (exit3, out3, err3) = runPython("tools/kvtrace_io.py", "check", golden.toString())
            assertEquals(0, exit3, "python check of the Kotlin golden failed: $out3$err3")
            assertTrue(out3.startsWith("ok 218 bytes $GOLDEN_SHA rows 2"), "python check output: $out3")
            println("TR5/TC-18: kvb1 round trip, payload 16 bytes; python reads the Kotlin writer's golden ($out3)")
        }
    }

    @Test
    fun crossLanguageWritersProduceTheSameGoldenBytes() {
        withTempDir { dir ->
            val kotlinOut = dir.resolve("golden-kotlin.kvt")
            KvTrace.write(kotlinOut, goldenMeta(), goldenRows())
            val pythonOut = dir.resolve("golden-python.kvt")
            val (exit, out, err) = runPython(
                "tools/kvtrace_io.py",
                "rewrite",
                kotlinOut.toString(),
                pythonOut.toString(),
            )
            assertEquals(0, exit, "python rewrite failed: $out$err")
            val pythonBytes = Files.readAllBytes(pythonOut)
            assertTrue(Files.readAllBytes(kotlinOut).contentEquals(pythonBytes), "Kotlin and Python writers differ")
            assertEquals(GOLDEN_SHA, KvTrace.sha256Hex(pythonBytes), "the Python writer's golden bytes")
            val reachOut = dir.resolve("reach-kotlin.kvt")
            KvTrace.write(reachOut, goldenReachMeta(), goldenReachRows())
            val reachPy = dir.resolve("reach-python.kvt")
            val (exit2, out2, err2) = runPython(
                "tools/kvtrace_io.py",
                "rewrite",
                reachOut.toString(),
                reachPy.toString(),
            )
            assertEquals(0, exit2, "python rewrite of the kvtrace 2 example failed: $out2$err2")
            assertEquals(GOLDEN_REACH_SHA, KvTrace.sha256Hex(Files.readAllBytes(reachPy)), "the kvtrace 2 bytes")
            println("TR1/TR5 cross-language: Kotlin and Python writers give the same golden and kvtrace 2 bytes")
        }
    }

    @Test
    fun crossLanguageErrorCodeAgreement() {
        val names = listOf(
            "e01-crlf-line4.kvt",
            "e03-out-of-order.kvt",
            "e05-dt-2.kvt",
            "e07-leading-zero.kvt",
            "e09-skip-id.kvt",
            "e11-x-too-big.kvt",
            "e13-reach-too-big.kvt",
            "e13-second-row.kvt",
        )
        val manifest = readErrorManifest().associateBy({ it.first }, { it })
        for (name in names) {
            val expected = manifest.getValue(name)
            val (exit, out, err) = runPython("tools/kvtrace_io.py", "check", formats.resolve("errors/$name").toString())
            assertEquals(2, exit, "python check exit code of $name: $out$err")
            val line = err.lineSequence().firstOrNull() ?: ""
            assertTrue(
                line.startsWith("kvtrace: ${expected.second} line ${expected.third}:"),
                "python error line of $name: '$line', expected ${expected.second} line ${expected.third}",
            )
        }
        println("cross-language: python reports the same code and line for ${names.size} error files")
    }

    // ---------------------------------------------------------------- the writer's own checks

    @Test
    fun writerRejectsInvalidUse() {
        withTempDir { dir ->
            val out = dir.resolve("x.kvt")
            assertFailsWith<IllegalArgumentException>("a row out of canonical order") {
                KvTraceWriter(out, goldenMeta()).use { it.row(2, 0, 250, 550) }
            }
            assertFailsWith<IllegalStateException>("a trace with fewer rows than devices x duration") {
                KvTraceWriter(out, goldenMeta()).use { it.row(1, 0, 250, 550) }
            }
            assertFailsWith<IllegalStateException>("more rows than devices x duration") {
                KvTraceWriter(out, goldenMeta()).use { writer ->
                    writer.row(1, 0, 250, 550)
                    writer.row(2, 0, 300, 600)
                    writer.row(3, 0, 300, 600)
                }
            }
            assertFailsWith<IllegalArgumentException>("a reach_cm on a kvtrace 1 row") {
                KvTraceWriter(out, goldenMeta()).use { it.row(1, 0, 250, 550, 150) }
            }
            assertFailsWith<IllegalArgumentException>("a row outside the area") {
                KvTraceWriter(out, goldenMeta()).use { it.row(1, 0, 1001, 550) }
            }
            assertFailsWith<IllegalArgumentException>("a kvtrace 1 metadata block with reach_model") {
                KvTraceWriter(out, goldenMeta().copy(reachModel = "LogDistance"))
            }
            assertFailsWith<IllegalArgumentException>("a kvtrace 2 metadata block without reach_model") {
                KvTraceWriter(out, goldenMeta().copy(version = 2))
            }
            assertFailsWith<IllegalArgumentException>("a metadata block with a bad config_sha256") {
                KvTraceWriter(out, goldenMeta().copy(configSha256 = "ABC"))
            }
            assertFailsWith<IllegalArgumentException>("a kvtrace 2 row without reach_cm") {
                KvTraceWriter(out, goldenReachMeta()).use { it.row(1, 0, 250, 550) }
            }
        }
        println("writer: 9 invalid uses rejected")
    }

    @Test
    fun emptyTracesHaveNoRowsAndAcceptNoData() {
        for (name in listOf("empty-n0-t0.kvt", "n0-t3.kvt", "n1-t0.kvt", "reach-empty.kvt")) {
            val parsed = KvTraceReader().readAll(formats.resolve("valid/$name"))
            assertEquals(0, parsed.rows.size, "$name has an empty data block")
        }
        val error = assertFailsWith<KvTraceException> {
            KvTraceReader().parse(corpusBytes("errors/e12-extra-row-zero-devices.kvt"))
        }
        assertEquals("E12", error.code, "a row in a trace with devices = 0")
        assertEquals(12, error.line, "the line of the row")
    }

    private fun readErrorManifest(): List<Triple<String, String, Int>> {
        val lines = Files.readAllLines(formats.resolve("errors.tsv"), StandardCharsets.US_ASCII)
        return lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val parts = line.split("\t")
            Triple(parts[0], parts[1], parts[2].toInt())
        }
    }

    private fun withTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("kvtrace")
        try {
            block(dir)
        } finally {
            Files.newDirectoryStream(dir).use { stream -> for (p in stream) Files.deleteIfExists(p) }
            Files.deleteIfExists(dir)
        }
    }

    private fun runPython(vararg args: String): Triple<Int, String, String> {
        val command = mutableListOf("python3")
        command.addAll(args)
        val process = ProcessBuilder(command).start()
        val out = process.inputStream.bufferedReader().use { it.readText() }
        val err = process.errorStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        return Triple(exit, out, err)
    }

    private companion object {
        const val GOLDEN_SHA = "508412c019fc9c5af646842c7e18f47bad046f892e505324265979808282f4d9"
        const val GOLDEN_REACH_SHA = "f19bb2ff7347e12ad068ce834c76183990acc3db86d1e533dda298453eb1f8f3"
        const val HAND_CONFIG_SHA = "427671c3b1c3d0bccac1c05fd4458a3927033f2e070399ea0c7009e814ea6a2b"
        const val HAND_LINE = "1,10,10,2,0,hand,0,0,0,none,-1,"
    }
}
