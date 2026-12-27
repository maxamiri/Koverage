// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.io.BufferedWriter
import java.io.Closeable
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import kotlin.math.floor

/**
 * A strict-parser error of `trace-format.md` REQ-T-15.
 *
 * [code] is the `E<nn>` code and [line] the 1-based line number of the offending line (for
 * end-of-file conditions the last line + 1). The message is exactly the stderr line of REQ-T-15:
 * `kvtrace: E<nn> line <n>: <detail>`.
 */
class KvTraceException(val code: String, val line: Int, val detail: String) :
    Exception("kvtrace: $code line $line: $detail")

/**
 * The metadata block of a trace (`trace-format.md` §2, REQ-T-4).
 *
 * The nine required keys plus the optional `pool_sha256`, `rng` and `source`, and, in
 * `kvtrace 2` only, `reach_model` (REQ-T-21). [seed] is text because its grammar allows `none`;
 * [params] is the canonical string of REQ-T-5 and may be empty.
 */
data class TraceMeta(
    val areaX: Int,
    val areaY: Int,
    val configSha256: String,
    val devices: Int,
    val duration: Int,
    val generator: String,
    val generatorVersion: String,
    val params: String,
    val seed: String,
    val version: Int = 1,
    val dt: Int = 1,
    val poolSha256: String? = null,
    val reachModel: String? = null,
    val rng: String? = null,
    val source: String? = null,
) {
    /** The `area` value `WxL`, in metres. */
    val area: String
        get() = "${areaX}x$areaY"
}

/** One data row of a trace; [reachCm] is `null` for `kvtrace 1`. */
data class TraceRow(val t: Int, val id: Int, val xCm: Int, val yCm: Int, val reachCm: Int? = null)

/** A parsed trace: the metadata and every row, in file order. */
data class ParsedTrace(val meta: TraceMeta, val rows: List<TraceRow>)

/**
 * Receives the rows of a trace as they pass the checks of REQ-T-15.
 *
 * [reachCm] is the `reach_cm` column of `kvtrace 2`, or [KvTrace.NO_REACH] for `kvtrace 1`.
 */
fun interface KvRowSink {
    fun row(t: Int, id: Int, xCm: Int, yCm: Int, reachCm: Int)
}

/**
 * The trace formats `kvtrace 1` and `kvtrace 2` (`trace-format.md`): quantisation,
 * the canonical generator config, SHA-256 and the canonical text of a trace.
 */
object KvTrace {
    /** The column header of `kvtrace 1` (REQ-T-6). */
    const val HEADER_V1 = "t,id,x_cm,y_cm"

    /** The column header of `kvtrace 2` (REQ-T-20). */
    const val HEADER_V2 = "t,id,x_cm,y_cm,reach_cm"

    /** The `reach_cm` value a [KvRowSink] receives for `kvtrace 1`, where the column is absent. */
    const val NO_REACH = -1

    /** Largest side of the area in metres (`area` grammar, REQ-T-4). */
    const val MAX_AREA_SIDE = 21_474_836

    /** Largest `reach_cm` of a `kvtrace 2` row (REQ-T-20, REQ-T-22). */
    const val MAX_REACH_CM = 100_000_000

    /** Largest value of `devices` and `duration` (REQ-T-4). */
    const val MAX_COUNT = 999_999_999

    /** The four `reach_model` values of a `kvtrace 2` file (REQ-T-21). */
    val REACH_MODELS: Set<String> = setOf("QuasiUnitDisk", "LogDistance", "Fading", "Industrial24")

    private val AREA = Regex("[1-9][0-9]{0,7}x[1-9][0-9]{0,7}")
    private val HEX64 = Regex("[0-9a-f]{64}")
    private val COUNT = Regex("0|[1-9][0-9]{0,8}")
    private val GENERATOR = Regex("[A-Za-z0-9._-]{1,64}")
    private val VERSION_TOKEN = Regex("[A-Za-z0-9._+-]{1,32}")
    private val SEED = Regex("-?(0|[1-9][0-9]*)|none")
    private val SOURCE = Regex("[A-Za-z0-9._:+/-]{1,64}")
    private val PARAMS_KEY = Regex("[A-Za-z][A-Za-z0-9_]*")

    private val REQUIRED_V1 = listOf(
        "area", "config_sha256", "devices", "dt", "duration",
        "generator", "generator_version", "params", "seed",
    )

