// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.PrintStream
import java.io.UncheckedIOException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Comparator
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt
import kotlin.system.exitProcess

/**
 * A driver error of `experiment-driver.md`: `D01` (the command line, REQ-D-1), `D02` (the
 * configuration file, REQ-D-3) or `D03` (resume and existing files, REQ-D-13). It is reported as
 * exactly one stderr line `driver: D<nn>: <detail>` and exit code 2 (REQ-D-2).
 */
class DriverException(val code: String, val detail: String) : Exception(detail)

/**
 * The experiment driver of `experiment-driver.md`: for every configuration of the
 * configuration file and every run `i = 0 … R−1` it generates the trace, applies the reach layer
 * for a sampled range model, runs the engine, and aggregates the per-run coverage into the mean,
 * the sample SD and a 95 % confidence interval, written to `<prefix>.results.csv` and
 * `<prefix>.runs.csv` (REQ-D-1…REQ-D-15).
 *
 * Command line (REQ-D-1): `--config <path>`, `--out <prefix>`, `--runs <R>` (required),
 * `--seed-stride <d>` (default 10), `--resume` and `--jobs <n>` (default 1).
 */
fun main(args: Array<String>) {
    exitProcess(ExperimentDriverCli.run(args, System.err))
}

/** The command line of the driver (REQ-D-1, REQ-D-2). */
internal object ExperimentDriverCli {
    /** The default `--seed-stride` of REQ-D-1. */
    const val DEFAULT_SEED_STRIDE: Long = 10L

    /** A canonical decimal integer (no sign, no leading zero). */
    private val CANONICAL = Regex("0|[1-9][0-9]*")

    /**
     * Runs the driver on [args]. [err] receives the one line of a driver error; stdout is not
     * used. Returns 0 when every configuration is `ok`, 1 when one is `error` and 2 on `D01`–`D03`.
     */
    fun run(args: Array<String>, err: PrintStream): Int = run(args, err, null)

    /**
     * The driver on [args]; see [run]. [afterConfig] is a test seam: it is called with the
     * configuration index after that configuration's rows have been written to the `.part`
     * files (it may throw to stop the driver as an interrupted run would).
     */
    internal fun run(args: Array<String>, err: PrintStream, afterConfig: ((Int) -> Unit)?): Int {
        return try {
            val options = parseOptions(args)
            val configFile = ConfigFile.read(options.config)
            DriverRun(options, configFile, afterConfig).run()
        } catch (e: DriverException) {
            err.println("driver: ${e.code}: ${e.detail}")
            2
        } catch (e: IOException) {
            // A failure of the environment is outside the error codes of experiment-driver.md.
            err.println("driver: D03: ${e.javaClass.simpleName}: ${e.message}")
            2
        }
    }

    /**
     * Parses [args] (REQ-D-1): the six options, each at most once, in any order. A missing
     * required option, a duplicated or unknown option, a missing value, a value that is not a
     * canonical decimal integer or an integer out of its range is `D01`.
     */
    private fun parseOptions(args: Array<String>): DriverOptions {
        var config: String? = null
        var out: String? = null
        var runs: String? = null
        var stride: String? = null
        var resume = false
        var jobs: String? = null
        var i = 0
        while (i < args.size) {
            val option = args[i]
            when (option) {
                "--resume" -> {
                    if (resume) throw DriverException("D01", "option --resume given twice")
                    resume = true
                    i += 1
                }
                "--config", "--out", "--runs", "--seed-stride", "--jobs" -> {
                    if (i + 1 >= args.size) throw DriverException("D01", "missing value for $option")
                    val value = args[i + 1]
                    when (option) {
                        "--config" -> {
                            if (config != null) throw DriverException("D01", "option --config given twice")
                            config = value
                        }
                        "--out" -> {
                            if (out != null) throw DriverException("D01", "option --out given twice")
                            out = value
                        }
                        "--runs" -> {
                            if (runs != null) throw DriverException("D01", "option --runs given twice")
                            runs = value
                        }
                        "--seed-stride" -> {
                            if (stride != null) throw DriverException("D01", "option --seed-stride given twice")
                            stride = value
                        }
                        "--jobs" -> {
                            if (jobs != null) throw DriverException("D01", "option --jobs given twice")
                            jobs = value
                        }
                    }
                    i += 2
                }
                else -> throw DriverException("D01", "unknown option '$option'")
            }
        }
        if (config == null) throw DriverException("D01", "missing --config")
        if (out == null) throw DriverException("D01", "missing --out")
        if (runs == null) throw DriverException("D01", "missing --runs")
        val r = canonicalLong(runs)
        if (r == null || r < 2L) throw DriverException("D01", "--runs must be an integer >= 2, was '$runs'")
        if (r > Int.MAX_VALUE) throw DriverException("D01", "--runs $runs is too large for this implementation")
        val d = if (stride == null) DEFAULT_SEED_STRIDE else canonicalLong(stride)
        if (d == null || d < 1L) {
            throw DriverException("D01", "--seed-stride must be an integer >= 1, was '$stride'")
        }
        val n = if (jobs == null) 1 else canonicalLong(jobs)
        if (n == null || n < 1L) throw DriverException("D01", "--jobs must be an integer >= 1, was '$jobs'")
        if (n > Int.MAX_VALUE) throw DriverException("D01", "--jobs $jobs is too large for this implementation")
        return DriverOptions(config, out, r.toInt(), d, resume, n.toInt())
    }

