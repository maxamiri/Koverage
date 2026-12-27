// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

/**
 * The random draws a mobility model makes (the `generators/` chapters §4–§5).
 *
 * A model asks for the four operations of the update rules: `random.nextDouble()`
 * ([nextDouble]), `random.nextDouble(x)` ([nextDouble] with an upper bound), `random.nextDouble(a, b)`
 * (with both bounds), `random.nextInt(n)` ([nextInt]) and `random.nextBoolean()` ([nextBoolean]).
 * The generator chapters define each of them on the [Xoshiro256StarStar] stream of `prng.md`
 * ([StreamRng]).
 */
interface Rng {
    /** `random.nextDouble()`: `u = uniform01(s)` (DEF-P-3). */
    fun nextDouble(): Double

    /** `random.nextDouble(x)`: `u = uniform01(s)`, then `x·u` in binary64. */
    fun nextDouble(until: Double): Double

    /** `random.nextDouble(from, until)`: `from + u·(until − from)`. */
    fun nextDouble(from: Double, until: Double): Double

    /** `random.nextInt(n)`: `bounded(s, n)` (DEF-P-4), a value in `0 until n`. */
    fun nextInt(until: Int): Int

    /** `random.nextBoolean()`: `bounded(s, 2) = 1` (DEF-P-4 with `n = 2`). */
    fun nextBoolean(): Boolean

    /**
     * `normalPair(random)` of `prng.md` DEF-P-5: the Marsaglia-Bray polar pair, one trial
     * drawing two `nextDouble()` values; a trial with `w >= 1` or `w = 0` is rejected. The
     * default uses [logFixed] (DEF-P-8); [StreamRng] delegates to the stream's own pair.
     */
    fun normalPair(): Pair<Double, Double> {
        while (true) {
            val u = 2.0 * nextDouble() - 1.0
            val v = 2.0 * nextDouble() - 1.0
            val w = u * u + v * v
            if (w > 0.0 && w < 1.0) {
                val c = Math.sqrt((-2.0 * logFixed(w)) / w)
                return Pair(u * c, v * c)
            }
        }
    }

    /**
     * `nextExponential(s, rate)` of the generator chapters: `−logFixed(1 − u)/rate`
     * (`prng.md` DEF-P-7), one `nextDouble()` draw.
     */
    fun exponential(rate: Double): Double {
        val u = nextDouble()
        return (0.0 - logFixed(1.0 - u)) / rate
    }
}

/**
 * One device's stream of `prng.md` (REQ-P-1: `seed(seed64, k)` for device `k`) as an [Rng].
 *
 * `nextDouble()` is DEF-P-3 (`uniform01`), `nextDouble(x)` is `x·u`, `nextDouble(from, until)` is
 * `from + u·(until − from)`, `nextInt(n)` is DEF-P-4 (`bounded(n)`), and `nextBoolean()` is
 * `bounded(2) = 1` (the `generators/` chapters §5).
 */
class StreamRng(private val stream: Xoshiro256StarStar) : Rng {
    override fun nextDouble(): Double = stream.uniform01()

    override fun nextDouble(until: Double): Double = until * stream.uniform01()

    override fun nextDouble(from: Double, until: Double): Double = from + (until - from) * stream.uniform01()

    override fun nextInt(until: Int): Int = stream.bounded(until.toLong()).toInt()

    override fun nextBoolean(): Boolean = stream.bounded(2L) == 1L

    override fun normalPair(): Pair<Double, Double> = stream.normalPair()

    override fun exponential(rate: Double): Double = stream.exponential(rate)
}

/**
 * Abstract base class for mobility models.
 *
 * Mobility models define how mobile sinks (cars) move through the simulation area.
 * Each implementation provides a specific movement pattern based on well-known
 * mobility models from the literature or custom synthetic models.
 *
 * @property area The simulation area boundaries that constrain movement.
 * @property rng The random draws for stochastic movement decisions: one device's stream of
 *   `prng.md`.
 */
abstract class MobilityModel(val area: Area, val rng: Rng) {
    /**
     * Updates the position of a car based on the mobility model's movement logic.
     *
     * @param car The car to move. Its position will be updated by this method.
     */
    abstract fun move(car: Car)
}
