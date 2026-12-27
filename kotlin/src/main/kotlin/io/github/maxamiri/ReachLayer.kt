// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.floor
import kotlin.math.sqrt

/** The `LN10` of `prng.md` DEF-P-10 (the double nearest ln 10), as a bit pattern. */
private val LN10_BITS = Double.fromBits(0x40026BB1BBB55516L)

/**
 * A failure of the reach layer (`range-models.md` §5): an unknown sampled range model, a parameter
 * that is missing or outside its constraint (REQ-R-3), or an input trace the layer cannot use.
 */
class ReachLayerException(detail: String) : Exception(detail)

/**
 * A sampled range model as the reach layer evaluates it (`range-models.md` §5.1): one reach `R`
 * in metres for a (device, step), drawn from the device's reach stream `seed(seed, 2^63 + k)`
 * (`prng.md` REQ-P-1), or — when [isDeterministic] — the constant [constantReach] of a
 * deterministic model, which consumes no draw (REQ-R-2).
 */
sealed class ReachSampler {
    /** The model name of `range-models.md` REQ-R-1 (`QuasiUnitDisk`, `LogDistance`, …). */
    abstract val name: String

    /** True iff the model consumes no random draw (REQ-R-2); the reach is then [constantReach]. */
    abstract val isDeterministic: Boolean

    /** The reach in metres of a deterministic model, or null for a sampled model. */
    abstract val constantReach: Double?

    /** One reach in metres, the draw of `range-models.md` §5.1 from [stream]. */
    abstract fun sample(stream: Xoshiro256StarStar): Double
}

/**
 * `QuasiUnitDisk` (DEF-R-3): `R = rOuter` if `u < annulusProbability`, else `rInner`.
 *
 * Deterministic iff `annulusProbability ∈ {0, 1}` or `rInner = rOuter` (REQ-R-2): `p = 1` and
 * `rInner = rOuter` give `rOuter`, `p = 0` gives `rInner`.
 */
private class QuasiUnitDiskSampler(
    private val rOuter: Double,
    private val rInner: Double,
    private val annulusProbability: Double,
) : ReachSampler() {
    override val name: String
        get() = "QuasiUnitDisk"

    override val isDeterministic: Boolean =
        annulusProbability == 0.0 || annulusProbability == 1.0 || rInner == rOuter

    override val constantReach: Double? =
        if (!isDeterministic) {
            null
        } else if (rInner == rOuter || annulusProbability == 1.0) {
            rOuter
        } else {
            rInner
        }

    override fun sample(stream: Xoshiro256StarStar): Double {
        val u = stream.uniform01()
        return if (u < annulusProbability) rOuter else rInner
    }
}

/**
 * `LogDistance` and `Industrial24` (DEF-R-4, DEF-R-6) and the log-normal shadowing sampler of
 * `range-models.md` §5.1: one standard normal `z` (`prng.md` DEF-P-6), then
 * `R = r50 · expFixed(((0.0 − σ·z) / (10·n)) · LN10)`.
 *
 * Deterministic iff `shadowingSigmaDb = 0` (REQ-R-2): the reach is then `r50` of the closed form.
 */
private class ShadowingSampler(
    override val name: String,
    plAt1mDb: Double,
    private val pathLossExponent: Double,
    private val shadowingSigmaDb: Double,
    txPowerDbm: Double,
    sensitivityDbm: Double,
    private val d0: Double,
) : ReachSampler() {
    /** `e` of §5.1: `(γ − plAt1mDb) / (10.0 · n)` with `γ = txPowerDbm − sensitivityDbm`. */
    private val e: Double = ((txPowerDbm - sensitivityDbm) - plAt1mDb) / (10.0 * pathLossExponent)

    /** `r50 = d0 · expFixed(e · LN10)`. */
    private val r50: Double = d0 * exp10(e)

    override val isDeterministic: Boolean = shadowingSigmaDb == 0.0

    override val constantReach: Double? = if (isDeterministic) r50 else null

    override fun sample(stream: Xoshiro256StarStar): Double {
        val z = stream.normal()
        val a = shadowingSigmaDb * z
        val tt = (0.0 - a) / (10.0 * pathLossExponent)
        return r50 * exp10(tt)
    }
}