    private val REQUIRED_V2 = listOf(
        "area", "config_sha256", "devices", "dt", "duration",
        "generator", "generator_version", "params", "reach_model", "seed",
    )

    private val OPTIONAL_KEYS = listOf("pool_sha256", "rng", "source")

    /** The required keys of a trace of [version], in canonical order (REQ-T-4, REQ-T-21). */
    internal fun requiredKeys(version: Int): List<String> = if (version == 1) REQUIRED_V1 else REQUIRED_V2

    /** The keys a metadata block of [version] may contain (REQ-T-4, REQ-T-21). */
    internal fun allowedKeys(version: Int): Set<String> =
        (requiredKeys(version) + OPTIONAL_KEYS).toSet()

    /** The column header line of [version] (REQ-T-6, REQ-T-20). */
    fun headerLine(version: Int): String {
        require(version == 1 || version == 2) { "version must be 1 or 2, was $version" }
        return if (version == 1) HEADER_V1 else HEADER_V2
    }

    /** The version line of [version] (REQ-T-2). */
    fun versionLine(version: Int): String {
        require(version == 1 || version == 2) { "version must be 1 or 2, was $version" }
        return "kvtrace $version"
    }

    /**
     * Quantises a binary64 position in metres to integer centimetres (REQ-T-9):
     * `100·⌊x⌋ + min(99, ⌊100·(x − ⌊x⌋)⌋)`, computed in IEEE 754 double.
     *
     * [x] must be in `0..21 474 836` (the domain REQ-T-9 states).
     */
    fun toCm(x: Double): Int {
        require(x >= 0.0 && x <= MAX_AREA_SIDE.toDouble()) { "toCm: x outside 0..$MAX_AREA_SIDE, was $x" }
        val whole = floor(x)
        val fraction = x - whole
        return (100.0 * whole).toInt() + minOf(99, floor(100.0 * fraction).toInt())
    }

    /** Lower-case hex SHA-256 of [bytes]. */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    /**
     * The 12 or 13 trimmed CSV fields of a generator line (REQ-T-10):
     * `carCount, areaX, areaY, duration, radius, mobility, minSpeed, maxSpeed, waitTime, seed,
     * history, logFile [, modelParams]`.
     */
    internal fun configFields(line: String): List<String> {
        val parts = line.split(',').map { it.trim() }
        require(parts.size == 12 || parts.size == 13) {
            "a generator line has 12 or 13 comma-separated fields, was ${parts.size}"
        }
        return parts
    }

    /**
     * The canonical generator config text of REQ-T-11: eleven lines, each ending in LF, the
     * input of [configSha256].
     */
    fun canonicalConfigText(line: String): String {
        val f = configFields(line)
        val modelParams = if (f.size > 12) f[12] else ""
        return "koverage-generator-config v1\n" +
            "areaX=${f[1]}\n" +
            "areaY=${f[2]}\n" +
            "carCount=${f[0]}\n" +
            "duration=${f[3]}\n" +
            "maxSpeed=${f[7]}\n" +
            "minSpeed=${f[6]}\n" +
            "mobility=${f[5]}\n" +
            "modelParams=$modelParams\n" +
            "seed=${f[9]}\n" +
            "waitTime=${f[8]}\n"
    }

    /** `config_sha256`: lower-case hex SHA-256 of the UTF-8 bytes of [canonicalConfigText]. */
    fun configSha256(line: String): String =
        sha256Hex(canonicalConfigText(line).toByteArray(StandardCharsets.UTF_8))

    /**
     * The `params` string of a generator line (REQ-T-5): `minSpeed`, `maxSpeed`, `waitTime` and
     * the tokens of the 13th column, sorted by key and joined with `;`. A duplicate key after the
     * merge is an error (E05); the values are the literal field or token text.
     */
    fun paramsString(line: String): String {
        val f = configFields(line)
        // REQ-T-5: the merge is not applied when generator is `hand`; its params is empty.
        if (f[5] == "hand") return ""
        val entries = ArrayList<Pair<String, String>>()
        entries.add("minSpeed" to f[6])
        entries.add("maxSpeed" to f[7])
        entries.add("waitTime" to f[8])
        if (f.size > 12 && f[12].isNotEmpty()) {
            for (token in f[12].split(';')) {
                val eq = token.indexOf('=')
                require(eq > 0 && eq < token.length - 1) { "bad modelParams token '$token'" }
                entries.add(token.substring(0, eq) to token.substring(eq + 1))
            }
        }
        entries.sortBy { it.first }
        for (i in 0 until entries.size) {
            val (key, value) = entries[i]
            require(paramsTokenError("$key=$value") == null) { "bad params token '$key=$value'" }
            require(i == 0 || entries[i - 1].first != key) { "duplicate params key '$key'" }
        }
        return entries.joinToString(";") { (key, value) -> "$key=$value" }
    }

