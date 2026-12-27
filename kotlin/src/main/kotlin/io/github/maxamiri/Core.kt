// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * The `core` CLI (`engine.md` §2.1, REQ-E-1…REQ-E-7).
 *
 * The CLI is a thin layer over [CoverageCore]: it parses the options, reads the trace metadata,
 * checks the settings of `engine.md` §2.1 in the order of REQ-E-7, calls the core and maps the
 * outcome to the exit code of REQ-E-6 (0 success, 2 a validation error, 4 `E23`) and to the one
 * stderr line of REQ-E-7 (`kvtrace: E<nn> line <n>: <detail>` for a parse error, `core: E<nn>:
 * <detail>` for `E20`–`E27`). Nothing is written to stdout (REQ-E-21).
 *
 * The options are exactly the seven of REQ-E-1, each at most once, in any order:
 *
 * - `--trace <path>` (required) the `kvtrace 1` or `kvtrace 2` file;
 * - `--area WxL` (required) the area; it must equal the trace header's `area` (E20);
 * - `--range <name>` (`disk` or `reach`; default `disk` for a `kvtrace 1` trace, `reach` for a
 *   `kvtrace 2` trace; unknown name E23, exit 4);
 * - `--radius-m <int>` (required for `disk`, forbidden for `reach`; `0 <= r <= 10^6`, E21);
 * - `--history <int>` (required; `K <= 0` or `1 <= K <= T`, E22);
 * - `--max-cells <int>` (default 100000000; `1 <= m <= 2^49 - 1`, E26, as is `W·L > m`);
 * - `--out <prefix>` (required) writes `<prefix>.series.csv` and `<prefix>.summary.csv`.
 */
fun main(args: Array<String>) {
    exitProcess(CoreCli.run(args, System.err))
}

/**
 * The argument handling and the settings checks of the `core` CLI.
 *
 * [run] returns the exit code of REQ-E-6 and writes at most one line to the error stream: the
 * error line of REQ-E-7, or one line `core: <detail>` for the two outcomes `engine.md` gives no
 * E-code: the Kotlin implementation envelope (`W·L > 2^31 - 1`, thrown by the core as
 * `IllegalArgumentException`, `IMPLEMENTING.md` §1 and `conformance.md` §1) and a failure of the
 * environment (file not found, disk full; REQ-E-6, outside the contract).
 */
internal object CoreCli {
    /** The usage text of the CLI (the line the `E24` messages end with). */
    const val USAGE: String =
        "usage: core --trace <path> --area WxL --history <int> --out <prefix> " +
            "[--range disk|reach] [--radius-m <int>] [--max-cells <int>]"

    /** The default `--max-cells` of REQ-E-24: `10^8` cells. */
    const val DEFAULT_MAX_CELLS: Long = 100_000_000L

    /** The largest `--max-cells` of REQ-E-24: `2^49 − 1`. */
    const val MAX_MAX_CELLS: Long = (1L shl 49) - 1L

    /**
     * `M = (2^63 − 1) div 101` of REQ-E-25: with it the envelope test `101·T·W·L <= 2^63 − 1` is
     * `W·L <= M div T` for `T >= 1` and always true for `T = 0`, evaluated without overflow.
     */
    const val ENVELOPE_M: Long = 91_320_515_216_383_918L

    /** The exit code of a successful run (REQ-E-6). */
    const val EXIT_OK: Int = 0

    /** The exit code of a validation error other than `E23` (REQ-E-6). */
    const val EXIT_VALIDATION: Int = 2

    /** The exit code of `E23`, an unknown range model (REQ-E-6). */
    const val EXIT_UNKNOWN_RANGE: Int = 4

    /** The exit code of a failure of the environment, which is outside the contract (REQ-E-6). */
    const val EXIT_ENVIRONMENT: Int = 1

    private val CANONICAL_DECIMAL = Regex("0|[1-9][0-9]*")
    private val INTEGER = Regex("-?[0-9]+")
    private val AREA = Regex("([1-9][0-9]*)x([1-9][0-9]*)")

