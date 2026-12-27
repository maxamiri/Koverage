// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * An error of the core interface layer, `E20`–`E27` of `engine.md` REQ-E-7.
 *
 * The message is the stderr line of REQ-E-7, `core: E<nn>: <detail>`. The CLI (`Core.kt`)
 * prints it and maps the code to the exit code of REQ-E-6 (4 for `E23`, 2 otherwise).
 */
class CoreException(val code: String, val detail: String) : Exception("core: $code: $detail")

/** One row of the series file (DEF-9, REQ-E-10): `t, covered_cells, history_cells`. */
data class SeriesRow(val t: Int, val coveredCells: Long, val historyCells: Long)

/**
 * The abstract output `abs(...)` of `engine.md` DEF-9 together with the header values of the
 * two output files (DEF-11, REQ-E-9…REQ-E-13 and REQ-E-28).
 *
 * [traceSha256] is the lower-case hex SHA-256 of the trace bytes; it is empty only inside the
 * core before the digest is known. [radiusM] is non-null for the `disk` model and null for
 * `reach`; [rangeName] is `disk` or `reach`.
 */
data class CoverageResult(
    val traceVersion: Int,
    val traceSha256: String,
    val area: Area,
    val rangeName: String,
    val radiusM: Int?,
    val history: Int,
    val duration: Int,
    val totalCells: Long,
    val mode: String,
    val windowSum: Long,
    val windowCount: Long,
    val finalUnionCells: Long,
    val percentNum: Long,
    val percentDen: Long,
    val series: List<SeriesRow>,
)

/**
 * The output-file encoder (DEF-11): the bytes of `<prefix>.series.csv` and
 * `<prefix>.summary.csv` of REQ-E-9…REQ-E-13 (a `disk` run, v1) and REQ-E-28 (a `reach` run, v2).
 *
 * Every field is a canonical decimal integer (REQ-E-13): `0` or `[1-9][0-9]*`; the only minus
 * sign is that of a negative `history`. Every line ends in LF and the file ends in LF.
 */
object CoreEncoder {
    /** The bytes of `<prefix>.series.csv` as ASCII text. */
    fun series(result: CoverageResult): String {
        val sb = StringBuilder()
        if (result.traceVersion == 2) {
            sb.append("koverage-coverage-series v2\n")
            sb.append("trace_sha256=").append(result.traceSha256).append('\n')
            sb.append("area=").append(result.area.width).append('x').append(result.area.height).append('\n')
            sb.append("range=").append(result.rangeName).append('\n')
            sb.append("history=").append(result.history).append('\n')
        } else {
            sb.append("koverage-coverage-series v1\n")
            sb.append("trace_sha256=").append(result.traceSha256).append('\n')
            sb.append("area=").append(result.area.width).append('x').append(result.area.height).append('\n')
            sb.append("radius_m=").append(requireNotNull(result.radiusM)).append('\n')
            sb.append("history=").append(result.history).append('\n')
        }
        sb.append("t,covered_cells,history_cells\n")
        for (row in result.series) {
            sb.append(row.t).append(',').append(row.coveredCells).append(',').append(row.historyCells).append('\n')
        }
        return sb.toString()
    }

    /** The bytes of `<prefix>.summary.csv` as ASCII text. */
    fun summary(result: CoverageResult): String {
        val sb = StringBuilder()
        if (result.traceVersion == 2) {
            sb.append("koverage-coverage-summary v2\n")
            sb.append("trace_sha256=").append(result.traceSha256).append('\n')
            sb.append("area=").append(result.area.width).append('x').append(result.area.height).append('\n')
            sb.append("range=").append(result.rangeName).append('\n')
            sb.append("history=").append(result.history).append('\n')
        } else {
            sb.append("koverage-coverage-summary v1\n")
            sb.append("trace_sha256=").append(result.traceSha256).append('\n')
            sb.append("area=").append(result.area.width).append('x').append(result.area.height).append('\n')
            sb.append("radius_m=").append(requireNotNull(result.radiusM)).append('\n')
            sb.append("history=").append(result.history).append('\n')
        }
        sb.append("duration=").append(result.duration).append('\n')
        sb.append("total_cells=").append(result.totalCells).append('\n')
        sb.append("mode=").append(result.mode).append('\n')
        sb.append("window_sum=").append(result.windowSum).append('\n')
        sb.append("window_count=").append(result.windowCount).append('\n')
        sb.append("final_union_cells=").append(result.finalUnionCells).append('\n')
        sb.append("percent_num=").append(result.percentNum).append('\n')
        sb.append("percent_den=").append(result.percentDen).append('\n')
        return sb.toString()
    }
}

