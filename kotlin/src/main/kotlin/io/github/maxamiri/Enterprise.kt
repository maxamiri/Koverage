// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.floor

/**
 * Specialized Synthetic Mobility Model based on real-world trace data.
 *
 * This mobility model is designed to reflect structured vehicular motion in constrained
 * environments such as industrial yards or logistics zones. It uses exponential
 * distributions parameterized from real-world GPS traces to generate realistic
 * speed and direction changes.
 *
 * The model updates speed and direction every 5 seconds based on probability
 * distributions that depend on the current speed class. This implements the
 * Enterprise/Synthetic model presented in:
 *
 * Amiri, M., Eyers, D., & Huang, Z. (2024). A Specialised Synthetic Mobility Model
 * Based on Real-World Traces. In 2024 34th International Telecommunication Networks
 * and Applications Conference (ITNAC) (pp. 1-5). IEEE.
 *
 * the speed is a Double in km/h (the unit of the
 * published change distribution); `tripMinSpeed`/`tripMaxSpeed` are still given in m/s and
 * converted to km/h bounds. The drawn speed changes are whole km/h added without truncation.
 *
 * @property area The simulation area boundaries.
 * @property tripMinSpeed Minimum travel speed in meters per second.
 * @property tripMaxSpeed Maximum travel speed in meters per second.
 * @property waitTime Ignored (kept for source compatibility).
 * @property rng Random draws for stochastic decisions: one device's stream of `prng.md`
 *   ([StreamRng]).
 */