    /** `null` if [token] is a `key=value` token of the `params` grammar (REQ-T-5), else a reason. */
    internal fun paramsTokenError(token: String): String? {
        val eq = token.indexOf('=')
        if (eq < 0) return "params token '$token' has no '='"
        val key = token.substring(0, eq)
        val value = token.substring(eq + 1)
        if (key.isEmpty() || value.isEmpty()) return "params token '$token' has an empty key or value"
        if (!PARAMS_KEY.matches(key)) return "params key '$key' does not match [A-Za-z][A-Za-z0-9_]*"
        for (c in value) {
            val code = c.code
            if (code < 0x21 || code > 0x7E || c == ';' || c == '=') {
                return "params value of '$key' has a character outside printable ASCII, or ';' or '='"
            }
        }
        return null
    }

    /** True iff [params] is empty or satisfies the `params` grammar of REQ-T-5. */
    internal fun paramsValid(params: String): Boolean {
        if (params.isEmpty()) return true
        var previousKey: String? = null
        for (token in params.split(';')) {
            if (paramsTokenError(token) != null) return false
            val key = token.substring(0, token.indexOf('='))
            if (previousKey != null && key <= previousKey) return false
            previousKey = key
        }
        return true
    }

    /** `null` if [value] satisfies the grammar of [key] in a trace of [version], else a reason (E05). */
    internal fun valueError(key: String, value: String, version: Int): String? = when (key) {
        "area" -> {
            if (!AREA.matches(value)) {
                "area must be WxL with W and L in 1..$MAX_AREA_SIDE, was '$value'"
            } else {
                val w = value.substringBefore('x').toInt()
                val l = value.substringAfter('x').toInt()
                if (w > MAX_AREA_SIDE || l > MAX_AREA_SIDE) "area side exceeds $MAX_AREA_SIDE: '$value'" else null
            }
        }
        "config_sha256" -> if (HEX64.matches(value)) null else "config_sha256 must be 64 lower-case hex digits"
        "pool_sha256" -> if (HEX64.matches(value)) null else "pool_sha256 must be 64 lower-case hex digits"
        "devices", "duration" ->
            if (COUNT.matches(value)) null else "$key must be 0 or a canonical decimal <= $MAX_COUNT"
        "dt" -> if (value == "1") null else "dt must be 1, was '$value'"
        "generator" -> if (GENERATOR.matches(value)) null else "generator: bad characters or length: '$value'"
        "generator_version" ->
            if (VERSION_TOKEN.matches(value)) null else "generator_version: bad characters or length: '$value'"
        "params" -> if (paramsValid(value)) null else "params: bad grammar or unsorted keys: '$value'"
        "seed" -> if (SEED.matches(value)) null else "seed must be a decimal integer, -decimal, or none: '$value'"
        "rng" -> if (VERSION_TOKEN.matches(value)) null else "rng: bad characters or length: '$value'"
        "source" -> if (SOURCE.matches(value)) null else "source: bad characters or length: '$value'"
        "reach_model" -> if (version == 2 && value in REACH_MODELS) {
            null
        } else {
            "reach_model must be one of $REACH_MODELS, was '$value'"
        }
        else -> "unknown metadata key '$key'"
    }

    /**
     * The metadata lines of [meta] in canonical key order (REQ-T-4): `area`, `config_sha256`,
     * `devices`, `dt`, `duration`, `generator`, `generator_version`, `params`, `pool_sha256`,
     * `reach_model`, `rng`, `seed`, `source`.
     */
    fun metadataLines(meta: TraceMeta): List<String> {
        val lines = ArrayList<String>(13)
        lines.add("area=${meta.area}")
        lines.add("config_sha256=${meta.configSha256}")
        lines.add("devices=${meta.devices}")
        lines.add("dt=${meta.dt}")
        lines.add("duration=${meta.duration}")
        lines.add("generator=${meta.generator}")
        lines.add("generator_version=${meta.generatorVersion}")
        lines.add("params=${meta.params}")
        meta.poolSha256?.let { lines.add("pool_sha256=$it") }
        meta.reachModel?.let { lines.add("reach_model=$it") }
        meta.rng?.let { lines.add("rng=$it") }
        lines.add("seed=${meta.seed}")
        meta.source?.let { lines.add("source=$it") }
        return lines
    }