    /** [raw] as a `Long` if it is a canonical decimal integer, else null. */
    private fun canonicalLong(raw: String): Long? = if (CANONICAL.matches(raw)) raw.toLongOrNull() else null
}

/**
 * The options of the driver (REQ-D-1): each at most once, in any order.
 *
 * @property config the `--config` path; @property out the `--out` prefix; @property runs `R >= 2`;
 * @property seedStride `d >= 1` (default 10); @property resume `--resume`; @property jobs `n >= 1`.
 */
internal class DriverOptions(
    val config: String,
    val out: String,
    val runs: Int,
    val seedStride: Long,
    val resume: Boolean,
    val jobs: Int,
)

/** One non-blank, non-comment line of the configuration file (REQ-D-3). */
internal class ConfigRow(
    /** The 0-based configuration index (the count of non-blank, non-comment lines). */
    val index: Int,
    /** Fields 1–13 (13 entries; `modelParams` is empty when the line has 12 fields). */
    val fields: List<String>,
    val mobility: String,
    val rangeModel: String,
    val rangeParams: String,
    val startSeed: Long,
) {
    /** `areaX x areaY` as the engine's `--area` expects it. */
    val area: String
        get() = "${fields[1]}x${fields[2]}"

    /** Field 5, the `--radius-m` of the `disk` model. */
    val radius: String
        get() = fields[4]

    /** Field 11, the engine's `--history`. */
    val history: String
        get() = fields[10]

    /**
     * The generator line of the run with seed [seed]: fields 1–13 with field 10 replaced by the
     * run's seed (REQ-D-4, REQ-D-5).
     */
    fun generatorLine(seed: Long): String =
        fields.withIndex().joinToString(",") { (i, value) -> if (i == 9) seed.toString() else value }
}

/** The configuration file of REQ-D-3: the SHA-256 of its bytes and its validated rows. */
internal class ConfigFile(val sha256: String, val rows: List<ConfigRow>) {
    companion object {
        /**
         * The seven generator mobilities of `trace-format.md` REQ-T-4 (REQ-D-3 item 3). The converter names (`bonnmotion`, `one`, `real`) are not driver mobilities:
         * the driver takes no input movement file, so such a line is `D02` at validation and a
         * converted trace is run with the `core` CLI directly.
         */
        private val MOBILITIES = setOf(
            "RandomWaypoint",
            "RandomDirection",
            "Enterprise",
            "GaussMarkov",
            "Boundless",
            "SmoothRandom",
            "IKTM",
        )

        /** The range model names of `range-models.md` REQ-R-1 (REQ-D-3 field 14). */
        private val RANGE_MODELS = setOf("disk", "QuasiUnitDisk", "LogDistance", "Fading", "Industrial24")

        /** A canonical non-negative decimal integer (trace-format.md REQ-T-7). */
        private val CANONICAL = Regex("0|[1-9][0-9]*")

        /** A canonical decimal integer with an optional leading `-` (for `seed` and `history`). */
        private val CANONICAL_SIGNED = Regex("0|-?[1-9][0-9]*")

        /** A decimal number (`minSpeed`, `maxSpeed`): digits with an optional fraction or exponent. */
        private val DECIMAL = Regex("-?[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

        /** `2^63 − 1`, the largest `seed_i` of REQ-D-4. */
        private val SEED_MAX: BigInteger = BigInteger.ONE.shiftLeft(63).subtract(BigInteger.ONE)

        /** `−2^63`, the smallest `seed_i` of REQ-D-4. */
        private val SEED_MIN: BigInteger = BigInteger.ONE.shiftLeft(63).negate()

        /** Reads and validates [pathText] (REQ-D-3); a violation is `D02`. */
        fun read(pathText: String): ConfigFile {
            val path = try {
                Path.of(pathText)
            } catch (e: InvalidPathException) {
                throw DriverException("D02", "bad configuration file path '$pathText'")
            }
            val bytes = try {
                Files.readAllBytes(path)
            } catch (e: IOException) {
                throw DriverException("D02", "cannot read the configuration file '$pathText': ${e.message}")
            }
            val text = decodeUtf8(bytes)
                ?: throw DriverException("D02", "the configuration file is not UTF-8 text")
            if (text.contains('\r')) {
                throw DriverException("D02", "the configuration file must have LF line ends")
            }
            val rows = ArrayList<ConfigRow>()
            for ((lineIndex, raw) in text.split("\n").withIndex()) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                rows.add(row(rows.size, lineIndex + 1, trimmed))
            }
            return ConfigFile(KvTrace.sha256Hex(bytes), rows)
        }

        /** Decodes strict UTF-8, or null when [bytes] is not UTF-8 text. */
        private fun decodeUtf8(bytes: ByteArray): String? = try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            null
        }