class Enterprise(
    area: Area,
    private val tripMinSpeed: Double,
    private val tripMaxSpeed: Double,
    private val waitTime: Int,
    rng: Rng,
) : MobilityModel(area, rng) {
    /**
     * Parameters for an exponential probability distribution class.
     *
     * Each speed class (e.g., 0-20 km/h, 20-40 km/h) has its own exponential
     * distribution parameters derived from real-world trace data.
     *
     * The probability table is that of `generators/enterprise-markov.md` EM-2: `E_k = expFixed(−b·k)`,
     * `S = Σ E_j` summed in ascending `j`, `p_k = E_k/S`; the amplitude `a` is not used (it cancels).
     *
     * @property min Minimum value of the speed class in km/h.
     * @property max Maximum value of the speed class in km/h.
     * @property range Valid output values for this distribution.
     * @property a Exponential distribution parameter (amplitude).
     * @property b Exponential distribution parameter (decay rate).
     */
    data class ClassParams(
        val min: Int,
        val max: Int,
        val range: List<Int>,
        val a: Double,
        val b: Double,
    ) {
        /**
         * Normalized probability values for each element in [range].
         */
        val probabilities: List<Double>

        /**
         * Normalization constant of the table: `Σ E_j` with `E_j = expFixed(−b·j)`.
         */
        var normalise: Double

        init {
            val weights = range.map { k -> expFixed(-b * k.toDouble()) }
            normalise = weights.sum() // ascending j, binary64
            probabilities = weights.map { it / normalise }
        }
    }

    private val vMinKmh = tripMinSpeed * 3.6
    private val vMaxKmh = tripMaxSpeed * 3.6
    private var firstRun = true
    private var speedKmh = 0.0
    private var directionDeg = 0
    private var remainingTripTime = 0
    private var speedX = 0.0
    private var speedY = 0.0
    private var previousSpeedSign = 0
    private var previousDirectionSign = 0

    /**
     * Current speed in km/h.
     *
     * The state is kept in km/h because the published random variable is a change in km/h
     * (the published table): adding the drawn integer in km/h reproduces the
     * table's distribution, whereas the SmartIoT2025 version truncated the increment to whole m/s. The bounds
     * `vMinKmh`/`vMaxKmh` are the configured speeds (m/s) times 3.6, so fractional bounds are
     * respected.
     */
    val currentSpeedKmh: Double get() = speedKmh

    /** Current speed in m/s: `speedKmh / 3.6`. */
    val currentSpeedMps: Double get() = speedKmh / 3.6

    /** Current direction in degrees, in `[0, 360)`. */
    val currentDirectionDeg: Int get() = directionDeg

    /** Number of boundary reflections since construction. */
    var reflectionCount: Long = 0L
        private set

    /**
     * Moves the car one time step according to the Enterprise mobility model.
     *
     * On the first call, draws the initial speed (continuous uniform on `[vMinKmh, vMaxKmh]`),
     * the initial direction and moves. Subsequently the car moves by `(speedX, speedY)` and the
     * speed and direction are updated every 5 seconds from the exponential distributions of the
     * current speed class. The speed is a Double in km/h and
     * the drawn changes are whole km/h added without truncation.
     *
     * Boundary conditions: each axis is folded with [foldAxis]
     * (the step is applied to the unfolded coordinate `x + speedX`, the result is folded back
     * into `[0, width]`), and the direction is turned by `180 * crossings` degrees, so any number
     * of wall crossings in one step is applied. The SmartIoT2025 version mirrored once per axis per step,
     * which suits speeds up to the area dimension.
     *
     * @param car The car to move.
     */
    override fun move(car: Car) {
        if (firstRun) {
            speedKmh = vMinKmh + (vMaxKmh - vMinKmh) * rng.nextDouble() // 1 draw; respects fractional bounds
            directionDeg = rng.nextInt(360) // 1 draw (bounded 360)
            remainingTripTime = 5
            calculateSpeedComponents()
            firstRun = false
        }

        // x axis: fold + reverse the direction by 180 degrees per crossing
        val fx = foldAxis(car.position.x + speedX, area.width.toDouble())
        car.position.x = fx.position
        if (fx.crossings > 0) {
            reflectionCount += fx.crossings
            changeDirection(180 * fx.crossings)
        }

        // y axis (uses the components after any x reversal, as in the SmartIoT2025 version)
        val fy = foldAxis(car.position.y + speedY, area.height.toDouble())
        car.position.y = fy.position
        if (fy.crossings > 0) {
            reflectionCount += fy.crossings
            changeDirection(180 * fy.crossings)
        }

        // Decrease remaining trip time
        remainingTripTime -= 1

        if (remainingTripTime == 0) {
            // Draw the proposed changes from the class of the current speed in whole km/h
            val proposedSpeedChange = generateNewSpeed() // km/h, 1 draw
            val proposedDirectionChange = generateNewDirection() // degrees, 1 draw
            remainingTripTime = 5

            // Apply proposed changes considering previous values
            if (proposedSpeedChange == 0) {
                previousSpeedSign = 0
            } else if (previousSpeedSign == 0) {
                previousSpeedSign = if (rng.nextBoolean()) 1 else -1
            }
            speedKmh = (speedKmh + proposedSpeedChange * previousSpeedSign).coerceIn(vMinKmh, vMaxKmh)

            if (proposedDirectionChange == 0) {
                previousDirectionSign = 0
            } else if (previousDirectionSign == 0) {
                previousDirectionSign = if (rng.nextBoolean()) 1 else -1
            }
            changeDirection(proposedDirectionChange * previousDirectionSign)
        }
    }

    /**
     * Turns the car by [deltaDeg] degrees and recomputes the velocity components.
     *
     * `Math.floorMod` keeps the direction in `[0, 360)`.
     */
    private fun changeDirection(deltaDeg: Int) {
        directionDeg = Math.floorMod(directionDeg + deltaDeg, 360)
        calculateSpeedComponents()
    }

    /**
     * Calculates the x and y velocity components from the speed in km/h and the direction.
     *
     * Converts polar coordinates (speed and direction) to Cartesian velocity components, with the
     * speed converted to m/s (`speedKmh / 3.6`). `radians(d)` is
     * `d·0.017453292519943295`, `cos`/`sin` are `java.lang.StrictMath.cos`/`sin`
     * (`generators/enterprise-markov.md` §4, REQ-P-7).
     */
    private fun calculateSpeedComponents() {
        val radians = directionDeg * RAD_PER_DEG
        val v = speedKmh / 3.6
        speedX = v * StrictMath.cos(radians)
        speedY = v * StrictMath.sin(radians)
    }

    /**
     * Generates a new speed change value based on the current speed class.
     *
     * The class is selected by the speed in whole km/h, `floor(speedKmh)`; the drawn change is in
     * km/h and is added to `speedKmh` without truncation.
     *
     * @return The speed change magnitude in km/h.
     */
    private fun generateNewSpeed(): Int = generateValue(floor(speedKmh).toInt(), speedParams)

    /**
     * Generates a new direction change value based on the current speed class.
     *
     * The class is selected by the speed in whole km/h, `floor(speedKmh)`.
     *
     * @return The direction change magnitude in degrees.
     */
    private fun generateNewDirection(): Int = generateValue(floor(speedKmh).toInt(), directionParams)

    /**
     * Speed change distribution parameters for different speed classes.
     *
     * The single table [EnterpriseParams.speedClasses] (EM-2 of
     * `generators/enterprise-markov.md`): each entry defines the exponential distribution parameters for a speed
     * class in km/h. Parameters are derived from real-world trace analysis.
     */
    val speedParams: List<ClassParams>
        get() = EnterpriseParams.speedClasses

    /**
     * Direction change distribution parameters for different speed classes.
     *
     * The single table [EnterpriseParams.directionClasses] (EM-2 of
     * `generators/enterprise-markov.md`): each entry
     * defines the exponential distribution parameters for a speed class in km/h. Parameters are
     * derived from real-world trace analysis.
     */
    val directionParams: List<ClassParams>
        get() = EnterpriseParams.directionClasses

    /**
     * Generates a random value from the appropriate exponential distribution.
     *
     * Selects the class with [selectClass] (the last class is open-ended), then samples from its probability distribution using inverse
     * transform sampling. The uniform draw comes from the seeded [rng] stream.
     *
     * @param x The current value (speed in km/h) used to select the distribution class.
     * @param classParamsList List of distribution parameters for different classes.
     * @return A randomly sampled value from the selected distribution.
     * @throws IllegalArgumentException if no class contains [x].
     */
    fun generateValue(x: Int, classParamsList: List<ClassParams>): Int {
        // Find the matching ClassParams (the published last class "60+" is open-ended)
        val selectedClassParams = selectClass(x, classParamsList)

        // Generate a random number from the seeded stream
        val randomValue = rng.nextDouble()

        // Find the index corresponding to the random value
        var cumulativeSum = 0.0
        val selectedIndex = selectedClassParams.probabilities.indexOfFirst { probability ->
            cumulativeSum += probability
            cumulativeSum >= randomValue
        }.takeIf { it != -1 } ?: selectedClassParams.probabilities.lastIndex // Use the last index for edge cases

        // Return the corresponding number in the range
        return selectedClassParams.range[selectedIndex]
    }

    private companion object {
        /** The binary64 nearest π/180 (`generators/enterprise-markov.md` §4, §5). */
        const val RAD_PER_DEG = 0.017453292519943295
    }
}

