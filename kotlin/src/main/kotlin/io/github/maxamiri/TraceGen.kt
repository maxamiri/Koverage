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
 * A failure of the trace-generator CLI `traceGen`: printed as one stderr line `E<nn>: <detail>` and
 * exit code 2 (G4). [code] is `E01` (usage), `E02` (the configuration
 * line) or `E03` (the output file); `spec/` defines no generator error codes, only the `E` prefix.
 */
class TraceGenException(val code: String, detail: String) : Exception(detail)

/**
 * The Kotlin trace generators (the `generators/` chapters): the existing model classes driven
 * by the streams of `prng.md`.
 *
 * A generator line is the `simulation_configs.csv` line (12 or 13 fields, `trace-format.md`
 * REQ-T-10). The trace of [line] has `devices = carCount`, `duration = duration`, `dt = 1`,
 * `generator = mobility`, and the metadata of the `generators/` chapters §6:
 *
 * - one stream `seed(seed64, k)` per device `k` (REQ-P-1), 2 draws for the initial
 *   position (`x = W·u`, then `y = H·u`), the model constructed on the same stream (0 draws for
 *   RandomWaypoint and Enterprise, 2 for RandomDirection, the draws of its chapter for
 *   GaussMarkov, Boundless and SmoothRandom), then `t = 1…T` with the model's
 *   `move` called for every car in id order; `rng = xoshiro256starstar-1.0` (REQ-P-3) and
 *   `generator_version = 2.1.0` (RandomWaypoint) or `2.2.0` (RandomDirection, Enterprise,
 *   GaussMarkov, Boundless, SmoothRandom).
 */
object KvTraceGen {
    /** The `rng` metadata of a generator trace (`prng.md` REQ-P-3). */
    const val RNG = "xoshiro256starstar-1.0"

    /**
     * `generator_version` of the generator [model] (`trace-format.md` REQ-T-4): `2.1.0` for RandomWaypoint (no `sin`/`cos`), `2.2.0` for the five generators that
     * call `StrictMath.sin`/`cos` (RandomDirection, Enterprise, GaussMarkov, Boundless,
     * SmoothRandom).
     */
    fun generatorVersion(model: String): String = when (model) {
        "RandomWaypoint" -> "2.1.0"
        "RandomDirection", "Enterprise", "GaussMarkov", "Boundless", "SmoothRandom" -> "2.2.0"
        else -> throw IllegalArgumentException("Unsupported mobility model")
    }

    /**
     * Parses a generator line (`trace-format.md` REQ-T-10): 12 or 13 trimmed fields of the
     * `simulation_configs.csv` grammar, validated by [SimulationConfig] (so `radius`, `history`
     * and `logFile` are validated and not used). The 13th column `modelParams` is parsed into
     * [SimulationConfig.modelParams]; the parameterised models `GaussMarkov`, `Boundless` and
     * `SmoothRandom` take the keys of their chapters §2, and the other three models take none
     * (a non-empty 13th column for them is refused).
     */
    fun config(line: String): SimulationConfig {
        val f = KvTrace.configFields(line)
        val modelParams = ModelParams.parse(if (f.size > 12) f[12] else "")
        require(f[5] in T010_MODELS || modelParams.isEmpty()) {
            "modelParams must be empty for ${f[5]}, was '${f[12]}'"
        }
        return SimulationConfig(
            carCount = f[0].toInt(),
            area = Area(f[1].toInt(), f[2].toInt()),
            duration = f[3].toInt(),
            radius = f[4].toDouble(),
            mobilityModelType = f[5],
            tripMinSpeed = f[6].toDouble(),
            tripMaxSpeed = f[7].toDouble(),
            waitTime = f[8].toInt(),
            seed = f[9].toLong(),
            history = f[10].toInt(),
            logFile = f[11],
            modelParams = modelParams,
        )
    }

    /**
     * The metadata of the trace of [line] ([cfg]): `generator_version`, `params`, `config_sha256`
     * and `rng` per the `generators/` chapters §6.
     */
    fun meta(line: String, cfg: SimulationConfig): TraceMeta = TraceMeta(
        areaX = cfg.area.width,
        areaY = cfg.area.height,
        configSha256 = KvTrace.configSha256(line),
        devices = cfg.carCount,
        duration = cfg.duration,
        generator = cfg.mobilityModelType,
        generatorVersion = generatorVersion(cfg.mobilityModelType),
        params = KvTrace.paramsString(line),
        seed = cfg.seed.toString(),
        rng = RNG,
    )