        /** Validates one configuration line (REQ-D-3); [line] is its 1-based line number. */
        private fun row(index: Int, line: Int, text: String): ConfigRow {
            val f = text.split(',').map { it.trim() }
            if (f.size < 12 || f.size > 15) {
                throw DriverException(
                    "D02",
                    "line $line: a configuration has 12 to 15 comma-separated fields, was ${f.size}",
                )
            }
            canonical("carCount", f[0], line)
            canonical("areaX", f[1], line)
            canonical("areaY", f[2], line)
            canonical("duration", f[3], line)
            canonical("waitTime", f[8], line)
            canonicalSigned("seed", f[9], line)
            canonicalSigned("history", f[10], line)

            val radius = if (CANONICAL.matches(f[4])) f[4].toLongOrNull() else null
            if (radius == null || radius > DiskRange.MAX_RADIUS_M) {
                throw DriverException(
                    "D02",
                    "line $line: radius must be a canonical decimal integer in 0.." +
                        "${DiskRange.MAX_RADIUS_M}, was '${f[4]}'",
                )
            }
            decimal("minSpeed", f[6], line)
            decimal("maxSpeed", f[7], line)
            if (f[5] !in MOBILITIES) {
                throw DriverException("D02", "line $line: unknown mobility '${f[5]}'")
            }
            if (f[11].isNotEmpty()) {
                throw DriverException("D02", "line $line: logFile must be empty, was '${f[11]}'")
            }
            val fields = if (f.size >= 13) f.subList(0, 13).toList() else f + ""
            val rangeModel = if (f.size >= 14) f[13] else "disk"
            if (rangeModel !in RANGE_MODELS) {
                throw DriverException("D02", "line $line: unknown rangeModel '$rangeModel'")
            }
            val rangeParams = if (f.size >= 15) f[14] else ""
            if (rangeModel == "disk" && rangeParams.isNotEmpty()) {
                throw DriverException("D02", "line $line: rangeParams must be empty for the disk model")
            }
            if (!KvTrace.paramsValid(rangeParams)) {
                throw DriverException("D02", "line $line: rangeParams '$rangeParams' is not a params string")
            }
            val seed = BigInteger(f[9])
            if (seed < SEED_MIN || seed > SEED_MAX) {
                throw DriverException("D02", "line $line: seed ${f[9]} is outside the 64-bit signed range")
            }
            return ConfigRow(index, fields, f[5], rangeModel, rangeParams, seed.toLong())
        }

        /** A canonical non-negative decimal integer (REQ-D-3 item 2). */
        private fun canonical(name: String, raw: String, line: Int) {
            if (!CANONICAL.matches(raw)) {
                throw DriverException("D02", "line $line: $name must be a canonical decimal integer, was '$raw'")
            }
        }

        /** A canonical decimal integer with an optional leading `-` (REQ-D-3 item 2). */
        private fun canonicalSigned(name: String, raw: String, line: Int) {
            if (!CANONICAL_SIGNED.matches(raw)) {
                throw DriverException("D02", "line $line: $name must be a canonical decimal integer, was '$raw'")
            }
        }

        /** A decimal number (REQ-D-3 item 2): finite. */
        private fun decimal(name: String, raw: String, line: Int) {
            val value = if (DECIMAL.matches(raw)) raw.toDoubleOrNull() else null
            if (value == null || !value.isFinite()) {
                throw DriverException("D02", "line $line: $name must be a decimal number, was '$raw'")
            }
        }
    }
}

/** The statistics of REQ-D-6 and the six-decimal formatting of REQ-D-7. */
internal object DriverStatistics {
    /** The per-run value `y_i = percent_num_i / percent_den_i` (one binary64 division). */
    fun coverage(percentNum: Long, percentDen: Long): Double =
        percentNum.toDouble() / percentDen.toDouble()