/**
 * `Fading` (DEF-R-5), always random: one normal pair `(z1, z2)` (`prng.md` DEF-P-5), then
 * `G = (s1 + z1/s2)² + (z2/s2)²` and `R = r50 · expFixed(logFixed(G) / n)` (§5.1).
 */
private class FadingSampler(
    plAt1mDb: Double,
    private val pathLossExponent: Double,
    kFactorDb: Double?,
    txPowerDbm: Double,
    sensitivityDbm: Double,
) : ReachSampler() {
    override val name: String
        get() = "Fading"

    override val isDeterministic: Boolean
        get() = false

    override val constantReach: Double?
        get() = null

    /** `K = 0` without `kFactorDb`, else `expFixed((kFactorDb / 10.0) · LN10)` (§5.1). */
    private val k: Double = if (kFactorDb == null) 0.0 else exp10(kFactorDb / 10.0)

    private val s1: Double = sqrt(k / (k + 1.0))

    private val s2: Double = sqrt(2.0 * (k + 1.0))

    /** `r50 = expFixed(((γ − plAt1mDb) / (10.0 · n)) · LN10)`, with `d0 = 1` (DEF-R-5). */
    private val r50: Double = exp10(((txPowerDbm - sensitivityDbm) - plAt1mDb) / (10.0 * pathLossExponent))

    override fun sample(stream: Xoshiro256StarStar): Double {
        val pair = stream.normalPair()
        val o = pair.first / s2
        val p = pair.second / s2
        val q = s1 + o
        val g = q * q + p * p
        return r50 * expFixed(logFixed(g) / pathLossExponent)
    }
}

/**
 * The reach layer of `range-models.md` §5 (DEF-R-8): the function that turns a `kvtrace 1` trace
 * into a `kvtrace 2` trace for a sampled range model and its parameters (REQ-R-10, REQ-R-11).
 *
 * For device `k` the reach stream is `seed(seed, 2^63 + k)` (`prng.md` REQ-P-1); its draws are
 * taken in the order `t = 1 … T` and written to the column `reach_cm` as
 * `min(10^8, max(0, floor(100.0 · R)))`. Positions are not changed; the layer consumes no draw
 * other than those of the reach streams.
 */
object ReachLayer {
    /**
     * The sampled range model [name] (REQ-R-1) with its parameters [params] (`key=value` tokens
     * separated by `;`), validated by REQ-R-3. The message of a [ReachLayerException] names the
     * key at fault.
     */
    fun model(name: String, params: String): ReachSampler {
        val map = parseParams(name, params)
        return when (name) {
            "QuasiUnitDisk" -> quasiUnitDisk(map)
            "LogDistance" -> logDistance(map)
            "Fading" -> fading(map)
            "Industrial24" -> industrial24(map)
            else -> throw ReachLayerException("unknown sampled range model '$name'")
        }
    }

    /**
     * Applies the reach layer: reads the `kvtrace 1` trace [inTrace], whose metadata seed MUST be
     * [seed], and writes the `kvtrace 2` trace [out] (the metadata of the input plus
     * `reach_model=<model>`). Returns the metadata of the trace written; on a failure [out] is
     * removed again.
     */
    fun apply(inTrace: Path, out: Path, rangeModel: String, rangeParams: String, seed: Long): TraceMeta {
        val sampler = model(rangeModel, rangeParams)
        var writer: KvTraceWriter? = null
        var outMeta: TraceMeta? = null
        var streams: Array<Xoshiro256StarStar>? = null
        try {
            KvTraceReader().read(
                inTrace,
                KvRowSink { t, id, x, y, _ ->
                    val w = writer ?: throw ReachLayerException("a data row before the metadata")
                    val reachCm = if (sampler.isDeterministic) {
                        toReachCm(requireNotNull(sampler.constantReach))
                    } else {
                        toReachCm(sampler.sample(requireNotNull(streams)[id]))
                    }
                    w.row(t, id, x, y, reachCm)
                },
            ) { meta ->
                if (meta.version != 1) {
                    throw ReachLayerException(
                        "the reach layer turns a kvtrace 1 trace into a kvtrace 2 trace, was kvtrace ${meta.version}",
                    )
                }
                if (meta.seed == "none") {
                    throw ReachLayerException("the reach layer needs an integer trace seed, was 'none'")
                }
                val traceSeed = meta.seed.toLongOrNull()
                    ?: throw ReachLayerException("the reach layer needs an integer trace seed, was '${meta.seed}'")
                if (traceSeed != seed) {
                    throw ReachLayerException("the reach layer seed $seed is not the trace seed ${meta.seed}")
                }
                val meta2 = meta.copy(version = 2, reachModel = sampler.name)
                outMeta = meta2
                writer = KvTraceWriter(out, meta2)
                if (!sampler.isDeterministic) {
                    streams = Array(meta.devices) { k -> seed(seed, Long.MIN_VALUE + k) }
                }
            }
            writer?.close()
            writer = null
        } catch (e: Exception) {
            try {
                writer?.close()
            } catch (_: Exception) {
                // the primary error wins
            }
            Files.deleteIfExists(out)
            throw e
        }
        return outMeta ?: throw ReachLayerException("the reach layer: the trace has no metadata")
    }

