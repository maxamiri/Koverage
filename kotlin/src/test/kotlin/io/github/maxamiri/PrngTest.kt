// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The known-answer vectors TC-64…TC-67 of `prng.md` §7 (`conformance.md` §3.4), every
 * value compared as the 16 hex digits of its bit pattern, and the cross-language test that runs
 * `tools/prng.py` and compares 10 000 draws of each draw function bit for bit.
 */
class PrngTest {
    private fun hexBits(x: Double): String = "%016x".format(x.toRawBits())

    private fun hexWord(w: Long): String = "%016x".format(w)

    private fun doubleFromBits(hex: String): Double = Double.fromBits(java.lang.Long.parseUnsignedLong(hex, 16))

    private data class SeedRow(val seed64: Long, val streamId: Long, val state: String, val outputs: String)

    // ------------------------------------------------------------------ TC-64 (prng.md §7.1)

    @Test
    fun tc64SplitMix64AndSeeding() {
        var z = 0L
        val words = (0 until 6).map {
            val step = splitmix64(z)
            z = step.second
            hexWord(step.first)
        }
        assertEquals(
            listOf(
                "e220a8397b1dcdaf",
                "6e789e6aa1b965f4",
                "06c45d188009454f",
                "f88bb8a8724c81ec",
                "1b39896a51a8749b",
                "53cb9f0c747ea2ea",
            ),
            words,
            "SplitMix64 from z = 0, first six words",
        )
        val rows = listOf(
            SeedRow(
                0L,
                0L,
                "e220a8397b1dcdaf 6e789e6aa1b965f4 06c45d188009454f f88bb8a8724c81ec",
                "99ec5f36cb75f2b4 bf6e1f784956452a 1a5f849d4933e6e0",
            ),
            SeedRow(
                42L,
                0L,
                "bdd732262feb6e95 28efe333b266f103 47526757130f9f52 581ce1ff0e4ae394",
                "15780b2e0c2ec716 6104d9866d113a7e ae17533239e499a1",
            ),
            SeedRow(
                12345L,
                0L,
                "22118258a9d111a0 346edce5f713f8ed 1e9a57bc80e6721d 2d160e7e5c3f42ca",
                "be6a36374160d49b 214aaa0637a688c6 f69d16de9954d388",
            ),
            SeedRow(
                12345L,
                1L,
                "b36d477d05033a51 10f8953b6955c1b2 4711f5c993488b70 34ba3ae96257bac2",
                "d91db8c20986267a 9d7a27ec2ce4ed93 b5e71d8e434ced42",
            ),
            SeedRow(
                42L,
                Long.MIN_VALUE,
                "23fc20e9c53267c8 2a0ab8b640027548 d8188343ec363bb9 13f7954593846020",
                "f13c04a0374ed7b1 6d61ff3b0a9f82ec 9237548957b1e53b",
            ),
            SeedRow(
                42L,
                Long.MIN_VALUE + 1,
                "2a0ab8b640027548 d8188343ec363bb9 13f7954593846020 12891bf907705ff4",
                "27897842c43fc37c afda7d98fc1d6054 64d297b803c186f3",
            ),
        )
        for (row in rows) {
            val stream = seed(row.seed64, row.streamId)
            val label = "seed(${row.seed64}, ${java.lang.Long.toUnsignedString(row.streamId)})"
            assertEquals(row.state, stream.words().joinToString(" ") { hexWord(it) }, "state of $label")
            assertEquals(row.outputs, (0 until 3).joinToString(" ") { hexWord(stream.next()) }, "outputs of $label")
        }
    }

    @Test
    fun seedNeverGivesTheAllZeroState() {
        // The note of prng.md §2: SplitMix64's output function is a bijection, so the four words
        // cannot all be zero. Also: the step is total on the all-zero state.
        for (seed64 in listOf(0L, 1L, -1L, Long.MIN_VALUE, Long.MAX_VALUE)) {
            for (streamId in listOf(0L, 1L, Long.MIN_VALUE, Long.MIN_VALUE + 1)) {
                assertNotEquals(listOf(0L, 0L, 0L, 0L), seed(seed64, streamId).words().toList())
            }
        }
        val zero = Xoshiro256StarStar(0L, 0L, 0L, 0L)
        assertEquals(0L, zero.next(), "next(0, 0, 0, 0)")
        assertEquals(listOf(0L, 0L, 0L, 0L), zero.words().toList())
    }

    // ------------------------------------------------------------------ TC-65 (prng.md §7.2–7.4)

