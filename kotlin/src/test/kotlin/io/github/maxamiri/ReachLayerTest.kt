// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The reach layer of `range-models.md` §5 (DEF-R-8, REQ-R-2, REQ-R-3, REQ-R-6, REQ-R-10):
 * the sampler vectors RM15–RM19 of §5.1 (seed 42, device 0, reach stream `seed(42, 2^63)`),
 * the determinism flag of REQ-R-2 and the parameter checks of REQ-R-3.
 *
 * The traces are the tiny synthetic traces of the tests (`RandomWaypoint`, one device); the
 * reach draws depend only on the seed and the stream, not on the positions.
 */
class ReachLayerTest {
    /** Runs [block] in a fresh temporary directory that is deleted afterwards. */
    private fun <T> withTempDir(block: (Path) -> T): T {
        val dir = Files.createTempDirectory("koverage-reach-")
        try {
            return block(dir)
        } finally {
            Files.walk(dir).use { stream ->
                stream.sorted(Collections.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    /** A generated `kvtrace 1` trace with one device, [duration] steps and seed 42. */
    private fun trace42(dir: Path, duration: Int): Path {
        val path = dir.resolve("t42-d$duration.kvt")
        KvTraceGen.generate("1,10,10,$duration,2,RandomWaypoint,0,0,0,42,-1,", path)
        return path
    }

    /** The `reach_cm` of device 0 for `t = 1 … duration` after applying the layer. */
    private fun reachOf(dir: Path, model: String, params: String, duration: Int): List<Int> {
        val inTrace = trace42(dir, duration)
        val out = dir.resolve("r2-d$duration.kvt")
        val meta = ReachLayer.apply(inTrace, out, model, params, 42L)
        assertEquals(2, meta.version, "the reach layer writes kvtrace 2")
        assertEquals(model, meta.reachModel, "reach_model is the model name (REQ-T-21)")
        return KvTraceReader().readAll(out).rows.map { requireNotNull(it.reachCm) }
    }

    /** The stream `seed(42, 2^63)` of device 0. */
    private fun reachStream(): Xoshiro256StarStar = seed(42L, Long.MIN_VALUE)

    // --------------------------------------------------------------------- RM15: QuasiUnitDisk

    @Test
    fun rm15QuasiUnitDisk() {
        val model = ReachLayer.model("QuasiUnitDisk", "annulusProbability=0.4;rInner=100;rOuter=200")
        assertFalse(model.isDeterministic, "REQ-R-2: p = 0.4 is not deterministic")
        val stream = reachStream()
        assertEquals(0x4059000000000000L, model.sample(stream).toRawBits(), "RM15 t=1: R = 100.0")
        model.sample(stream)
        model.sample(stream)
        assertEquals(0x4069000000000000L, model.sample(stream).toRawBits(), "RM15 t=4: R = 200.0")

        withTempDir { dir ->
            val reach = reachOf(dir, "QuasiUnitDisk", "annulusProbability=0.4;rInner=100;rOuter=200", 4)
            assertEquals(10000, reach[0], "RM15 t=1: reach_cm = 10000")
            assertEquals(20000, reach[3], "RM15 t=4: reach_cm = 20000")
        }
        println("RM15: QuasiUnitDisk t=1 100.0 / 10000, t=4 200.0 / 20000")
    }

    // ----------------------------------------------------------------------- RM16: LogDistance

    @Test
    fun rm16LogDistance() {
        val ldplA = "d0=1;pathLossExponent=2.5;plAt1mDb=40;sensitivityDbm=-96;shadowingSigmaDb=4;txPowerDbm=0"
        val model = ReachLayer.model("LogDistance", ldplA)
        assertFalse(model.isDeterministic, "REQ-R-2: sigma = 4 is not deterministic")
        assertEquals(0x40611519dc1154feL, model.sample(reachStream()).toRawBits(), "RM16 t=1: R = 136.659…")

        // The closed-form r50 of the same parameters (DEF-R-4): sigma = 0 is the deterministic case.
        val deterministic = ReachLayer.model(
            "LogDistance",
            "d0=1;pathLossExponent=2.5;plAt1mDb=40;sensitivityDbm=-96;shadowingSigmaDb=0;txPowerDbm=0",
        )
        assertTrue(deterministic.isDeterministic, "REQ-R-2: sigma = 0 is deterministic")
        assertEquals(0x4065b8f6705c80deL, requireNotNull(deterministic.constantReach).toRawBits(), "RM16 r50")

        withTempDir { dir ->
            val reach = reachOf(dir, "LogDistance", ldplA, 3)
            assertEquals(listOf(13665, 16526, 13680), reach, "RM16 t=1, 2, 3: reach_cm")
        }
        println("RM16: LogDistance r50 4065b8f6705c80de; reach_cm 13665, 16526, 13680")
    }

    // --------------------------------------------------------------------------- RM17: Fading

    @Test
    fun rm17Fading() {
        val params = "kFactorDb=2;pathLossExponent=2.5;plAt1mDb=40;sensitivityDbm=-96;txPowerDbm=0"
        val model = ReachLayer.model("Fading", params)
        assertFalse(model.isDeterministic, "REQ-R-2: Fading is never deterministic")
        val stream = reachStream()
        assertEquals(0x4066f25d07e1ce4eL, model.sample(stream).toRawBits(), "RM17 t=1: R = 183.573…")
        assertEquals(0x40643502ba0b7059L, model.sample(stream).toRawBits(), "RM17 t=2: R = 161.656…")

        withTempDir { dir ->
            assertEquals(listOf(18357, 16165), reachOf(dir, "Fading", params, 2), "RM17: reach_cm")
        }
        println("RM17: Fading k=2 dB: 183573856… / 18357, 161656582… / 16165")
    }

    // --------------------------------------------------------------------- RM18: Fading (Rayleigh)

    @Test
    fun rm18FadingRayleigh() {
        val params = "pathLossExponent=2.5;plAt1mDb=40;sensitivityDbm=-96;txPowerDbm=0"
        val model = ReachLayer.model("Fading", params)
        assertEquals(0x4057a47e52eb9997L, model.sample(reachStream()).toRawBits(), "RM18 t=1: R = 94.570…")
        withTempDir { dir ->
            assertEquals(listOf(9457), reachOf(dir, "Fading", params, 1), "RM18: reach_cm")
        }
        println("RM18: Fading Rayleigh: 94.570210… / 9457")
    }

    // ------------------------------------------------------------------------ RM19: Industrial24

    @Test
    fun rm19Industrial24() {
        val model = ReachLayer.model("Industrial24", "scenario=nlos")
        assertFalse(model.isDeterministic, "REQ-R-2: Industrial24 with sigma > 0 is not deterministic")
        withTempDir { dir ->
            assertEquals(listOf(20496, 23010), reachOf(dir, "Industrial24", "scenario=nlos", 2), "RM19: reach_cm")
        }
        println("RM19: Industrial24 nlos: 20496, 23010")
    }

    // ------------------------------------------------------ REQ-R-2: the determinism flag

    @Test
    fun deterministicModelsConsumeNoDraw() {
        assertTrue(ReachLayer.model("QuasiUnitDisk", "annulusProbability=1;rInner=1;rOuter=2").isDeterministic)
        assertEquals(
            2.0,
            ReachLayer.model("QuasiUnitDisk", "annulusProbability=1;rInner=1;rOuter=2").constantReach,
            "p = 1 is the disk of radius rOuter",
        )
        assertEquals(
            1.0,
            ReachLayer.model("QuasiUnitDisk", "annulusProbability=0;rInner=1;rOuter=2").constantReach,
            "p = 0 is the disk of radius rInner",
        )
        assertTrue(ReachLayer.model("QuasiUnitDisk", "rInner=2;rOuter=2").isDeterministic, "rInner = rOuter")

        // A deterministic model consumes no draw: its output does not depend on the stream, and the
        // trace of a deterministic model has the constant reach in every row.
        val constant = ReachLayer.model("LogDistance", "pathLossExponent=2.5;plAt1mDb=40;shadowingSigmaDb=0")
        assertEquals(0x4065b8f6705c80deL, requireNotNull(constant.constantReach).toRawBits())
        withTempDir { dir ->
            val reach = reachOf(dir, "LogDistance", "pathLossExponent=2.5;plAt1mDb=40;shadowingSigmaDb=0", 3)
            assertEquals(listOf(17378, 17378, 17378), reach, "the constant reach, floored to cm")
        }
        println("REQ-R-2: deterministic QuasiUnitDisk and LogDistance(sigma = 0) consume no draw")
    }

    // --------------------------------------------------------- REQ-R-3: parameter validation

    @Test
    fun invalidParametersNameTheKey() {
        val cases = listOf(
            Triple("QuasiUnitDisk", "", "rOuter"),
            Triple("QuasiUnitDisk", "rInner=3;rOuter=2", "rInner"),
            Triple("QuasiUnitDisk", "annulusProbability=1.5;rOuter=2", "annulusProbability"),
            Triple("QuasiUnitDisk", "rOuter=-1", "rOuter"),
            Triple("LogDistance", "pathLossExponent=0;plAt1mDb=40;shadowingSigmaDb=4", "pathLossExponent"),
            Triple("LogDistance", "pathLossExponent=2.5;plAt1mDb=40;shadowingSigmaDb=-1", "shadowingSigmaDb"),
            Triple("LogDistance", "d0=0;pathLossExponent=2.5;plAt1mDb=40;shadowingSigmaDb=4", "d0"),
            Triple("LogDistance", "d0=1;pathLossExponent=2.5;plAt1mDb=40;shadowingSigmaDb=4;bogus=1", "bogus"),
            Triple("Fading", "kFactorDb=-1;pathLossExponent=2.5;plAt1mDb=40", "kFactorDb"),
            Triple("Fading", "pathLossExponent=2.5;kFactorDb=NaN;plAt1mDb=40", "kFactorDb"),
            Triple("Industrial24", "scenario=mid", "scenario"),
            Triple("Industrial24", "scenario=nlos;frequencyGhz=0", "frequencyGhz"),
            Triple("Industrial24", "", "scenario"),
            Triple("bogus", "", "bogus"),
        )
        for ((model, params, key) in cases) {
            val error = assertFailsWith<ReachLayerException>("$model / '$params' must be rejected") {
                ReachLayer.model(model, params)
            }
            assertTrue(
                error.message!!.contains(key),
                "REQ-R-3: the message must name '$key', was '${error.message}'",
            )
        }
        println("REQ-R-3: ${cases.size} invalid models rejected, each message naming the key")
    }

    // ------------------------------------------------------------- DEF-R-8: the layer's bytes

    /** The reach layer keeps the positions and the metadata, adds `reach_model`, and writes v2. */
    @Test
    fun reachLayerKeepsPositionsAndMetadata() {
        withTempDir { dir ->
            val inTrace = trace42(dir, 4)
            val input = KvTraceReader().readAll(inTrace)
            val out = dir.resolve("r2.kvt")
            val meta = ReachLayer.apply(inTrace, out, "QuasiUnitDisk", "annulusProbability=0.4;rInner=1;rOuter=2", 42L)

            assertEquals(2, meta.version)
            assertEquals("QuasiUnitDisk", meta.reachModel)
            assertEquals(input.meta.generator, meta.generator)
            assertEquals(input.meta.generatorVersion, meta.generatorVersion)
            assertEquals(input.meta.params, meta.params)
            assertEquals(input.meta.seed, meta.seed)

            val output = KvTraceReader().readAll(out)
            assertEquals(input.rows.size, output.rows.size)
            for ((a, b) in input.rows.zip(output.rows)) {
                assertEquals(a.t, b.t)
                assertEquals(a.id, b.id)
                assertEquals(a.xCm, b.xCm, "DEF-R-8: positions are not changed")
                assertEquals(a.yCm, b.yCm, "DEF-R-8: positions are not changed")
            }
            // The input trace is untouched: still kvtrace 1 with its own bytes.
            assertEquals(1, KvTraceReader().readAll(inTrace).meta.version)
            assertEquals("kvtrace 1", Files.readAllLines(inTrace, StandardCharsets.US_ASCII)[0])
        }
    }

    /** REQ-R-10: the layer rejects an input that is not a `kvtrace 1` trace and leaves no output. */
    @Test
    fun reachLayerRejectsAV2Input() {
        withTempDir { dir ->
            val inTrace = trace42(dir, 1)
            val first = dir.resolve("r2-first.kvt")
            ReachLayer.apply(inTrace, first, "QuasiUnitDisk", "annulusProbability=0.4;rInner=1;rOuter=2", 42L)
            val second = dir.resolve("r2-second.kvt")
            assertFailsWith<ReachLayerException> {
                ReachLayer.apply(first, second, "QuasiUnitDisk", "annulusProbability=0.4;rInner=1;rOuter=2", 42L)
            }
            assertFalse(Files.exists(second), "no output file of a failed layer")
        }
    }
}