/**
 * The single source of the Enterprise parameter tables.
 *
 * These are the eight rows of the published table (the published table); `ComputeModels.kt`
 * delegates to them. The `min`/`max` values are the published class labels; the last class
 * (60-100 km/h) is open-ended through [selectClass] (the published "Class 60+", F11). The
 * probabilities are the EM-2 table of `generators/enterprise-markov.md` (`E_k = expFixed(−b·k)`, `p_k = E_k/S`, the amplitude not used).
 */
object EnterpriseParams {
    /**
     * The speed change table: the four published classes with the
     * EM-2 probability table (`E_k = expFixed(−b·k)`, `p_k = E_k/S`).
     */
    val speedClasses: List<Enterprise.ClassParams> = listOf(
        Enterprise.ClassParams(0, 20, (0..80).toList(), 0.7186, 0.0999),
        Enterprise.ClassParams(20, 40, (0..80).toList(), 0.7443, 0.0999),
        Enterprise.ClassParams(40, 60, (0..80).toList(), 0.5538, 0.0896),
        Enterprise.ClassParams(60, 100, (0..80).toList(), 0.5937, 0.0999),
    )

    /**
     * The direction change table: the four published classes
     * with the EM-2 probability table (`E_k = expFixed(−b·k)`, `p_k = E_k/S`).
     */
    val directionClasses: List<Enterprise.ClassParams> = listOf(
        Enterprise.ClassParams(0, 20, (0..180).toList(), 0.3679, 0.0647),
        Enterprise.ClassParams(20, 40, (0..180).toList(), 0.5312, 0.0982),
        Enterprise.ClassParams(40, 60, (0..180).toList(), 0.7148, 0.0999),
        Enterprise.ClassParams(60, 100, (0..180).toList(), 0.7830, 0.0999),
    )
}

/**
 * Selects the class for a speed of [x] km/h from [classes].
 *
 * The first class whose `[min, max)` interval contains [x], else the last class whose `min` is at
 * most [x]: the publication's last class is open-ended ("Class 60+"),
 * so speeds of 100 km/h and above no longer throw.
 *
 * @param x Speed in km/h.
 * @param classes The class table, ordered by `min`.
 * @return The class whose distribution applies to [x].
 * @throws IllegalArgumentException if no class can be selected for [x].
 */
internal fun selectClass(x: Int, classes: List<Enterprise.ClassParams>): Enterprise.ClassParams {
    classes.firstOrNull { x in it.min until it.max }?.let { return it }
    classes.lastOrNull { x >= it.min }?.let { return it } // the published "Class 60+"
    throw IllegalArgumentException("no speed class for $x km/h")
}