    @Test
    fun tc65Uniform01() {
        val rows = listOf(
            Triple(0L, 0L, listOf("3fe33d8be6d96ebe", "3fe7edc3ef092ac8", "3fba5f849d4933e0", "3fdaa9653c498b4a")),
            Triple(42L, 0L, listOf("3fb5780b2e0c2ec0", "3fd84136619b444e", "3fe5c2ea66473c93", "3fed9715a8e0766c")),
            Triple(7L, 0L, listOf("3fe66b1f5ee9df2e", "3fd1d70f6593d20a", "3feade3a6932a58f", "3fef65270e63d00e")),
        )
        for ((seed64, streamId, expected) in rows) {
            val stream = seed(seed64, streamId)
            val got = (0 until 4).map { hexBits(stream.uniform01()) }
            assertEquals(expected, got, "uniform01 of seed($seed64, $streamId)")
        }
        val decimals = listOf(
            0.6012629994179048,
            0.7477740925472398,
            0.10301998939503632,
            0.4165890778296456,
        )
        val stream = seed(0L, 0L)
        for (value in decimals) assertEquals(value, stream.uniform01())
    }

    private data class BoundedRow(val seed64: Long, val streamId: Long, val n: Long, val expected: List<Long>)

    @Test
    fun tc65Bounded() {
        val rows = listOf(
            BoundedRow(0L, 0L, 6L, listOf(3L, 4L, 0L, 2L, 4L)),
            BoundedRow(42L, 0L, 360L, listOf(30L, 136L, 244L, 332L, 357L)),
            BoundedRow(42L, 0L, 2L, listOf(0L, 0L, 1L, 1L, 1L)),
            BoundedRow(42L, 0L, 100L, listOf(8L, 37L, 68L, 92L, 99L)),
            BoundedRow(1L, 0L, 2147483649L, listOf(1117629131L, 1232882603L, 840371773L)),
        )
        for (row in rows) {
            val stream = seed(row.seed64, row.streamId)
            val got = row.expected.indices.map { stream.bounded(row.n) }
            assertEquals(row.expected, got, "bounded(${row.n}) of seed(${row.seed64}, ${row.streamId})")
        }
    }

    @Test
    fun boundedRejectionAttemptsAndBounds() {
        // §7.3: n = 2^31 + 1 from seed (1, 0) succeeds in attempts 2, 1, 1: the state after each
        // value is the state after that many next() calls.
        val stream = seed(1L, 0L)
        val probe = seed(1L, 0L)
        for ((expected, attempts) in listOf(1117629131L to 2, 1232882603L to 1, 840371773L to 1)) {
            assertEquals(expected, stream.bounded(2147483649L))
            repeat(attempts) { probe.next() }
            assertEquals(probe.words().toList(), stream.words().toList())
        }
        // n = 1: one next call and v = 0
        val one = seed(42L, 0L)
        val oneProbe = seed(42L, 0L)
        assertEquals(0L, one.bounded(1L))
        oneProbe.next()
        assertEquals(oneProbe.words().toList(), one.words().toList())
        assertFailsWith<IllegalArgumentException> { seed(0L, 0L).bounded(0L) }
        assertFailsWith<IllegalArgumentException> { seed(0L, 0L).bounded(0x100000000L) }
    }

    @Test
    fun tc65NormalPair() {
        val rows = listOf(
            Triple(42L, 0L, "bfe73d2feb0fb377" to "bfcb088028693f9c") to 2,
            Triple(0L, 0L, "3fe323a82a4bc9e5" to "3ff76a54f2c0effa") to 2,
            Triple(6L, 0L, "bfee438c5d103e21" to "bfefac155d40a73f") to 12,
        )
        for ((spec, uniformCalls) in rows) {
            val (seed64, streamId, expected) = spec
            val stream = seed(seed64, streamId)
            val (z0, z1) = stream.normalPair()
            assertEquals(expected.first, hexBits(z0), "z0 of seed($seed64, $streamId)")
            assertEquals(expected.second, hexBits(z1), "z1 of seed($seed64, $streamId)")
            // the state advanced by exactly uniformCalls uniform01 draws
            val probe = seed(seed64, streamId)
            repeat(uniformCalls) { probe.uniform01() }
            assertEquals(
                probe.words().toList(),
                stream.words().toList(),
                "uniform01 calls of normalPair on seed($seed64, $streamId)",
            )
        }
        val (z0, z1) = seed(42L, 0L).normalPair()
        assertEquals(-0.7262191382447857, z0)
        assertEquals(-0.21119691823195985, z1)
    }

    @Test
    fun tc65Normal() {
        val stream = seed(42L, 0L)
        assertEquals("bfe73d2feb0fb377", hexBits(stream.normal()))
        val pair = seed(42L, 0L)
        pair.normalPair()
        assertEquals(pair.words().toList(), stream.words().toList(), "the state after the whole pair")
        assertEquals("3fe323a82a4bc9e5", hexBits(seed(0L, 0L).normal()))
    }