    /**
     * The trace of [line] (the streams of `prng.md`) written to [out].
     * The file is removed again if generation fails (no output file on error).
     */
    fun generate(line: String, out: Path): TraceMeta {
        val cfg = config(line)
        val meta = meta(line, cfg)
        try {
            KvTraceWriter(out, meta).use { writer ->
                forEachRow(cfg) { row -> writer.row(row.t, row.id, row.xCm, row.yCm) }
            }
        } catch (e: Exception) {
            if (Files.isRegularFile(out)) Files.deleteIfExists(out)
            throw e
        }
        return meta
    }

    /**
     * The trace of [line] in memory: its metadata and its rows. The rows are the same rows, in the
     * same order, as [generate] writes (the same bytes through [KvTrace.render]).
     */
    fun generateRows(line: String): ParsedTrace {
        val cfg = config(line)
        val meta = meta(line, cfg)
        val rows = ArrayList<TraceRow>(cfg.carCount * cfg.duration)
        forEachRow(cfg) { rows.add(it) }
        return ParsedTrace(meta, rows)
    }

    /**
     * The draw order of a run: per device, two draws for the initial
     * position (`x = W·u`, then `y = H·u`), then the model constructed on the same stream (its
     * constructor draws, if any); then for `t = 1…T` every car is moved in id order and a row is
     * emitted for every id in ascending order.
     */
    private fun forEachRow(cfg: SimulationConfig, emit: (TraceRow) -> Unit) {
        val cars = ArrayList<Car>(cfg.carCount)
        // One stream seed(seed64, k) per device (REQ-P-1).
        for (i in 0 until cfg.carCount) {
            val rng: Rng = StreamRng(seed(cfg.seed, i.toLong()))
            val x = rng.nextDouble(cfg.area.width.toDouble())
            val y = rng.nextDouble(cfg.area.height.toDouble())
            cars.add(Car(i, Point(x, y), makeModel(cfg, rng)))
        }
        for (t in 1..cfg.duration) {
            for (car in cars) car.move()
            for (car in cars) {
                emit(TraceRow(t, car.id, KvTrace.toCm(car.position.x), KvTrace.toCm(car.position.y)))
            }
        }
    }
}

/**
 * The model of [cfg] on the stream [rng]. `GaussMarkov`, `Boundless`, `SmoothRandom`
 * take the `modelParams` keys of their generator chapters §2 and reject an unknown key (the
 * `generators/` chapters §2).
 * @throws IllegalArgumentException for a model name other than `RandomWaypoint`,
 *   `RandomDirection`, `Enterprise`, `GaussMarkov`, `Boundless` or `SmoothRandom`, and for a
 *   parameter key, value or constraint of the chapters of the parameterised models §2.
 */
fun makeModel(
    cfg: SimulationConfig,
    rng: Rng,
): MobilityModel = when (cfg.mobilityModelType) {
    "RandomWaypoint" -> RandomWaypoint(
        cfg.area,
        cfg.tripMinSpeed,
        cfg.tripMaxSpeed,
        cfg.waitTime,
        rng,
    )
    "RandomDirection" -> RandomDirection(
        cfg.area,
        cfg.tripMinSpeed,
        cfg.tripMaxSpeed,
        cfg.waitTime,
        rng,
    )
    "Enterprise" -> Enterprise(
        cfg.area,
        cfg.tripMinSpeed,
        cfg.tripMaxSpeed,
        cfg.waitTime,
        rng,
    )
    "GaussMarkov" -> {
        val p = cfg.modelParams
        ModelParams.checkKeys(p, GAUSS_MARKOV_KEYS, "GaussMarkov")
        GaussMarkov(
            cfg.area,
            rng,
            alpha = ModelParams.double(p, "alpha", 0.75),
            meanSpeed = ModelParams.double(p, "meanSpeed", 10.0),
            velocityStdDev = ModelParams.double(p, "velocityStdDev", 2.0),
            meanDirectionDeg = ModelParams.optionalDouble(p, "meanDirectionDeg"),
        )
    }
    "Boundless" -> {
        val p = cfg.modelParams
        ModelParams.checkKeys(p, BOUNDLESS_KEYS, "Boundless")
        Boundless(
            cfg.area,
            rng,
            cfg.tripMinSpeed,
            cfg.tripMaxSpeed,
            maxAccel = ModelParams.double(p, "maxAccel", 1.5),
            maxTurn = ModelParams.double(p, "maxTurn", 1.5707963267948966),
        )
    }
    "SmoothRandom" -> {
        val p = cfg.modelParams
        ModelParams.checkKeys(p, SMOOTH_RANDOM_KEYS, "SmoothRandom")
        SmoothRandom(
            cfg.area,
            rng,
            cfg.tripMaxSpeed,
            preferredSpeeds = ModelParams.parsePrefSpeeds(p["prefSpeeds"] ?: "", cfg.tripMaxSpeed),
            maxAccel = ModelParams.double(p, "maxAccel", 1.0),
            minAccel = ModelParams.double(p, "minAccel", -1.0),
            speedChangeRate = ModelParams.double(p, "speedChangeRate", 1.0 / 60.0),
            directionChangeRate = ModelParams.double(p, "directionChangeRate", 1.0 / 60.0),
            curveTimeMin = ModelParams.double(p, "curveTimeMin", 2.0),
            curveTimeMax = ModelParams.double(p, "curveTimeMax", 10.0),
        )
    }
    else -> throw IllegalArgumentException("Unsupported mobility model")
}

