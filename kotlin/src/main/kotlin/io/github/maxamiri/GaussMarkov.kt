// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.sqrt

/**
 * The Gauss-Markov mobility model of `generators/gauss-markov.md`: two
 * independent AR(1) velocity components, the two-dimensional extension of Liang & Haas (1999,
 * DOI 10.1109/INFCOM.1999.752157, §II.A eqs. (1)-(4)) that BonnMotion's `OriginalGaussMarkov`
 * implements. The velocity at a step is correlated with the previous step by the memory factor
 * `alpha`; `alpha = 1` is constant velocity, `alpha = 0` is i.i.d. normal.
 *
 * Constructor draw order: `phi0` (one `uniform01` when [meanDirectionDeg] is unset), then one
 * `normalPair`; then one `normalPair` per [move] (GM-1, GM-4, §5). Reflection (once per axis)
 * mirrors the position, the velocity and the mean velocity (GM-2).
 *
 * @property area The simulation area boundaries.
 * @property rng One device's stream of `prng.md` for the generator ([StreamRng]).
 * @property alpha Per-step memory factor, in `[0, 1]` (default 0.75).
 * @property meanSpeed `|μ|`, the magnitude of the mean velocity vector, m/s (default 10.0).
 * @property velocityStdDev `σ`, the stationary standard deviation of each component, m/s (2.0).
 * @property meanDirectionDeg Direction of `μ` in degrees; `null` = each car draws its own
 *   uniformly in `[0, 360)` at construction.
 */
class GaussMarkov(
    area: Area,
    rng: Rng,
    val alpha: Double = 0.75,
    val meanSpeed: Double = 10.0,
    val velocityStdDev: Double = 2.0,
    val meanDirectionDeg: Double? = null,
) : MobilityModel(area, rng) {
    private val noiseFactor: Double = velocityStdDev * sqrt(1.0 - alpha * alpha)

    private var meanVelocityX: Double
    private var meanVelocityY: Double

    /** Current velocity, x component, in m/s (diagnostic property of the chapter). */
    var velocityX: Double
        private set

    /** Current velocity, y component, in m/s. */
    var velocityY: Double
        private set

    init {
        require(alpha.isFinite() && alpha >= 0.0 && alpha <= 1.0) { "alpha must be in [0, 1], was $alpha" }
        require(meanSpeed.isFinite() && meanSpeed >= 0.0) { "meanSpeed must be >= 0, was $meanSpeed" }
        require(velocityStdDev.isFinite() && velocityStdDev >= 0.0) {
            "velocityStdDev must be >= 0, was $velocityStdDev"
        }
        require(meanDirectionDeg == null || meanDirectionDeg.isFinite()) {
            "meanDirectionDeg must be finite, was $meanDirectionDeg"
        }
        val phi0 = if (meanDirectionDeg == null) TWO_PI * rng.nextDouble() else radians(meanDirectionDeg)
        meanVelocityX = meanSpeed * cosine(phi0)
        meanVelocityY = meanSpeed * sine(phi0)
        val z = rng.normalPair()
        velocityX = meanVelocityX + velocityStdDev * z.first
        velocityY = meanVelocityY + velocityStdDev * z.second
    }

    /**
     * Moves the car one time step: the velocity is updated by the AR(1) rule (GM-1), the
     * position by `v`, and the position, velocity and mean velocity are mirrored at the walls
     * (once per axis, GM-2); the position is finally clamped to the area.
     */
    override fun move(car: Car) {
        val z = rng.normalPair()
        velocityX = alpha * velocityX + (1.0 - alpha) * meanVelocityX + noiseFactor * z.first
        velocityY = alpha * velocityY + (1.0 - alpha) * meanVelocityY + noiseFactor * z.second
        val w = area.width.toDouble()
        val h = area.height.toDouble()
        var x = car.position.x + velocityX
        var y = car.position.y + velocityY
        if (x < 0.0) {
            x = -x
            velocityX = -velocityX
            meanVelocityX = -meanVelocityX
        } else if (x > w) {
            x = 2.0 * w - x
            velocityX = -velocityX
            meanVelocityX = -meanVelocityX
        }
        if (y < 0.0) {
            y = -y
            velocityY = -velocityY
            meanVelocityY = -meanVelocityY
        } else if (y > h) {
            y = 2.0 * h - y
            velocityY = -velocityY
            meanVelocityY = -meanVelocityY
        }
        car.position.x = x.coerceIn(0.0, w)
        car.position.y = y.coerceIn(0.0, h)
    }

    /** `cos` of the update rule: `StrictMath.cos` (REQ-P-7). */
    private fun cosine(a: Double): Double = StrictMath.cos(a)

    /** `sin` of the update rule: `StrictMath.sin` (REQ-P-7). */
    private fun sine(a: Double): Double = StrictMath.sin(a)

    /** `radians(deg)` of §5: the constant. */
    private fun radians(deg: Double): Double =
        deg * RAD_PER_DEG

    private companion object {
        /** The binary64 nearest 2π (`generators/gauss-markov.md` §4). */
        const val TWO_PI = 6.283185307179586

        /** The binary64 nearest π/180 (`generators/gauss-markov.md` §5). */
        const val RAD_PER_DEG = 0.017453292519943295
    }
}