    @Test
    fun tc65Exponential() {
        val stream = seed(42L, 0L)
        assertEquals("4015057d0c703c13", hexBits(stream.exponential(1.0 / 60.0)))
        assertEquals(5.255359835005055, seed(42L, 0L).exponential(1.0 / 60.0))
        assertEquals("3fb66c411e559569", hexBits(seed(42L, 0L).exponential(1.0)))
        assertEquals(0.08758933058341757, seed(42L, 0L).exponential(1.0))
    }

    // ------------------------------------------------------------------ TC-66 (prng.md §7.5)

    @Test
    fun tc66LogFixed() {
        val rows = listOf(
            "3ff0000000000000" to "0000000000000000",
            "4000000000000000" to "3fe62e42fefa39ef",
            "3fe0000000000000" to "bfe62e42fefa39ef",
            "4024000000000000" to "40026bb1bbb55516",
            "3ff8000000000000" to "3fd9f323ecbf984c",
            "3ff199999999999a" to "3fb8663f793c46cc",
            "3ff0000000000002" to "3cbffffffffffffe",
            "3feffffffffffffe" to "bcb0000000000001",
            "3ff0000080000000" to "3e9fffff800002ab",
            "4000000080000000" to "3fe62e43fefa35ef",
            "0000000000000001" to "c0874385446d71c3",
            "000012688b70e62b" to "c0864e69394d9508",
            "0010000000000000" to "c086232bdd7abcd2",
            "7e37e43c8800759c" to "4085963447f87fb5",
            "3fd5555555555555" to "bff193ea7aad030b",
            "400921fb54442d18" to "3ff250d048e7a1bd",
            "3fe6666666666666" to "bfd6d3c324e13f50",
            "3feccccccccccccd" to "bfbaf8e8210a415c",
            "3ff6666666666666" to "3fd588c2d913348e",
            "3fd0000000000000" to "bff62e42fefa39ef",
        )
        assertEquals(20, rows.size)
        for ((inputBits, expected) in rows) {
            assertEquals(expected, hexBits(logFixed(doubleFromBits(inputBits))), "logFixed($inputBits)")
        }
    }

    @Test
    fun logFixedSpecialValues() {
        assertEquals(Double.NEGATIVE_INFINITY, logFixed(0.0))
        assertEquals(Double.NEGATIVE_INFINITY, logFixed(-0.0))
        assertTrue(logFixed(-1.0).isNaN())
        assertEquals(Double.POSITIVE_INFINITY, logFixed(Double.POSITIVE_INFINITY))
        assertTrue(logFixed(Double.NaN).isNaN())
        assertEquals("40026bb1bbb55516", hexBits(logFixed(10.0)))
    }

    // ------------------------------------------------------------------ TC-67 (prng.md §7.6)

    @Test
    fun tc67ExpFixed() {
        val rows = listOf(
            "0000000000000000" to "3ff0000000000000",
            "3ff0000000000000" to "4005bf0a8b14576a",
            "bff0000000000000" to "3fd78b56362cef38",
            "3fe0000000000000" to "3ffa61298e1e069c",
            "bfe0000000000000" to "3fe368b2fc6f960a",
            "4000000000000000" to "401d8e64b8d4ddae",
            "4024000000000000" to "40d5829dcf950560",
            "c024000000000000" to "3f07cd79b5647c9a",
            "3fd3333333333333" to "3ff599058c8c1a96",
            "4059000000000000" to "48f3494a9b171bf5",
            "4085e00000000000" to "7f0d945df4f8ec8e",
            "c085e00000000000" to "00d14f2b0fb9307f",
            "4086280000000000" to "7fdd422d2be5dc9b",
            "c086200000000000" to "0017c8ab2288c9ab",
            "c086300000000000" to "00033802fd28b3c3",
            "39b4484bfeebc2a0" to "3ff0000000000000",
            "3fd5555555555555" to "3ff6546db1ba2d13",
            "3fe62e42fefa39ef" to "4000000000000000",
            "400921fb54442d18" to "403724046eb09339",
            "c00921fb54442d18" to "3fa620227b598efa",
        )
        assertEquals(20, rows.size)
        for ((inputBits, expected) in rows) {
            assertEquals(expected, hexBits(expFixed(doubleFromBits(inputBits))), "expFixed($inputBits)")
        }
    }

    @Test
    fun expFixedSpecialValues() {
        assertEquals(Double.POSITIVE_INFINITY, expFixed(Double.POSITIVE_INFINITY))
        assertEquals(0.0, expFixed(Double.NEGATIVE_INFINITY))
        assertTrue(expFixed(Double.NaN).isNaN())
        assertEquals(Double.POSITIVE_INFINITY, expFixed(1000.0))
        assertEquals(0.0, expFixed(-1000.0))
        assertEquals(1.0, expFixed(1e-30))
    }