    /**
     * The bytes of the metadata block given to `kvb1` (REQ-T-14): the metadata lines of [meta],
     * then the column header, each ending in LF.
     */
    fun blockText(meta: TraceMeta): String =
        metadataLines(meta).joinToString("") { "$it\n" } + headerLine(meta.version) + "\n"

    /** The whole canonical text of a trace, starting with the version line (REQ-T-3). */
    fun render(meta: TraceMeta, rows: Iterable<TraceRow>): String {
        checkMeta(meta)
        val sb = StringBuilder(versionLine(meta.version)).append('\n').append(blockText(meta))
        for (row in rows) {
            if (meta.version == 1) {
                require(row.reachCm == null) { "a kvtrace 1 row has no reach_cm" }
                sb.append(row.t).append(',').append(row.id).append(',')
                    .append(row.xCm).append(',').append(row.yCm).append('\n')
            } else {
                requireNotNull(row.reachCm) { "a kvtrace 2 row needs reach_cm" }
                sb.append(row.t).append(',').append(row.id).append(',')
                    .append(row.xCm).append(',').append(row.yCm).append(',').append(row.reachCm).append('\n')
            }
        }
        return sb.toString()
    }

    /** Writes the trace [meta] and [rows] to [path], starting at the version line. */
    fun write(path: Path, meta: TraceMeta, rows: Iterable<TraceRow>) {
        KvTraceWriter(path, meta).use { writer ->
            for (row in rows) {
                if (meta.version == 1) {
                    require(row.reachCm == null) { "a kvtrace 1 row has no reach_cm" }
                    writer.row(row.t, row.id, row.xCm, row.yCm)
                } else {
                    requireNotNull(row.reachCm) { "a kvtrace 2 row needs reach_cm" }
                    writer.row(row.t, row.id, row.xCm, row.yCm, row.reachCm)
                }
            }
        }
    }

    /** Rejects a [TraceMeta] the writer could not render as a valid trace (REQ-T-4, REQ-T-21). */
    fun checkMeta(meta: TraceMeta) {
        require(meta.version == 1 || meta.version == 2) { "version must be 1 or 2, was ${meta.version}" }
        require(meta.areaX in 1..MAX_AREA_SIDE && meta.areaY in 1..MAX_AREA_SIDE) {
            "area must be WxL with W and L in 1..$MAX_AREA_SIDE, was ${meta.areaX}x${meta.areaY}"
        }
        require(HEX64.matches(meta.configSha256)) { "config_sha256 must be 64 lower-case hex digits" }
        require(meta.devices in 0..MAX_COUNT) { "devices must be in 0..$MAX_COUNT, was ${meta.devices}" }
        require(meta.dt == 1) { "dt must be 1, was ${meta.dt}" }
        require(meta.duration in 0..MAX_COUNT) { "duration must be in 0..$MAX_COUNT, was ${meta.duration}" }
        require(GENERATOR.matches(meta.generator)) { "generator: bad characters or length: '${meta.generator}'" }
        require(VERSION_TOKEN.matches(meta.generatorVersion)) {
            "generator_version: bad characters or length: '${meta.generatorVersion}'"
        }
        require(paramsValid(meta.params)) { "params: bad grammar or unsorted keys: '${meta.params}'" }
        require(SEED.matches(meta.seed)) { "seed must be a decimal integer, -decimal, or none: '${meta.seed}'" }
        if (meta.version == 1) {
            require(meta.reachModel == null) { "a kvtrace 1 file must not carry reach_model" }
        } else {
            require(meta.reachModel != null) { "a kvtrace 2 file needs reach_model" }
            require(meta.reachModel in REACH_MODELS) {
                "reach_model must be one of $REACH_MODELS, was '${meta.reachModel}'"
            }
        }
        meta.poolSha256?.let { require(HEX64.matches(it)) { "pool_sha256 must be 64 lower-case hex digits" } }
        meta.rng?.let { require(VERSION_TOKEN.matches(it)) { "rng: bad characters or length: '$it'" } }
        meta.source?.let { require(SOURCE.matches(it)) { "source: bad characters or length: '$it'" } }
    }
}