/**
 * The coverage core (`engine.md` §3, DEF-1…DEF-13): the reference algorithm over a `kvtrace 1`
 * or `kvtrace 2` trace with a [RangeModel].
 *
 * `last` is an `IntArray(W·L)` of last-visit times, `bucket` a `LongArray(T+1)` histogram; the
 * counts are `Long` and the cell index `i·L + j` is formed in 64-bit arithmetic before the array
 * access (L-7). Nothing on the path from trace to result is floating point (REQ-E-14).
 *
 * @property area the grid `W x L`; it MUST equal the trace header's area (REQ-E-3, E20).
 * @property range the range model: [DiskRange] (`disk`) or [ReachRange] (`reach`).
 * @property history `K`; `K <= 0` or `1 <= K <= T` (REQ-E-5, E22), checked against the trace duration.
 */
class CoverageCore(val area: Area, val range: RangeModel, val history: Int) {
    init {
        require(area.width >= 1 && area.height >= 1) {
            "area must be at least 1 x 1, was ${area.width} x ${area.height}"
        }
    }

    /**
     * Runs the core on the trace file [trace] and writes the two output files of [outPrefix]
     * (`<outPrefix>.series.csv` and `<outPrefix>.summary.csv`, REQ-E-8).
     *
     * The trace is read once, in file order, through the strict reader of REQ-T-15 while its
     * SHA-256 is computed; the two files are written to `.part` names and renamed only after a
     * successful run. An invalid area, history or trace version throws [CoreException] and
     * leaves no output file.
     */
    fun run(trace: Path, outPrefix: Path): CoverageResult {
        val digest = MessageDigest.getInstance("SHA-256")
        val result = Files.newInputStream(trace).use { raw ->
            val input = DigestInputStream(raw, digest).buffered()
            runStream(input)
        }
        val finished = result.copy(traceSha256 = hex(digest.digest()))
        writeOutputs(finished, outPrefix)
        return finished
    }

    /** Lower-case hex of raw bytes (the 32 bytes of a SHA-256 digest). */
    private fun hex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    /**
     * Runs the core on the in-memory trace [meta] + [rows] (no file is written).
     *
     * The rows are rendered with `KvTrace.render` and read through the same [runStream] as a
     * trace file, so the result is exactly that of reading the same trace bytes from a file;
     * [CoverageResult.traceSha256] is the SHA-256 of those bytes. No output file is written.
     */
    fun run(meta: TraceMeta, rows: List<TraceRow>): CoverageResult {
        val bytes = KvTrace.render(meta, rows).toByteArray(StandardCharsets.US_ASCII)
        val result = bytes.inputStream().use { runStream(it) }
        return result.copy(traceSha256 = KvTrace.sha256Hex(bytes))
    }

    /** Reads the trace [input] (digested by the caller) and runs the reference algorithm. */
    private fun runStream(input: InputStream): CoverageResult {
        var engine: Engine? = null
        val meta = KvTraceReader().parse(
            input,
            { t, id, xCm, yCm, reachCm ->
                val e = engine ?: throw IllegalStateException("data row before the metadata")
                e.row(t, id, xCm, yCm, if (reachCm == KvTrace.NO_REACH) null else reachCm)
            },
        ) { m ->
            engine = startEngine(m)
        }
        val e = engine ?: throw IllegalStateException("the trace metadata was not seen")
        e.finish()
        return e.result()
    }

    /** Checks E20, E22 and E27 and builds the state of one run. */
    private fun startEngine(meta: TraceMeta): Engine {
        if (meta.areaX != area.width || meta.areaY != area.height) {
            throw CoreException(
                "E20",
                "area ${area.width}x${area.height} does not match the trace area ${meta.areaX}x${meta.areaY}",
            )
        }
        if (history >= 1 && history > meta.duration) {
            throw CoreException("E22", "history $history exceeds duration ${meta.duration}")
        }
        if (meta.version == 1 && range.perRowReach) {
            throw CoreException("E27", "--range ${range.name} with a kvtrace 1 trace")
        }
        if (meta.version == 2 && !range.perRowReach) {
            throw CoreException("E27", "--range ${range.name} with a kvtrace 2 trace")
        }
        return Engine(area.width, area.height, range, history, meta.duration, meta.version)
    }