    /**
     * The mean, sample SD, half-width, confidence interval, minimum and maximum of REQ-D-6, in
     * the order written there: the sums are accumulated left to right, `sd` uses the denominator
     * `R − 1`, and `h = 1.96 · sd / sqrt(R)` with the binary64 literal `1.96`.
     */
    fun aggregate(values: DoubleArray): Aggregate {
        val r = values.size
        require(r >= 2) { "the confidence interval needs R >= 2, was $r" }
        var sum = 0.0
        for (i in 0 until r) sum += values[i]
        val mean = sum / r
        var ss = 0.0
        for (i in 0 until r) {
            val d = values[i] - mean
            ss += d * d
        }
        val sd = sqrt(ss / (r - 1).toDouble())
        val half = 1.96 * sd / sqrt(r.toDouble())
        var min = values[0]
        var max = values[0]
        for (i in 1 until r) {
            if (values[i] < min) min = values[i]
            if (values[i] > max) max = values[i]
        }
        return Aggregate(mean, sd, half, mean - half, mean + half, min, max)
    }

    /**
     * REQ-D-7: the exact binary64 value rounded to six digits after the decimal point,
     * round-half-to-even, without an exponent and with a leading `0` before the point.
     */
    fun sixDecimals(value: Double): String =
        BigDecimal(value).setScale(6, RoundingMode.HALF_EVEN).toPlainString()
}

/** The seven aggregate columns of REQ-D-6. */
internal class Aggregate(
    val mean: Double,
    val sd: Double,
    val halfWidth: Double,
    val ciLow: Double,
    val ciHigh: Double,
    val min: Double,
    val max: Double,
)

/**
 * One driver invocation (REQ-D-1…REQ-D-15): the plan, the two result files, the workers, resume
 * and the exit code of REQ-D-2.
 */