/**
 * The strict single-pass reader of `kvtrace 1` and `kvtrace 2` (`trace-format.md` §6, REQ-T-15).
 *
 * Bytes are checked against REQ-T-1 while the lines are read; the metadata block and the column
 * header are checked before the first data row; the data rows are checked in file order and each
 * row is passed to the sink only after it has passed every check. The first error wins and is
 * thrown as a [KvTraceException]. The trace is never held in memory: one line is held at a time.
 */
class KvTraceReader {
    /**
     * Reads the trace at [path], passing every row to [sink], and returns its metadata.
     *
     * @throws KvTraceException on the first violation, with the `E<nn>` code and line of REQ-T-15.
     */
    fun read(path: Path, sink: KvRowSink = NO_SINK, onMeta: ((TraceMeta) -> Unit)? = null): TraceMeta =
        Files.newInputStream(path).buffered().use { parse(it, sink, onMeta) }

    /** Reads the trace at [path] and returns the metadata and every row. */
    fun readAll(path: Path): ParsedTrace {
        val rows = ArrayList<TraceRow>()
        val meta = read(
            path,
            KvRowSink { t, id, x, y, reach ->
                rows.add(TraceRow(t, id, x, y, if (reach == KvTrace.NO_REACH) null else reach))
            },
        )
        return ParsedTrace(meta, rows)
    }

    /** Parses the trace in [bytes]; see [read]. */
    fun parse(bytes: ByteArray, sink: KvRowSink = NO_SINK, onMeta: ((TraceMeta) -> Unit)? = null): TraceMeta =
        parse(bytes.inputStream(), sink, onMeta)

