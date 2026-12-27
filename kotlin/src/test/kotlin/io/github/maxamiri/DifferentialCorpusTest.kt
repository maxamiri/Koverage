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
import kotlin.test.assertTrue

/**
 * The differential corpus in the build (`spec/conformance.md` §4).
 *
 * The JUnit twin of `diffharness/run.py`: the Kotlin core, through the CLI object [CoreCli] in
 * process, is run on every committed case of the agreement corpus (`diffharness/corpus.tsv`,
 * written by `diffharness/make_corpus.py` from `corpus.json`) and its two output files are
 * compared byte for byte with the committed expected files in `diffharness/expected/`
 * (`<name>.series.csv`, `<name>.summary.csv`); a case that must fail is compared by exit code
 * and error code. Class D (maximum sizes) is generated on demand and is not committed,
 * so it is not part of this test; the full run with the second engine is
 * `./gradlew --no-daemon diffHarness` and `python3 diffharness/run.py --rattle ...`.
 *
 * The committed corpus is the fast subset: class A–C, E, F, G and R; class R is the 50
 * uniform random traces and `B-radius-gt-min-wl` is the `r > min(W, L)` case,
 * whose expected files come from `brute.py` (`diffharness/emit_expected.py`).
 */
class DifferentialCorpusTest {
    private val harness: Path = Paths.get("diffharness")
    private val expected: Path = harness.resolve("expected")

    /** One line of `diffharness/corpus.tsv`. */
    private data class Case(
        val name: String,
        val cls: String,
        val trace: String,
        val area: String,
        val range: String,
        val radius: String,
        val history: String,
        val expect: String,
    )