internal class DriverRun(
    private val options: DriverOptions,
    private val configFile: ConfigFile,
    private val afterConfig: ((Int) -> Unit)?,
) {
    private val configs: List<ConfigRow> = configFile.rows
    private val runs: Int = options.runs
    private val stride: Long = options.seedStride
    private val resultsFinal: Path = Path.of(options.out + ".results.csv")
    private val runsFinal: Path = Path.of(options.out + ".runs.csv")
    private val resultsPart: Path = Path.of(options.out + ".results.csv.part")
    private val runsPart: Path = Path.of(options.out + ".runs.csv.part")

    private var planSha: String = ""

    /** The REQ-D-9 line 1 and the REQ-D-10 line 1 (REQ-D-8: `plan_sha256`). */
    private val resultsHead: String
        get() = "# koverage-driver-results v1 spec=$SPEC_VERSION codeVersion=${KoverageVersion.CODE_VERSION} " +
            "plan_sha256=$planSha"

    private val runsHead: String
        get() = "# koverage-driver-runs v1 spec=$SPEC_VERSION codeVersion=${KoverageVersion.CODE_VERSION} " +
            "plan_sha256=$planSha"

    /** Runs the driver; returns the exit code of REQ-D-2 (0 all `ok`, 1 any `error`). */
    fun run(): Int {
        checkSeedRanges()
        val plan = "koverage-driver-plan v1\nruns=$runs\nseedStride=$stride\n" +
            "configs_sha256=${configFile.sha256}\n"
        planSha = KvTrace.sha256Hex(plan.toByteArray(StandardCharsets.US_ASCII))

        var start = 0
        var anyError = false
        var append = false
        if (options.resume) {
            if (Files.exists(resultsFinal) || Files.exists(runsFinal)) {
                throw DriverException("D03", "the plan is already complete: ${resultsFinal.fileName} exists")
            }
            val hasResults = Files.exists(resultsPart)
            val hasRuns = Files.exists(runsPart)
            if (!hasResults && !hasRuns) {
                start = 0
            } else if (!hasResults || !hasRuns) {
                throw DriverException("D03", "only one of the two .part files exists; resume needs both")
            } else {
                val state = ResumeState.read(resultsPart, runsPart, planSha, resultsHead, runsHead, runs, configs.size)
                start = state.configsDone
                anyError = state.anyError
                append = true
            }
        } else {
            for (p in listOf(resultsFinal, runsFinal, resultsPart, runsPart)) {
                if (Files.exists(p)) {
                    throw DriverException("D03", "${p.fileName} exists; use --resume to continue")
                }
            }
        }

        val work = Files.createTempDirectory("koverage-driver-")
        val resultsOut = openWriter(resultsPart, append, resultsHead + "\n" + RESULTS_COLUMNS + "\n")
        val runsOut = openWriter(runsPart, append, runsHead + "\n" + RUNS_COLUMNS + "\n")
        val executor = Executors.newFixedThreadPool(options.jobs)
        try {
            val futures = (start until configs.size).map { idx ->
                executor.submit(Callable { runConfig(configs[idx], work) })
            }
            for (idx in start until configs.size) {
                val outcome = try {
                    futures[idx - start].get()
                } catch (e: ExecutionException) {
                    throw IllegalStateException("a driver worker failed: ${e.cause?.message ?: e.message}", e.cause)
                }
                resultsOut.write(outcome.summaryRow + "\n")
                resultsOut.flush()
                for (row in outcome.runRows) runsOut.write(row + "\n")
                runsOut.flush()
                if (outcome.status != "ok") anyError = true
                afterConfig?.invoke(idx)
            }
        } finally {
            try {
                resultsOut.close()
            } finally {
                runsOut.close()
            }
            executor.shutdownNow()
            try {
                executor.awaitTermination(30, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            deleteTree(work)
        }
        Files.move(resultsPart, resultsFinal, StandardCopyOption.REPLACE_EXISTING)
        Files.move(runsPart, runsFinal, StandardCopyOption.REPLACE_EXISTING)
        return if (anyError) 1 else 0
    }

    /** Opens a `.part` file: fresh with its two header lines, or appended at its end. */
    private fun openWriter(path: Path, append: Boolean, head: String): AppendableWriter {
        if (!append) {
            Files.writeString(
                path,
                head,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            )
        }
        return AppendableWriter(path)
    }

    /** REQ-D-4: every `seed_i = startSeed + seedStride·i` is in `−2^63 … 2^63 − 1`, else `D02`. */
    private fun checkSeedRanges() {
        val step = BigInteger.valueOf(stride)
        val last = BigInteger.valueOf((runs - 1).toLong())
        for (c in configs) {
            val start = BigInteger.valueOf(c.startSeed)
            val end = start.add(step.multiply(last))
            if (start < SEED_MIN || end > SEED_MAX) {
                throw DriverException(
                    "D02",
                    "configuration ${c.index}: seed_i leaves the 64-bit signed range " +
                        "(${c.startSeed} + $stride·${runs - 1})",
                )
            }
        }
    }

    /** One configuration: its runs in runIndex order, stopping at the first failed run (REQ-D-12). */
    private fun runConfig(config: ConfigRow, work: Path): ConfigOutcome {
        val runRows = ArrayList<String>(runs)
        val values = ArrayList<Double>(runs)
        var generator = config.mobility
        var generatorVersion = ""
        var rng = ""
        var status = "ok"
        var message = ""
        for (i in 0 until runs) {
            val seedI = config.startSeed + stride * i
            val outcome = runOne(config, i, seedI, work)
            outcome.head?.let {
                generator = it.generator.ifEmpty { generator }
                generatorVersion = it.generatorVersion
                rng = it.rng
            }
            if (outcome.error != null) {
                status = "error"
                message = outcome.error
                runRows.add(
                    listOf(
                        SPEC_VERSION, KoverageVersion.CODE_VERSION, config.index.toString(), i.toString(),
                        seedI.toString(), generator, generatorVersion, rng, config.rangeModel, "", "", "", "",
                        "error", message,
                    ).joinToString(","),
                )
                break
            }
            values.add(outcome.coverage)
            runRows.add(
                listOf(
                    SPEC_VERSION, KoverageVersion.CODE_VERSION, config.index.toString(), i.toString(),
                    seedI.toString(), generator, generatorVersion, rng, config.rangeModel,
                    outcome.traceSha256, outcome.percentNum.toString(), outcome.percentDen.toString(),
                    DriverStatistics.sixDecimals(outcome.coverage), "ok", "",
                ).joinToString(","),
            )
        }
        val aggregates = if (status == "ok") DriverStatistics.aggregate(values.toDoubleArray()) else null
        val row = formatSummary(config, generator, generatorVersion, rng, status, message, aggregates)
        return ConfigOutcome(config.index, row, runRows, status)
    }

    /** The summary row of REQ-D-9 for one configuration. */
    private fun formatSummary(
        config: ConfigRow,
        generator: String,
        generatorVersion: String,
        rng: String,
        status: String,
        message: String,
        aggregates: Aggregate?,
    ): String {
        val f = config.fields
        val cells = ArrayList<String>(31)
        cells.add(SPEC_VERSION)
        cells.add(KoverageVersion.CODE_VERSION)
        cells.add(config.index.toString())
        cells.add(generator)
        cells.add(generatorVersion)
        cells.add(rng)
        cells.add(config.rangeModel)
        cells.add(config.rangeParams)
        cells.add(f[0])
        cells.add(f[1])
        cells.add(f[2])
        cells.add(f[3])
        cells.add(f[4])
        cells.add(f[10])
        cells.add(f[6])
        cells.add(f[7])
        cells.add(f[8])
        cells.add(f[12])
        cells.add(f[9])
        cells.add(stride.toString())
        cells.add(runs.toString())
        if (aggregates == null) {
            repeat(7) { cells.add("") }
        } else {
            cells.add(DriverStatistics.sixDecimals(aggregates.mean))
            cells.add(DriverStatistics.sixDecimals(aggregates.sd))
            cells.add(DriverStatistics.sixDecimals(aggregates.halfWidth))
            cells.add(DriverStatistics.sixDecimals(aggregates.ciLow))
            cells.add(DriverStatistics.sixDecimals(aggregates.ciHigh))
            cells.add(DriverStatistics.sixDecimals(aggregates.min))
            cells.add(DriverStatistics.sixDecimals(aggregates.max))
        }
        cells.add(status)
        cells.add(message)
        return cells.joinToString(",")
    }

    /** One run (REQ-D-5): generator, reach layer, engine, the summary file; traces are deleted. */
    private fun runOne(config: ConfigRow, i: Int, seed: Long, work: Path): RunOutcome {
        val line = config.generatorLine(seed)
        val trace = work.resolve("c${config.index}-r$i.kvt")
        val reached = work.resolve("c${config.index}-r$i.r2.kvt")
        val outPrefix = work.resolve("c${config.index}-r$i.out")
        var head: TraceHead? = null
        try {
            val gen = generate(config, line, trace)
            if (gen.code != 0) return RunOutcome(error = cleanError(gen.stderr))
            head = readTraceHead(trace)
            val engineTrace = if (config.rangeModel == "disk") {
                trace
            } else {
                try {
                    ReachLayer.apply(trace, reached, config.rangeModel, config.rangeParams, seed)
                } catch (e: Exception) {
                    return RunOutcome(error = cleanError(e.message ?: ""), head = head)
                }
                reached
            }
            val args = ArrayList<String>()
            args.addAll(listOf("--trace", engineTrace.toString(), "--area", config.area, "--history", config.history))
            if (config.rangeModel == "disk") {
                args.addAll(listOf("--range", "disk", "--radius-m", config.radius))
            } else {
                args.addAll(listOf("--range", "reach"))
            }
            args.addAll(listOf("--out", outPrefix.toString()))
            val coreErr = ByteArrayOutputStream()
            val coreCode = CoreCli.run(args.toTypedArray(), PrintStream(coreErr, true, "UTF-8"))
            if (coreCode != 0) {
                return RunOutcome(error = cleanError(coreErr.toString(StandardCharsets.UTF_8)), head = head)
            }
            val summary = try {
                readSummary(Path.of(outPrefix.toString() + ".summary.csv"))
            } catch (e: Exception) {
                return RunOutcome(error = cleanError(e.message ?: "the engine wrote no readable summary"), head = head)
            }
            return RunOutcome(
                coverage = DriverStatistics.coverage(summary.percentNum, summary.percentDen),
                percentNum = summary.percentNum,
                percentDen = summary.percentDen,
                traceSha256 = summary.traceSha256,
                head = head,
            )
        } catch (e: Exception) {
            return RunOutcome(error = cleanError(e.message ?: e.javaClass.simpleName), head = head)
        } finally {
            deleteQuietly(trace)
            deleteQuietly(reached)
            deleteQuietly(Path.of(outPrefix.toString() + ".summary.csv"))
            deleteQuietly(Path.of(outPrefix.toString() + ".series.csv"))
            deleteQuietly(Path.of(outPrefix.toString() + ".summary.csv.part"))
            deleteQuietly(Path.of(outPrefix.toString() + ".series.csv.part"))
        }
    }

    /** The generator of the mobility of [config] for the line [line] and the trace [trace]. */
    private fun generate(config: ConfigRow, line: String, trace: Path): ToolRun {
        return when (config.mobility) {
            "IKTM" -> {
                val script = Path.of("tools", "iktm_trace.py")
                if (!Files.isRegularFile(script)) {
                    return ToolRun(2, "the IKTM generator $script is not in the working directory\n")
                }
                val pb = ProcessBuilder("python3", script.toString(), "--line", line, "--out", trace.toString())
                pb.redirectOutput(ProcessBuilder.Redirect.DISCARD)
                val proc = pb.start()
                val err = proc.errorStream.readBytes()
                ToolRun(proc.waitFor(), String(err, StandardCharsets.UTF_8))
            }
            else -> {
                val out = ByteArrayOutputStream()
                val err = ByteArrayOutputStream()
                val code = TraceGenCli.run(
                    arrayOf("--line", line, "--out", trace.toString()),
                    PrintStream(out, true, "UTF-8"),
                    PrintStream(err, true, "UTF-8"),
                )
                ToolRun(code, err.toString(StandardCharsets.UTF_8))
            }
        }
    }

    companion object {
        /** The `specVersion` value of REQ-D-9 and REQ-D-10. */
        const val SPEC_VERSION: String = "1.0.0"

        /** The column line of REQ-D-9 (30 columns). */
        const val RESULTS_COLUMNS: String =
            "specVersion,codeVersion,configIndex,generator,generatorVersion,rng,rangeModel,rangeParams," +
                "carCount,areaWidth,areaHeight,duration,radius,history,minSpeed,maxSpeed,waitTime,modelParams," +
                "startSeed,seedStride,runCount,meanCoverage,sdCoverage,ci95HalfWidth,ci95Low,ci95High," +
                "minCoverage,maxCoverage,status,errorMessage"

        /** The column line of REQ-D-10 (15 columns). */
        const val RUNS_COLUMNS: String =
            "specVersion,codeVersion,configIndex,runIndex,seed,generator,generatorVersion,rng,rangeModel," +
                "traceSha256,percentNum,percentDen,coverage,status,errorMessage"

        /** `−2^63`, the smallest `seed_i` of REQ-D-4. */
        val SEED_MIN: BigInteger = BigInteger.ONE.shiftLeft(63).negate()

        /** `2^63 − 1`, the largest `seed_i` of REQ-D-4. */
        val SEED_MAX: BigInteger = BigInteger.ONE.shiftLeft(63).subtract(BigInteger.ONE)

        /** The first line of a failing tool's stderr, commas and newlines as spaces, ≤ 200 chars. */
        fun cleanError(raw: String): String {
            val first = raw.lineSequence().firstOrNull() ?: ""
            val sb = StringBuilder()
            for (ch in first) {
                if (sb.length >= 200) break
                sb.append(if (ch == ',' || ch < ' ') ' ' else ch)
            }
            val text = sb.toString().trimEnd()
            return if (text.isEmpty()) "error" else text
        }
    }
}

/** The result of one tool invocation: its exit code and the text of its error stream. */
internal class ToolRun(val code: Int, val stderr: String)

/** The metadata fields the driver reports from a trace: generator, generator_version, rng. */
internal class TraceHead(val generator: String, val generatorVersion: String, val rng: String)

/** The outcome of one run of a configuration. */
internal class RunOutcome(
    val coverage: Double = 0.0,
    val percentNum: Long = 0,
    val percentDen: Long = 0,
    val traceSha256: String = "",
    val error: String? = null,
    val head: TraceHead? = null,
)

/** The rows of one configuration and its status. */
internal class ConfigOutcome(
    val index: Int,
    val summaryRow: String,
    val runRows: List<String>,
    val status: String,
)

/** A writer that appends LF-terminated lines to a `.part` file. */
internal class AppendableWriter(path: Path) : Closeable {
    private val writer = Files.newBufferedWriter(
        path,
        StandardCharsets.UTF_8,
        StandardOpenOption.APPEND,
        StandardOpenOption.WRITE,
    )

    fun write(text: String) {
        writer.write(text)
    }

    fun flush() = writer.flush()

    override fun close() = writer.close()
}

/** Reads the `generator`, `generator_version` and `rng` lines of the metadata block of [path]. */
internal fun readTraceHead(path: Path): TraceHead {
    Files.newBufferedReader(path, StandardCharsets.US_ASCII).use { reader ->
        reader.readLine()
        var generator = ""
        var generatorVersion = ""
        var rng = ""
        while (true) {
            val line = reader.readLine() ?: break
            val eq = line.indexOf('=')
            if (eq < 0) break
            val value = line.substring(eq + 1)
            when (line.substring(0, eq)) {
                "generator" -> generator = value
                "generator_version" -> generatorVersion = value
                "rng" -> rng = value
            }
        }
        return TraceHead(generator, generatorVersion, rng)
    }
}

/** The `percent_num`, `percent_den` and `trace_sha256` values of a `<prefix>.summary.csv` file. */
internal class Summary(val traceSha256: String, val percentNum: Long, val percentDen: Long)

/** Reads the three values the driver needs from the engine summary at [path] (REQ-D-5 (4)). */
internal fun readSummary(path: Path): Summary {
    val values = HashMap<String, String>()
    for (line in Files.readAllLines(path, StandardCharsets.US_ASCII)) {
        val eq = line.indexOf('=')
        if (eq > 0) values[line.substring(0, eq)] = line.substring(eq + 1)
    }
    return Summary(
        traceSha256 = values.getValue("trace_sha256"),
        percentNum = values.getValue("percent_num").toLong(),
        percentDen = values.getValue("percent_den").toLong(),
    )
}

/** Deletes [path] if it exists (a temporary artefact of a run); never throws. */
internal fun deleteQuietly(path: Path) {
    try {
        Files.deleteIfExists(path)
    } catch (_: IOException) {
        // the file is only a temporary artefact
    }
}

/** Deletes the directory [dir] and everything under it, ignoring failures. */
internal fun deleteTree(dir: Path) {
    // A worker of an interrupted run may still delete its own temporary files: a file that
    // vanishes during the walk (UncheckedIOException) is not a failure.
    try {
        Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { deleteQuietly(it) }
    } catch (_: IOException) {
        // best effort: the directory lives in the temporary directory
    } catch (_: UncheckedIOException) {
        // best effort: a file disappeared during the walk
    }
}

/**
 * The validation of an interrupted `.part` pair for `--resume` (REQ-D-13): line 1 of both files
 * is the current plan, the summary file has rows `configIndex` 0…c−1, and the runs file has a
 * complete block for each of them (runIndex 0…R−1, or exactly one error row for a configuration
 * with status `error`). A violation is `D03` and the files are left untouched.
 */
internal object ResumeState {
    /** The check `--resume` makes: [configsDone] = c, and whether any earlier row is `error`. */
    internal class State(val configsDone: Int, val anyError: Boolean)

    /** Validates the `.part` pair and returns the configuration to continue at. */
    fun read(
        resultsPart: Path,
        runsPart: Path,
        planSha: String,
        resultsHead: String,
        runsHead: String,
        runs: Int,
        configCount: Int,
    ): State {
        val resultsLines = lines(resultsPart)
        val runsLines = lines(runsPart)
        if (resultsLines.size < 2 || runsLines.size < 2) {
            throw DriverException("D03", "a .part file has no header lines")
        }
        if (resultsLines[0] != resultsHead) {
            throw DriverException("D03", "${resultsPart.fileName} line 1 is not the current plan")
        }
        if (runsLines[0] != runsHead) {
            throw DriverException("D03", "${runsPart.fileName} line 1 is not the current plan")
        }
        if (resultsLines[1] != DriverRun.RESULTS_COLUMNS) {
            throw DriverException("D03", "${resultsPart.fileName} line 2 is not the results header")
        }
        if (runsLines[1] != DriverRun.RUNS_COLUMNS) {
            throw DriverException("D03", "${runsPart.fileName} line 2 is not the runs header")
        }
        val summary = resultsLines.subList(2, resultsLines.size)
        if (summary.size > configCount) {
            throw DriverException("D03", "${resultsPart.fileName} has more rows than the plan has configurations")
        }
        val c = summary.size
        val statuses = ArrayList<String>(c)
        val summaryColumns = DriverRun.RESULTS_COLUMNS.count { it == ',' } + 1
        for (i in 0 until c) {
            val cells = summary[i].split(',')
            if (cells.size != summaryColumns) {
                throw DriverException("D03", "${resultsPart.fileName}: row $i is not a results row")
            }
            if (cells[2] != i.toString()) {
                throw DriverException("D03", "${resultsPart.fileName}: expected configIndex $i, was '${cells[2]}'")
            }
            if (cells[28] != "ok" && cells[28] != "error") {
                throw DriverException("D03", "${resultsPart.fileName}: row $i has no status")
            }
            statuses.add(cells[28])
        }
        val runRows = runsLines.subList(2, runsLines.size)
        val runsColumns = DriverRun.RUNS_COLUMNS.count { it == ',' } + 1
        var pos = 0
        for (i in 0 until c) {
            val expected = if (statuses[i] == "error") 1 else runs
            if (pos + expected > runRows.size) {
                throw DriverException("D03", "${runsPart.fileName}: the block of configIndex $i is incomplete")
            }
            for (k in 0 until expected) {
                val cells = runRows[pos + k].split(',')
                if (cells.size != runsColumns) {
                    throw DriverException("D03", "${runsPart.fileName}: row ${pos + k} is not a runs row")
                }
                if (cells[2] != i.toString() || cells[3] != k.toString()) {
                    throw DriverException(
                        "D03",
                        "${runsPart.fileName}: expected configIndex $i runIndex $k, was ${cells[2]}/${cells[3]}",
                    )
                }
            }
            if (statuses[i] == "error" && runRows[pos].split(',')[13] != "error") {
                throw DriverException(
                    "D03",
                    "${runsPart.fileName}: the block of configIndex $i is not an error row",
                )
            }
            pos += expected
        }
        if (pos != runRows.size) {
            throw DriverException("D03", "${runsPart.fileName} has rows after the configurations of the summary")
        }
        return State(c, statuses.any { it != "ok" })
    }

    /** The LF-terminated lines of [path]; a file that does not end in LF is `D03`. */
    private fun lines(path: Path): List<String> {
        val bytes = Files.readAllBytes(path)
        if (bytes.isEmpty() || bytes[bytes.size - 1] != '\n'.code.toByte()) {
            throw DriverException("D03", "${path.fileName} is empty or does not end with LF")
        }
        val text = String(bytes, StandardCharsets.UTF_8)
        return text.substring(0, text.length - 1).split("\n")
    }
}