    /**
     * Parses the trace of [input]; see [read]. The stream is read to its end.
     *
     * [onMeta] is called with the metadata as soon as the metadata block has been checked and
     * before the first data row; the engine core uses it to size its state (REQ-E-17) and to
     * check the area, the history and the trace version (E20, E22, E27) before any marking.
     */
    fun parse(
        input: InputStream,
        sink: KvRowSink = NO_SINK,
        onMeta: ((TraceMeta) -> Unit)? = null,
    ): TraceMeta {
        val lines = ByteLineReader(input)
        val first = lines.nextLine() ?: throw KvTraceException("E01", 1, "empty file: no final LF")
        val version = when (first) {
            "kvtrace 1" -> 1
            "kvtrace 2" -> 2
            else -> throw KvTraceException("E02", 1, "line 1 must be 'kvtrace 1' or 'kvtrace 2', was '$first'")
        }
        val header = KvTrace.headerLine(version)
        val required = KvTrace.requiredKeys(version)
        val allowed = KvTrace.allowedKeys(version)
        val seen = HashMap<String, String>()
        var lastKey: String? = null

        while (true) {
            val line = lines.nextLine()
            if (line == null) {
                val n = lines.lineNumber + 1
                missingKey(required, seen, n)
                throw KvTraceException("E06", n, "the file ends before the column header")
            }
            val n = lines.lineNumber
            val eq = line.indexOf('=')
            if (eq < 0) {
                if (line.contains(',')) {
                    missingKey(required, seen, n)
                    if (line != header) throw KvTraceException("E06", n, "column header must be '$header', was '$line'")
                    break
                }
                throw KvTraceException("E03", n, "metadata line has no '=': '$line'")
            }
            val key = line.substring(0, eq)
            val value = line.substring(eq + 1)
            if (key !in allowed) {
                throw KvTraceException("E03", n, "metadata key '$key' is not allowed in kvtrace $version")
            }
            if (key in seen) throw KvTraceException("E03", n, "duplicate metadata key '$key'")
            if (lastKey != null && key < lastKey) {
                throw KvTraceException("E03", n, "metadata key '$key' is not in ASCII-ascending order")
            }
            val error = KvTrace.valueError(key, value, version)
            if (error != null) throw KvTraceException("E05", n, error)
            seen[key] = value
            lastKey = key
        }

        val area = seen.getValue("area")
        val meta = TraceMeta(
            areaX = area.substringBefore('x').toInt(),
            areaY = area.substringAfter('x').toInt(),
            configSha256 = seen.getValue("config_sha256"),
            devices = seen.getValue("devices").toInt(),
            duration = seen.getValue("duration").toInt(),
            generator = seen.getValue("generator"),
            generatorVersion = seen.getValue("generator_version"),
            params = seen.getValue("params"),
            seed = seen.getValue("seed"),
            version = version,
            dt = 1,
            poolSha256 = seen["pool_sha256"],
            reachModel = seen["reach_model"],
            rng = seen["rng"],
            source = seen["source"],
        )

        val devices = meta.devices.toLong()
        val duration = meta.duration.toLong()
        onMeta?.invoke(meta)
        val total = devices * duration
        val maxX = 100L * meta.areaX
        val maxY = 100L * meta.areaY
        var rows = 0L
        var prevT = 0L
        var prevId = -1L
        val need = if (version == 1) 4 else 5
        while (true) {
            val line = lines.nextLine() ?: break
            val n = lines.lineNumber
            val fields = line.split(',')
            if (fields.size != need) {
                throw KvTraceException(
                    "E07",
                    n,
                    "a data row has $need comma-separated integers, found ${fields.size} fields",
                )
            }
            val t = canonicalDecimal(fields[0], n)
            val id = canonicalDecimal(fields[1], n)
            val x = canonicalDecimal(fields[2], n)
            val y = canonicalDecimal(fields[3], n)
            val reach = if (version == 2) canonicalDecimal(fields[4], n) else KvTrace.NO_REACH.toLong()
            if (rows >= total) throw KvTraceException("E12", n, "data continues after the expected last row")
            if (t < 1 || t > duration) throw KvTraceException("E08", n, "t=$t is outside 1..$duration")
            if (rows > 0 && (t < prevT || (t == prevT && id <= prevId))) {
                throw KvTraceException(
                    "E08",
                    n,
                    "rows are not in ascending (t, id) order: ($prevT,$prevId) then ($t,$id)",
                )
            }
            if (id >= devices) throw KvTraceException("E10", n, "id $id >= devices $devices")
            val expectedT = rows / devices + 1
            val expectedId = rows % devices
            if (t != expectedT || id != expectedId) {
                throw KvTraceException(
                    "E09",
                    n,
                    "missing row: expected (t=$expectedT, id=$expectedId), found (t=$t, id=$id)",
                )
            }
            if (x > maxX || y > maxY) {
                throw KvTraceException("E11", n, "x_cm=$x, y_cm=$y outside the area ($maxX x $maxY cm)")
            }
            if (version == 2 && reach > KvTrace.MAX_REACH_CM) {
                throw KvTraceException("E13", n, "reach_cm=$reach > ${KvTrace.MAX_REACH_CM}")
            }
            sink.row(t.toInt(), id.toInt(), x.toInt(), y.toInt(), if (version == 2) reach.toInt() else KvTrace.NO_REACH)
            prevT = t
            prevId = id
            rows++
        }
        if (rows < total) {
            throw KvTraceException("E09", lines.lineNumber + 1, "the trace has $rows rows, expected $total")
        }
        return meta
    }

    private fun missingKey(required: List<String>, seen: Map<String, String>, line: Int) {
        val missing = required.firstOrNull { it !in seen }
        if (missing != null) throw KvTraceException("E04", line, "missing required metadata key '$missing'")
    }

    /**
     * A canonical decimal integer of REQ-T-7 (`0` or `[1-9][0-9]*`), as a `Long`. A value of more
     * than 18 digits saturates to `Long.MAX_VALUE`: it is syntactically canonical and out of range
     * of every field, so the range check that follows reports E08, E10, E11 or E13.
     */
    private fun canonicalDecimal(field: String, line: Int): Long {
        var bad = field.isEmpty() || (field.length > 1 && field[0] == '0')
        if (!bad) {
            for (c in field) {
                if (c < '0' || c > '9') {
                    bad = true
                    break
                }
            }
        }
        if (bad) throw KvTraceException("E07", line, "not a canonical decimal integer: '$field'")
        return if (field.length > 18) Long.MAX_VALUE else field.toLong()
    }

    companion object {
        /** A sink that discards every row. */
        val NO_SINK: KvRowSink = KvRowSink { _, _, _, _, _ -> }
    }