    private fun cases(): List<Case> {
        val manifest = harness.resolve("corpus.tsv")
        assertTrue(Files.isRegularFile(manifest), "diffharness/corpus.tsv is missing")
        return Files.readAllLines(manifest, StandardCharsets.US_ASCII)
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line ->
                val f = line.split("\t")
                assertEquals(8, f.size, "a corpus.tsv line has 8 fields: $line")
                Case(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7])
            }
    }

    private class Outcome(val exit: Int, val stderr: String)

    private fun run(case: Case, outPrefix: Path): Outcome {
        val args = ArrayList<String>()
        args += listOf(
            "--trace",
            harness.resolve(case.trace).toString(),
            "--area",
            case.area,
            "--range",
            case.range,
        )
        if (case.radius.isNotEmpty()) args += listOf("--radius-m", case.radius)
        args += listOf("--history", case.history, "--out", outPrefix.toString())
        val buffer = ByteArrayOutputStream()
        val exit = CoreCli.run(args.toTypedArray(), PrintStream(buffer, true, "UTF-8"))
        return Outcome(exit, buffer.toString("UTF-8"))
    }

    private fun withTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("koverage-corpus-")
        try {
            block(dir)
        } finally {
            Files.walk(dir).use { stream ->
                stream.sorted(java.util.Collections.reverseOrder<Path>()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    @Test
    fun everyCommittedCaseMatchesItsExpectedOutput() {
        var run = 0
        var skipped = 0
        val perClass = LinkedHashMap<String, Int>()
        withTempDir { dir ->
            for ((index, case) in cases().withIndex()) {
                val trace = harness.resolve(case.trace)
                if (case.cls == "D") {
                    // class D is generated on demand (`make_corpus.py --with-d`) and its expected
                    // outputs are hashes only (`expected/index.tsv`): it is not part of this test
                    // even when the traces are on disk (diffharness/run.py --class D runs it)
                    skipped += 1
                    continue
                }
                if (!Files.isRegularFile(trace)) {
                    // optional cases of class A' whose input pool is not in the repository
                    skipped += 1
                    continue
                }
                run += 1
                perClass[case.cls] = (perClass[case.cls] ?: 0) + 1
                val out = dir.resolve("out$index")
                val outcome = run(case, out)
                if (case.expect == "ok") {
                    assertEquals(0, outcome.exit, "${case.name}: exit code (stderr: ${outcome.stderr})")
                    val dir = if (case.cls == "G") harness.resolve("golden") else expected
                    val series = dir.resolve(case.name + ".series.csv")
                    val summary = dir.resolve(case.name + ".summary.csv")
                    assertTrue(Files.isRegularFile(series), "${case.name}: expected series file")
                    assertTrue(Files.isRegularFile(summary), "${case.name}: expected summary file")
                    assertTrue(
                        Files.readAllBytes(series).contentEquals(
                            Files.readAllBytes(Path.of("$out.series.csv")),
                        ),
                        "${case.name}: series bytes",
                    )
                    assertTrue(
                        Files.readAllBytes(summary).contentEquals(
                            Files.readAllBytes(Path.of("$out.summary.csv")),
                        ),
                        "${case.name}: summary bytes",
                    )
                } else {
                    val parts = case.expect.split(":")
                    assertEquals("error", parts[0], "${case.name}: expect")
                    assertEquals(parts[1].toInt(), outcome.exit, "${case.name}: exit code")
                    assertTrue(
                        Regex("\\b" + parts[2] + "\\b").containsMatchIn(outcome.stderr),
                        "${case.name}: expected error code ${parts[2]}, was '${outcome.stderr.trim()}'",
                    )
                    assertTrue(!Files.exists(Path.of("$out.series.csv")), "${case.name}: no output file")
                    assertTrue(!Files.exists(Path.of("$out.summary.csv")), "${case.name}: no output file")
                }
            }
        }
        // H4 (corpus completeness): every class of the manifest is present in the run.
        for (cls in listOf("A", "A2", "A3", "B", "C", "E", "F", "G", "R")) {
            assertTrue((perClass[cls] ?: 0) > 0, "class $cls is missing from the corpus run")
        }
        assertEquals(184, run, "committed cases run (classes A–C, E, F, G, R less the 3 optional A' cases)")
        assertEquals(7, skipped, "skipped: 3 optional A' cases (pool) and the 4 generated class D cases")
    }

    @Test
    fun theGoldenFilesAreTheBytesOfTheSpecification() {
        // conformance.md §2: the 218-byte golden trace and its six output files.
        val trace = harness.resolve("golden/trace.kvt")
        assertEquals(
            "508412c019fc9c5af646842c7e18f47bad046f892e505324265979808282f4d9",
            KvTrace.sha256Hex(Files.readAllBytes(trace)),
            "golden trace sha256 (TC-1)",
        )
        val goldens = mapOf(
            "G-golden-k-1" to listOf(
                "fb7e5453626c9427f4f8eb49b45d96d72caabf0f0e45f364b1cae60ca2b757ee",
                "82f56b2a55bcf53a42905995f3c504259e022a1f90d55553b0fe508c0e8d2d1f",
            ),
            "G-golden-k1" to listOf(
                "ca7b2280a6087b9ff9f23ca7f4e1f3a9a8bf71299996018475d71e06aed0b0a3",
                "5b171e0d6e2ee7c7d2244087ac0a2f0da8be76d44686fe411d822301051f22de",
            ),
            "G-golden-k2" to listOf(
                "e4df362925a824f2a91260864def51fa775260b3ea01e64ccc39c1962081dbb3",
                "83ffa67ae7e0eadc948963188d117126f1ec5418c070b68bb8b0efb74d032786",
            ),
        )
        for ((name, hashes) in goldens) {
            for (kind in 0..1) {
                val file = if (kind == 0) "$name.series.csv" else "$name.summary.csv"
                val path = harness.resolve("golden/$file")
                assertTrue(Files.isRegularFile(path), "golden/$file is missing")
                assertEquals(
                    hashes[kind],
                    KvTrace.sha256Hex(Files.readAllBytes(path)),
                    "golden/$file sha256",
                )
            }
        }
        val reach = Paths.get("kotlin/src/test/resources/formats/golden-reach.kvt")
        assertEquals(
            "f19bb2ff7347e12ad068ce834c76183990acc3db86d1e533dda298453eb1f8f3",
            KvTrace.sha256Hex(Files.readAllBytes(reach)),
            "kvtrace 2 example sha256 (conformance.md §2.1)",
        )
    }
}