/** The models of the chapters of the parameterised models: they take the `modelParams` column. */
private val T010_MODELS = setOf("GaussMarkov", "Boundless", "SmoothRandom")

/** The `modelParams` keys of `generators/gauss-markov.md` §2. */
private val GAUSS_MARKOV_KEYS = setOf("alpha", "meanSpeed", "velocityStdDev", "meanDirectionDeg")

/** The `modelParams` keys of `generators/boundless.md` §2. */
private val BOUNDLESS_KEYS = setOf("maxAccel", "maxTurn")

/** The `modelParams` keys of `generators/smooth-random.md` §2. */
private val SMOOTH_RANDOM_KEYS = setOf(
    "prefSpeeds",
    "maxAccel",
    "minAccel",
    "speedChangeRate",
    "directionChangeRate",
    "curveTimeMin",
    "curveTimeMax",
)

/**
 * The `traceGen` CLI: `fun main(args: Array<String>)`.
 *
 * Exactly the options `--line "<csv line>"` and `--out <path>` (each once, in any order; `-` is
 * stdout). Exit 0 after
 * printing one line `wrote <path> rows=<N*T> config_sha256=<hex>`; exit 2 on any error with one
 * stderr line starting `E` and no output file.
 */
fun main(args: Array<String>) {
    exitProcess(TraceGenCli.run(args, System.out, System.err))
}

/** The argument handling of the `traceGen` CLI; [run] returns the exit code (0 or 2). */
internal object TraceGenCli {
    /**
     * Runs the CLI on [args]. [out] receives the `wrote …` line and, for `--out -`, the trace
     * bytes; [err] receives the one error line (`E01` usage, `E02` the line, `E03` the output file).
     */
    fun run(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        return try {
            val parsed = parse(args)
            val line = parsed.first
            val outPath = parsed.second
            val cfg = KvTraceGen.config(line)
            val meta = KvTraceGen.meta(line, cfg)
            val rows = cfg.carCount.toLong() * cfg.duration
            if (outPath == "-") {
                val tmp = Files.createTempFile("kvtrace", ".kvt")
                try {
                    KvTraceGen.generate(line, tmp)
                    Files.newInputStream(tmp).use { input -> input.copyTo(out) }
                } finally {
                    Files.deleteIfExists(tmp)
                }
                out.flush()
                err.println("wrote - rows=$rows config_sha256=${meta.configSha256}")
            } else {
                KvTraceGen.generate(line, Path.of(outPath))
                out.println("wrote $outPath rows=$rows config_sha256=${meta.configSha256}")
            }
            0
        } catch (e: TraceGenException) {
            err.println("${e.code}: ${e.message}")
            2
        } catch (e: InvalidPathException) {
            err.println("E03: ${e.message}")
            2
        } catch (e: IllegalArgumentException) {
            err.println("E02: ${e.message}")
            2
        } catch (e: IOException) {
            err.println("E03: ${e.message}")
            2
        }
    }

    /** The two values of the options: the line and the output path (E01). */
    private fun parse(args: Array<String>): Pair<String, String> {
        var line: String? = null
        var outPath: String? = null
        var i = 0
        while (i < args.size) {
            when (val option = args[i]) {
                "--line" -> {
                    if (line != null) throw TraceGenException("E01", "option --line given twice")
                    if (i + 1 >= args.size) throw TraceGenException("E01", "missing value for --line")
                    line = args[i + 1]
                    i += 2
                }
                "--out" -> {
                    if (outPath != null) throw TraceGenException("E01", "option --out given twice")
                    if (i + 1 >= args.size) throw TraceGenException("E01", "missing value for --out")
                    outPath = args[i + 1]
                    i += 2
                }
                else -> throw TraceGenException("E01", "unknown option '$option'")
            }
        }
        if (line == null) throw TraceGenException("E01", "missing --line")
        if (outPath == null) throw TraceGenException("E01", "missing --out")
        return Pair(line, outPath)
    }
}