    /** Writes the two output files of REQ-E-8 through their `.part` names. */
    private fun writeOutputs(result: CoverageResult, outPrefix: Path) {
        val prefix = outPrefix.toString()
        val seriesFinal = Path.of("$prefix.series.csv")
        val summaryFinal = Path.of("$prefix.summary.csv")
        val seriesPart = Path.of("$prefix.series.csv.part")
        val summaryPart = Path.of("$prefix.summary.csv.part")
        try {
            Files.writeString(seriesPart, CoreEncoder.series(result), StandardCharsets.US_ASCII)
            Files.writeString(summaryPart, CoreEncoder.summary(result), StandardCharsets.US_ASCII)
            Files.move(seriesPart, seriesFinal, StandardCopyOption.REPLACE_EXISTING)
            Files.move(summaryPart, summaryFinal, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            Files.deleteIfExists(seriesPart)
            Files.deleteIfExists(summaryPart)
            throw e
        }
    }

    /**
     * The reference algorithm of `engine.md` §3 over the rows of one trace.
     *
     * I1–I5 of §3.3 are the invariants: `last[c] = last(t, c)`, `bucket[v]` the histogram of
     * `last`, `union = u(t)`, `window = w(t)` for `K >= 1`, and `bucket[t] = I(t)` after the
     * rows of time `t`.
     */
    private class Engine(
        private val width: Int,
        private val height: Int,
        private val range: RangeModel,
        private val history: Int,
        private val duration: Int,
        private val traceVersion: Int,
    ) {
        private val totalCells: Long = width.toLong() * height.toLong()
        private val last: IntArray
        private val bucket: LongArray
        private val series: ArrayList<SeriesRow> = ArrayList(minOf(duration, 1 shl 16) + 1)
        private var union: Long = 0
        private var window: Long = 0
        private var windowSum: Long = 0
        private var currentTime: Int = 1

        init {
            require(totalCells <= Int.MAX_VALUE) {
                "the grid ${width}x$height = $totalCells cells exceeds the IntArray limit"
            }
            last = IntArray(totalCells.toInt())
            bucket = LongArray(duration + 1)
            bucket[0] = totalCells
            startTime(1)
        }

        /** `lo(t) = max(1, t − K + 1)` moves: cells with last visit `t − K` leave the window (L-3). */
        private fun startTime(t: Int) {
            if (history >= 1 && t - history >= 1) window -= bucket[t - history]
        }

        /** Writes the series values of time [t]: `covered = bucket[t] = I(t)`, `h(t)`. */
        private fun finishTime(t: Int) {
            val covered = bucket[t]
            val h = if (history >= 1) window else union
            series.add(SeriesRow(t, covered, h))
            if (history >= 1 && t >= history) windowSum += h
        }

        /** One data row `(t, id, x_cm, y_cm[, reach_cm])`, in file order. */
        fun row(t: Int, id: Int, xCm: Int, yCm: Int, reachCm: Int?) {
            require(t >= currentTime) { "rows out of order: t=$t after t=$currentTime" }
            while (currentTime < t) {
                finishTime(currentTime)
                currentTime++
                startTime(currentTime)
            }
            if (traceVersion == 2) {
                requireNotNull(reachCm) { "a kvtrace 2 row needs reach_cm (id $id)" }
                range.setReach(reachCm)
            }
            mark(xCm, yCm)
        }

        /** Marks the cells of one row (PROP-1, PROP-20) at [currentTime]. */
        private fun mark(xCm: Int, yCm: Int) {
            val box = range.box(xCm, yCm)
            val i0 = maxOf(0, box[0])
            val i1 = minOf(width - 1, box[1])
            val j0 = maxOf(0, box[2])
            val j1 = minOf(height - 1, box[3])
            if (i0 > i1 || j0 > j1) return
            val t = currentTime
            val lo = if (history >= 1) maxOf(1, t - history + 1) else 0
            for (i in i0..i1) {
                for (j in j0..j1) {
                    if (!range.covers(xCm, yCm, i, j)) continue
                    val c = (i.toLong() * height + j).toInt()
                    if (last[c] != t) {
                        val old = last[c]
                        if (old == 0) union++
                        bucket[old]--
                        last[c] = t
                        bucket[t]++
                        if (history >= 1 && old < lo) window++
                    }
                }
            }
        }

        /** Finishes the times after the last row (all times when `N = 0`) (REQ-E-23). */
        fun finish() {
            while (currentTime <= duration) {
                finishTime(currentTime)
                currentTime++
                if (currentTime <= duration) startTime(currentTime)
            }
        }

        /** The summary integers of DEF-8 and the abstract output of DEF-9. */
        fun result(): CoverageResult {
            val mode: String
            val sum: Long
            val count: Long
            if (history >= 1) {
                mode = "window_mean"
                sum = windowSum
                count = (duration - history + 1).toLong()
            } else {
                mode = "union"
                sum = union
                count = 1L
            }
            return CoverageResult(
                traceVersion = traceVersion,
                traceSha256 = "",
                area = Area(width, height),
                rangeName = range.name,
                radiusM = (range as? DiskRange)?.radiusM,
                history = history,
                duration = duration,
                totalCells = totalCells,
                mode = mode,
                windowSum = sum,
                windowCount = count,
                finalUnionCells = union,
                percentNum = 100L * sum,
                percentDen = count * totalCells,
                series = series,
            )
        }
    }

    companion object {
        /**
         * The summary integers of DEF-8 in 64-bit arithmetic: `percent_num = 100·Nsum` and
         * `percent_den = C·W·L`. Exposed for the 64-bit arithmetic test (C8, TC-12).
         */
        fun percentNum(windowSum: Long): Long = 100L * windowSum

        /** `percent_den = C·W·L` of DEF-8 in 64-bit arithmetic (see [percentNum]). */
        fun percentDen(windowCount: Long, totalCells: Long): Long = windowCount * totalCells
    }
}