    /** Runs the CLI on [args] and returns the exit code; [err] receives the one error line. */
    fun run(args: Array<String>, err: PrintStream): Int {
        return try {
            val options = parse(args)
            val trace = Path.of(options.trace)
            val meta = readHeader(trace)
            val settings = checkSettings(options, meta)
            CoverageCore(settings.area, settings.range, settings.history)
                .run(trace, Path.of(options.out))
            EXIT_OK
        } catch (e: CoreException) {
            err.println(e.message)
            if (e.code == "E23") EXIT_UNKNOWN_RANGE else EXIT_VALIDATION
        } catch (e: KvTraceException) {
            err.println(e.message)
            EXIT_VALIDATION
        } catch (e: InvalidPathException) {
            err.println("core: ${e.javaClass.simpleName}: ${e.message}")
            EXIT_ENVIRONMENT
        } catch (e: IllegalArgumentException) {
            // The Kotlin implementation envelope: the core's require(totalCells <= Int.MAX_VALUE)
            // (IMPLEMENTING.md §1). The spec assigns no E-code to it.
            err.println("core: ${e.message}")
            EXIT_VALIDATION
        } catch (e: IOException) {
            err.println("core: ${e.javaClass.simpleName}: ${e.message}")
            EXIT_ENVIRONMENT
        }
    }

    /** The options of one run, as the strings they were given with (REQ-E-1). */
    private class Options(
        val trace: String,
        val area: String,
        val range: String?,
        val radius: String?,
        val history: String,
        val maxCells: String?,
        val out: String,
    )

    /** The checked settings of one run (the checks E20…E27 found no error). */
    private class Settings(val area: Area, val range: RangeModel, val history: Int)

    /**
     * Parses [args]: the seven options of REQ-E-1, each at most once, in any order.
     *
     * An unknown option, a duplicated option, a missing value and a missing required option
     * (`--trace`, `--area`, `--history`, `--out`) are `E24`. Whether `--radius-m` is required
     * depends on the range model and is checked in [checkSettings], after the trace version is
     * known.
     */
    private fun parse(args: Array<String>): Options {
        var trace: String? = null
        var area: String? = null
        var range: String? = null
        var radius: String? = null
        var history: String? = null
        var maxCells: String? = null
        var out: String? = null
        var i = 0
        while (i < args.size) {
            val option = args[i]
            if (option !in OPTIONS) throw e24("unknown option '$option'")
            val raw = args.getOrNull(i + 1) ?: throw e24("missing value for $option")
            when (option) {
                "--trace" -> {
                    if (trace != null) throw e24("option --trace given twice")
                    trace = raw
                }
                "--area" -> {
                    if (area != null) throw e24("option --area given twice")
                    area = raw
                }
                "--range" -> {
                    if (range != null) throw e24("option --range given twice")
                    range = raw
                }
                "--radius-m" -> {
                    if (radius != null) throw e24("option --radius-m given twice")
                    radius = raw
                }
                "--history" -> {
                    if (history != null) throw e24("option --history given twice")
                    history = raw
                }
                "--max-cells" -> {
                    if (maxCells != null) throw e24("option --max-cells given twice")
                    maxCells = raw
                }
                "--out" -> {
                    if (out != null) throw e24("option --out given twice")
                    out = raw
                }
            }
            i += 2
        }
        if (trace == null) throw e24("missing --trace")
        if (area == null) throw e24("missing --area")
        if (history == null) throw e24("missing --history")
        if (out == null) throw e24("missing --out")
        return Options(trace, area, range, radius, history, maxCells, out)
    }

    /** An `E24` error; its line ends with the usage text. */
    private fun e24(detail: String): CoreException = CoreException("E24", "$detail; $USAGE")

    /** The seven option names of REQ-E-1; no other option exists. */
    private val OPTIONS = setOf("--trace", "--area", "--range", "--radius-m", "--history", "--max-cells", "--out")

    /** Signals the end of the metadata-only read of [readHeader] (not an error of the trace). */
    private class HeaderRead : RuntimeException()

    /**
     * Reads the metadata block of the trace at [path] and stops before the first data row.
     *
     * The reader checks the format line, the metadata block and the column header, so the parse
     * errors of those lines (`E01`–`E06`) are reported here, before any setting is checked. The
     * data rows are parsed once, by the core's single pass (`REQ-E-17`).
     */
    private fun readHeader(path: Path): TraceMeta {
        var meta: TraceMeta? = null
        val ignore = KvRowSink { _, _, _, _, _ -> }
        try {
            Files.newInputStream(path).buffered().use { input ->
                KvTraceReader().parse(input, ignore) { m ->
                    meta = m
                    throw HeaderRead()
                }
            }
        } catch (e: HeaderRead) {
            // the metadata block has been checked and read: stop here
        }
        return meta ?: throw IllegalStateException("the trace metadata was not seen")
    }