    @Test
    fun tc67Exp10() {
        val rows = listOf(
            "3ff0000000000000" to "4024000000000001",
            "3fe0000000000000" to "40094c583ada5b54",
            "bfe0000000000000" to "3fd43d136248490e",
            "4001eb851eb851ec" to "4065b8f6705c80de",
        )
        assertEquals("4001eb851eb851ec", hexBits(2.24))
        for ((inputBits, expected) in rows) {
            assertEquals(expected, hexBits(exp10(doubleFromBits(inputBits))), "exp10($inputBits)")
        }
    }

    // ------------------------------------------------------------------ cross-language test

    /**
     * The Kotlin and the Python implementation agree bit for bit: for each of several streams
     * (mobility streams 0, 1, 2 and reach streams 2^63, 2^63 + 1, with positive and negative
     * seeds) 10 000 values of each draw function are drawn in both languages and compared by
     * their 64-bit patterns (doubles) or as integers (bounded).
     */
    @Test
    fun crossLanguageDrawsAgreeBitForBit() {
        val count = 10_000
        val streams = listOf(
            0L to 0L,
            42L to 0L,
            42L to 1L,
            -7L to 3L,
            42L to Long.MIN_VALUE,
            12345L to Long.MIN_VALUE + 1,
        )
        var compared = 0
        for ((seed64, streamId) in streams) {
            val label = "seed($seed64, ${java.lang.Long.toUnsignedString(streamId)})"
            // uniform01
            val uniformPython = pythonDump(seed64, streamId, "uniform01", count)
            assertEquals(count, uniformPython.size, "uniform01 lines of $label")
            val uniformStream = seed(seed64, streamId)
            for (i in 0 until count) {
                assertEquals(uniformPython[i], hexBits(uniformStream.uniform01()), "uniform01[$i] of $label")
            }
            compared += count
            // normal
            val normalPython = pythonDump(seed64, streamId, "normal", count)
            assertEquals(count, normalPython.size, "normal lines of $label")
            val normalStream = seed(seed64, streamId)
            for (i in 0 until count) {
                assertEquals(normalPython[i], hexBits(normalStream.normal()), "normal[$i] of $label")
            }
            compared += count
            // normalPair: 2 * count values
            val pairPython = pythonDump(seed64, streamId, "normal_pair", count)
            assertEquals(2 * count, pairPython.size, "normal_pair lines of $label")
            val pairStream = seed(seed64, streamId)
            for (i in 0 until count) {
                val (z0, z1) = pairStream.normalPair()
                assertEquals(pairPython[2 * i], hexBits(z0), "normal_pair[$i].z0 of $label")
                assertEquals(pairPython[2 * i + 1], hexBits(z1), "normal_pair[$i].z1 of $label")
            }
            compared += 2 * count
            // exponential
            for (rate in listOf(1.0 / 60.0, 1.0)) {
                val expPython = pythonDump(seed64, streamId, "exponential", count, "%016x".format(rate.toRawBits()))
                assertEquals(count, expPython.size, "exponential lines of $label rate $rate")
                val expStream = seed(seed64, streamId)
                for (i in 0 until count) {
                    assertEquals(expPython[i], hexBits(expStream.exponential(rate)), "exponential[$i] of $label")
                }
                compared += count
            }
            // bounded, for n = 6, 360, 100, 2^31 + 1 and 2^32 - 1
            for (n in listOf(6L, 360L, 100L, 2147483649L, 4294967295L)) {
                val boundedPython = pythonDump(seed64, streamId, "bounded", count, n.toString())
                assertEquals(count, boundedPython.size, "bounded($n) lines of $label")
                val boundedStream = seed(seed64, streamId)
                for (i in 0 until count) {
                    assertEquals(boundedPython[i], boundedStream.bounded(n).toString(), "bounded($n)[$i] of $label")
                }
                compared += count
            }
        }
        println("cross-language: $compared values compared bit for bit across ${streams.size} streams")
    }

    private fun pythonDump(
        seed64: Long,
        streamId: Long,
        function: String,
        count: Int,
        arg: String? = null,
    ): List<String> {
        val command = mutableListOf(
            "python3",
            "tools/prng.py",
            "dump",
            seed64.toString(),
            java.lang.Long.toUnsignedString(streamId),
            function,
            count.toString(),
        )
        if (arg != null) command.add(arg)
        val process = ProcessBuilder(command).redirectErrorStream(false).start()
        val out = process.inputStream.bufferedReader().use { it.readLines() }
        val err = process.errorStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        assertEquals(0, exit, "python3 tools/prng.py dump $seed64 $streamId $function $count $arg: $err")
        return out
    }
}
