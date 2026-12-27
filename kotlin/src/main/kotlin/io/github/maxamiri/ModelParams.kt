// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

/**
 * The parameter lookups of the optional 13th configuration column `modelParams` for the three
 * parameterised generators (`generators/gauss-markov.md`, `boundless.md`, `smooth-random.md`
 * §2): the `key=value;…` syntax, the unknown-key rejection, the numeric defaults and the
 * `prefSpeeds` parser of `generators/smooth-random.md` §2.
 */
internal object ModelParams {
    /**
     * The `key=value` tokens of [field] (the 13th column, trimmed) as a map, in token order.
     * An empty field (or no 13th field) is the empty map. The tokens obey the `params` grammar
     * of `trace-format.md` REQ-T-5 (as [KvTrace.paramsString] requires); a duplicate key is an
     * error.
     */
    fun parse(field: String): Map<String, String> {
        if (field.isEmpty()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (token in field.split(';')) {
            val eq = token.indexOf('=')
            require(eq > 0 && eq < token.length - 1) { "bad modelParams token '$token'" }
            require(KvTrace.paramsTokenError(token) == null) { "bad modelParams token '$token'" }
            val key = token.substring(0, eq)
            require(map.put(key, token.substring(eq + 1)) == null) { "duplicate modelParams key '$key'" }
        }
        return map
    }

    /**
     * Rejects every key of [params] that is not in [allowed] for [model]: the chapters §2 say
     * "An unknown `modelParams` key is an error."
     */
    fun checkKeys(params: Map<String, String>, allowed: Set<String>, model: String) {
        for (key in params.keys) {
            require(key in allowed) { "Unsupported parameter '$key' for model $model" }
        }
    }

    /** The finite `Double` of [key], or [default] when the key is absent. */
    fun double(params: Map<String, String>, key: String, default: Double): Double {
        val text = params[key] ?: return default
        val value = text.toDoubleOrNull()
        require(value != null && value.isFinite()) { "Parameter $key is not a finite number: '$text'" }
        return value
    }

    /** The finite `Double` of [key], or `null` when the key is absent. */
    fun optionalDouble(params: Map<String, String>, key: String): Double? {
        val text = params[key] ?: return null
        val value = text.toDoubleOrNull()
        require(value != null && value.isFinite()) { "Parameter $key is not a finite number: '$text'" }
        return value
    }

    /**
     * `parsePrefSpeeds(text, maxSpeed)` of `generators/smooth-random.md` §2: the tokens `v:p`
     * separated by `|`, returned as `(v, p)` sorted by `v` ascending. A malformed token, a
     * probability `<= 0`, a speed outside `[0, maxSpeed]`, a duplicate `v` and a sum of
     * probabilities above `1 + 1e-9` throw `IllegalArgumentException`.
     */
    fun parsePrefSpeeds(text: String, maxSpeed: Double): List<Pair<Double, Double>> {
        if (text.isEmpty()) return emptyList()
        val result = ArrayList<Pair<Double, Double>>()
        for (token in text.split('|')) {
            val parts = token.split(':')
            require(parts.size == 2) { "prefSpeeds token '$token' is not v:p" }
            val v = parts[0].toDoubleOrNull()
            val p = parts[1].toDoubleOrNull()
            require(v != null && v.isFinite()) { "prefSpeeds speed in '$token' is not a number" }
            require(p != null && p.isFinite() && p > 0.0) { "prefSpeeds probability in '$token' must be > 0" }
            require(v in 0.0..maxSpeed) { "prefSpeeds speed $v is outside [0, $maxSpeed]" }
            require(result.none { it.first == v }) { "prefSpeeds duplicate speed $v" }
            result.add(Pair(v, p))
        }
        result.sortBy { it.first }
        require(result.sumOf { it.second } <= 1.0 + 1e-9) { "prefSpeeds probabilities sum above 1" }
        return result
    }
}