    /**
     * Checks the settings of [options] against the trace metadata [meta] in the order of
     * REQ-E-7: `E24` (`--radius-m` missing for the `disk` model), `E20` area, `E21` radius,
     * `E22` history, `E23` range name, `E25` envelope, `E26` max cells, `E27` trace version and
     * range options. Returns the area, the range model and the history of the run.
     */
    private fun checkSettings(options: Options, meta: TraceMeta): Settings {
        val version = meta.version
        val explicit = options.range
        val defaultRange = if (version == 1) "disk" else "reach"
        val rangeName = explicit ?: defaultRange

        // E24: --radius-m is required for the disk model (REQ-E-1).
        if (options.radius == null && (explicit == "disk" || (explicit == null && version == 1))) {
            throw e24("missing --radius-m for the disk model")
        }

        // E20: --area must equal the trace metadata's area (REQ-E-3).
        val w = meta.areaX
        val l = meta.areaY
        val givenArea = AREA.matchEntire(options.area)
        if (givenArea == null ||
            givenArea.groupValues[1].toIntOrNull() != w ||
            givenArea.groupValues[2].toIntOrNull() != l
        ) {
            throw CoreException("E20", "area ${options.area} does not match the trace area ${w}x$l")
        }

        // E21: --radius-m is an integer with 0 <= r <= 10^6 (REQ-E-4).
        var radius: Int? = null
        if (options.radius != null) {
            val r = intOrNull(options.radius)
            if (r == null || r < 0 || r > DiskRange.MAX_RADIUS_M) {
                throw CoreException(
                    "E21",
                    "radius must be an integer in 0..${DiskRange.MAX_RADIUS_M}, was ${options.radius}",
                )
            }
            radius = r
        }

        // E22: K <= 0 or 1 <= K <= T (REQ-E-5).
        val history = intOrNull(options.history)
            ?: throw CoreException("E22", "history must be an integer, was ${options.history}")
        if (history >= 1 && history > meta.duration) {
            throw CoreException("E22", "history $history exceeds duration ${meta.duration}")
        }

        // E23: an unknown range name is exit code 4 (REQ-E-2).
        if (rangeName != "disk" && rangeName != "reach") {
            throw CoreException("E23", "unknown range model '$rangeName'")
        }

        // E25: the envelope 101·T·W·L <= 2^63 − 1, evaluated as W·L <= M div T (REQ-E-25).
        val cells = w.toLong() * l.toLong()
        val duration = meta.duration.toLong()
        if (duration >= 1L && cells > ENVELOPE_M / duration) {
            throw CoreException("E25", "101*T*W*L exceeds 2^63-1")
        }

        // E26: --max-cells (REQ-E-24). W·L = m is allowed.
        val maxCells = maxCells(options.maxCells)
        if (cells > maxCells) {
            throw CoreException("E26", "grid ${w}x$l = $cells cells exceeds max-cells $maxCells")
        }

        // E27: the trace version, --range and --radius-m must agree (REQ-E-27).
        if (version == 1 && rangeName == "reach") {
            throw CoreException("E27", "--range reach with a kvtrace 1 trace")
        }
        if (version == 2 && rangeName == "disk") {
            throw CoreException("E27", "--range disk with a kvtrace 2 trace")
        }
        if (version == 2 && options.radius != null) {
            throw CoreException("E27", "--radius-m with a kvtrace 2 trace")
        }

        val range = if (rangeName == "disk") DiskRange(requireNotNull(radius)) else ReachRange()
        return Settings(Area(w, l), range, history)
    }

    /** The value of `--max-cells` as REQ-E-24 defines it: a canonical integer in `1..2^49 − 1`. */
    private fun maxCells(raw: String?): Long {
        if (raw == null) return DEFAULT_MAX_CELLS
        val m = if (CANONICAL_DECIMAL.matches(raw)) raw.toLongOrNull() else null
        if (m == null || m < 1L || m > MAX_MAX_CELLS) {
            throw CoreException("E26", "max-cells must be an integer in 1..$MAX_MAX_CELLS, was $raw")
        }
        return m
    }

    /** [raw] as an `Int` if it is a decimal integer (an optional minus sign and digits), else null. */
    private fun intOrNull(raw: String): Int? = if (INTEGER.matches(raw)) raw.toIntOrNull() else null
}