    /** `reach_cm = min(10^8, max(0, floor(100.0 · R)))` (DEF-R-8). */
    private fun toReachCm(reachM: Double): Int {
        val cm = floor(100.0 * reachM)
        return when {
            cm <= 0.0 -> 0
            cm >= KvTrace.MAX_REACH_CM.toDouble() -> KvTrace.MAX_REACH_CM
            else -> cm.toInt()
        }
    }

    /** The `key=value` tokens of a `params` string (`trace-format.md` REQ-T-5). */
    private fun parseParams(model: String, params: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        if (params.isEmpty()) return map
        for (token in params.split(';')) {
            val eq = token.indexOf('=')
            if (eq <= 0 || eq == token.length - 1) {
                throw ReachLayerException("$model: range parameter '$token' is not key=value")
            }
            val key = token.substring(0, eq)
            if (map.containsKey(key)) throw ReachLayerException("$model: parameter '$key' given twice")
            map[key] = token.substring(eq + 1)
        }
        return map
    }

    /** Rejects a parameter of [map] that is not in [allowed] (REQ-R-3: an unknown key is an error). */
    private fun checkKeys(model: String, map: Map<String, String>, allowed: Set<String>) {
        for (key in map.keys) {
            if (key !in allowed) throw ReachLayerException("$model: unknown parameter '$key'")
        }
    }

    /** The finite number [raw] of parameter [key], or a [ReachLayerException] naming the key. */
    private fun number(model: String, key: String, raw: String): Double {
        val value = raw.toDoubleOrNull()
        if (value == null || !value.isFinite()) {
            throw ReachLayerException("$model: parameter '$key' is not a finite number, was '$raw'")
        }
        return value
    }

    /** The required number [key] of [map]. */
    private fun requiredNumber(model: String, map: Map<String, String>, key: String): Double {
        val raw = map[key] ?: throw ReachLayerException("$model: missing parameter '$key'")
        return number(model, key, raw)
    }

    /** The number [key] of [map], or [default] when the key is absent. */
    private fun optionalNumber(model: String, map: Map<String, String>, key: String, default: Double): Double {
        val raw = map[key] ?: return default
        return number(model, key, raw)
    }

    /** `QuasiUnitDisk` of DEF-R-3 (REQ-R-3: `rOuter > 0`, `rInner ∈ [0, rOuter]`, `p ∈ [0, 1]`). */
    private fun quasiUnitDisk(map: Map<String, String>): ReachSampler {
        val model = "QuasiUnitDisk"
        checkKeys(model, map, setOf("annulusProbability", "rInner", "rOuter"))
        val rOuter = requiredNumber(model, map, "rOuter")
        if (rOuter <= 0.0) throw ReachLayerException("$model: parameter 'rOuter' must be > 0, was $rOuter")
        val rInner = if (map.containsKey("rInner")) number(model, "rInner", map.getValue("rInner")) else rOuter / 2.0
        if (rInner < 0.0 || rInner > rOuter) {
            throw ReachLayerException(
                "$model: parameter 'rInner' must be in [0, rOuter], was $rInner with rOuter $rOuter",
            )
        }
        val p = optionalNumber(model, map, "annulusProbability", 0.5)
        if (p < 0.0 || p > 1.0) {
            throw ReachLayerException("$model: parameter 'annulusProbability' must be in [0, 1], was $p")
        }
        return QuasiUnitDiskSampler(rOuter, rInner, p)
    }