    /**
     * Reads bytes, LF-terminated lines of REQ-T-1: only 0x0A, 0x20 and 0x21–0x7E, no CR, a final
     * LF. Line numbers are 1-based; the first offending byte is E01 on its line, and a last line
     * without LF is E01 on that line.
     */
    private class ByteLineReader(private val input: InputStream) {
        private val buffer = ByteArray(1 shl 16)
        private var pos = 0
        private var limit = 0
        private var eof = false
        var lineNumber = 0
            private set

        fun nextLine(): String? {
            if (eof && pos >= limit) return null
            val sb = StringBuilder()
            while (true) {
                if (pos >= limit) {
                    val read = input.read(buffer)
                    if (read <= 0) {
                        eof = true
                        pos = 0
                        limit = 0
                        if (sb.isNotEmpty()) {
                            throw KvTraceException("E01", lineNumber + 1, "the file does not end with LF")
                        }
                        return null
                    }
                    limit = read
                    pos = 0
                }
                val b = buffer[pos++].toInt() and 0xFF
                if (b == 0x0A) {
                    lineNumber++
                    return sb.toString()
                }
                if (b == 0x0D) throw KvTraceException("E01", lineNumber + 1, "CR (0x0D)")
                if (b < 0x20 || b > 0x7E) {
                    throw KvTraceException("E01", lineNumber + 1, "byte 0x${b.toString(16)} is not ASCII text")
                }
                sb.append(b.toChar())
            }
        }
    }
}

/**
 * The streaming writer of `kvtrace 1` and `kvtrace 2`.
 *
 * The constructor writes the version line, the metadata lines in canonical order and the column
 * header; [row] writes one data row; [close] checks that the trace has exactly `devices × duration`
 * rows. A row out of canonical order, out of the area, a `reach_cm` on a `kvtrace 1` row or a
 * missing `reach_cm` on a `kvtrace 2` row is rejected with `IllegalArgumentException`, so that the
 * writer can only produce a trace its own reader accepts.
 */
class KvTraceWriter(path: Path, val meta: TraceMeta) : Closeable {
    private val writer: BufferedWriter
    private val total: Long = meta.devices.toLong() * meta.duration.toLong()
    private var rows = 0L

    init {
        KvTrace.checkMeta(meta)
        writer = Files.newBufferedWriter(
            path,
            StandardCharsets.US_ASCII,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        )
        writer.write(KvTrace.versionLine(meta.version) + "\n")
        writer.write(KvTrace.blockText(meta))
    }

    /** Writes a `kvtrace 1` row. */
    fun row(t: Int, id: Int, xCm: Int, yCm: Int) = writeRow(t, id, xCm, yCm, KvTrace.NO_REACH)

    /** Writes a `kvtrace 2` row with its `reach_cm`. */
    fun row(t: Int, id: Int, xCm: Int, yCm: Int, reachCm: Int) = writeRow(t, id, xCm, yCm, reachCm)

    private fun writeRow(t: Int, id: Int, xCm: Int, yCm: Int, reachCm: Int) {
        require(meta.devices > 0 && meta.duration > 0) { "the trace has an empty data block" }
        check(rows < total) { "more than $total rows" }
        val expectedT = (rows / meta.devices + 1).toInt()
        val expectedId = (rows % meta.devices).toInt()
        require(t == expectedT && id == expectedId) {
            "row $rows must be t=$expectedT, id=$expectedId, was t=$t, id=$id"
        }
        require(xCm >= 0 && xCm.toLong() <= 100L * meta.areaX) { "x_cm=$xCm outside 0..${100L * meta.areaX}" }
        require(yCm >= 0 && yCm.toLong() <= 100L * meta.areaY) { "y_cm=$yCm outside 0..${100L * meta.areaY}" }
        if (meta.version == 1) {
            require(reachCm == KvTrace.NO_REACH) { "a kvtrace 1 row has no reach_cm" }
            writer.write("$t,$id,$xCm,$yCm\n")
        } else {
            require(reachCm in 0..KvTrace.MAX_REACH_CM) { "reach_cm $reachCm outside 0..${KvTrace.MAX_REACH_CM}" }
            writer.write("$t,$id,$xCm,$yCm,$reachCm\n")
        }
        rows++
    }

    /**
     * Flushes and closes the file; throws `IllegalStateException` if fewer than
     * `devices × duration` rows were written.
     */
    override fun close() {
        writer.flush()
        writer.close()
        check(rows == total) { "the trace has $rows rows, expected $total" }
    }
}