    /** `LogDistance` of DEF-R-4 (REQ-R-3: `n > 0`, `σ ≥ 0`, `d0 > 0`). */
    private fun logDistance(map: Map<String, String>): ReachSampler {
        val model = "LogDistance"
        checkKeys(
            model,
            map,
            setOf("d0", "pathLossExponent", "plAt1mDb", "sensitivityDbm", "shadowingSigmaDb", "txPowerDbm"),
        )
        val plAt1mDb = requiredNumber(model, map, "plAt1mDb")
        val n = requiredNumber(model, map, "pathLossExponent")
        checkExponent(model, n)
        val sigma = requiredNumber(model, map, "shadowingSigmaDb")
        if (sigma < 0.0) {
            throw ReachLayerException("$model: parameter 'shadowingSigmaDb' must be >= 0, was $sigma")
        }
        val d0 = optionalNumber(model, map, "d0", 1.0)
        if (d0 <= 0.0) throw ReachLayerException("$model: parameter 'd0' must be > 0, was $d0")
        val tx = optionalNumber(model, map, "txPowerDbm", 0.0)
        val sensitivity = optionalNumber(model, map, "sensitivityDbm", -96.0)
        return ShadowingSampler(model, plAt1mDb, n, sigma, tx, sensitivity, d0)
    }

    /** `Fading` of DEF-R-5 (REQ-R-3: `n > 0`, `kFactorDb ≥ 0`). */
    private fun fading(map: Map<String, String>): ReachSampler {
        val model = "Fading"
        checkKeys(model, map, setOf("kFactorDb", "pathLossExponent", "plAt1mDb", "sensitivityDbm", "txPowerDbm"))
        val plAt1mDb = requiredNumber(model, map, "plAt1mDb")
        val n = requiredNumber(model, map, "pathLossExponent")
        checkExponent(model, n)
        val kFactorDb = if (map.containsKey("kFactorDb")) {
            number(model, "kFactorDb", map.getValue("kFactorDb"))
        } else {
            null
        }
        if (kFactorDb != null && kFactorDb < 0.0) {
            throw ReachLayerException("$model: parameter 'kFactorDb' must be >= 0, was $kFactorDb")
        }
        val tx = optionalNumber(model, map, "txPowerDbm", 0.0)
        val sensitivity = optionalNumber(model, map, "sensitivityDbm", -96.0)
        return FadingSampler(plAt1mDb, n, kFactorDb, tx, sensitivity)
    }

    /**
     * `Industrial24` of DEF-R-6: the `LogDistance` sampler with the measured parameters of
     * Jaeckel et al. 2019, Table II: `n = PLε/10`, `plAt1mDb = PLµ + PLγ·log10(f)`,
     * `σ = PLσ + SFδ·log10(f)`, `log10(f) = logFixed(f)/LN10`.
     */
    private fun industrial24(map: Map<String, String>): ReachSampler {
        val model = "Industrial24"
        checkKeys(model, map, setOf("frequencyGhz", "scenario", "sensitivityDbm", "txPowerDbm"))
        val scenario = map["scenario"] ?: throw ReachLayerException("$model: missing parameter 'scenario'")
        val c = when (scenario) {
            "los" -> doubleArrayOf(36.3, 19.5, 18.3, 1.8, -0.3)
            "nlos" -> doubleArrayOf(29.1, 25.4, 24.1, 1.15, 3.15)
            else -> throw ReachLayerException("$model: parameter 'scenario' must be los or nlos, was '$scenario'")
        }
        val frequency = optionalNumber(model, map, "frequencyGhz", 2.4)
        if (frequency <= 0.0) throw ReachLayerException("$model: parameter 'frequencyGhz' must be > 0, was $frequency")
        val tx = optionalNumber(model, map, "txPowerDbm", 0.0)
        val sensitivity = optionalNumber(model, map, "sensitivityDbm", -96.0)
        val log10f = logFixed(frequency) / LN10_BITS
        val plAt1mDb = c[0] + c[1] * log10f
        val n = c[2] / 10.0
        val sigma = c[3] + c[4] * log10f
        return ShadowingSampler(model, plAt1mDb, n, sigma, tx, sensitivity, 1.0)
    }

    /** `pathLossExponent > 0` (REQ-R-3). */
    private fun checkExponent(model: String, n: Double) {
        if (n <= 0.0) throw ReachLayerException("$model: parameter 'pathLossExponent' must be > 0, was $n")
    }
}
