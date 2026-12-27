// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

/**
 * The Boundless Simulation Area (BSA) mobility model of `generators/boundless.md`:
 * the model of Haas (1997, DOI 10.1109/ICUPC.1997.627227) as given by Camp, Boleng &
 * Davies (2002, DOI 10.1002/wcm.72, §2.4): the speed and the heading change by a bounded random
 * increment each step and the node wraps around a torus, so there is no boundary effect.
 *
 * Constructor draw order: the speed (one `uniform01`), then the direction (one `uniform01`);
 * then two draws per [move]: the acceleration, then the turn (BS-1, BS-6). The step uses the
 * updated speed and direction (BS-2) and the position wraps on the torus (BS-4).
 *
 * @property area The simulation area boundaries.
 * @property rng One device's stream of `prng.md` for the generator ([StreamRng]).
 * @property minSpeed Lower bound of the initial speed draw only (column 7); later speeds may
 *   fall to 0.
 * @property maxSpeed `V_max`, the upper bound of the speed (column 8), `> 0`.
 * @property maxAccel `A_max`, the acceleration bound in m/s² (default 1.5).
 * @property maxTurn `α`, the maximum turn per 1-s step in radians (default π/2).
 */
class Boundless(
    area: Area,
    rng: Rng,
    val minSpeed: Double,
    val maxSpeed: Double,
    val maxAccel: Double = 1.5,
    val maxTurn: Double = PI_OVER_2,
) : MobilityModel(area, rng) {
    init {
        require(maxSpeed.isFinite() && maxSpeed > 0.0) { "maxSpeed must be > 0, was $maxSpeed" }
        require(minSpeed.isFinite() && minSpeed >= 0.0 && minSpeed <= maxSpeed) {
            "minSpeed must be in [0, maxSpeed], was $minSpeed (maxSpeed $maxSpeed)"
        }
        require(maxAccel.isFinite() && maxAccel >= 0.0) { "maxAccel must be >= 0, was $maxAccel" }
        require(maxTurn.isFinite() && maxTurn >= 0.0) { "maxTurn must be >= 0, was $maxTurn" }
    }

    /** Current speed in m/s (diagnostic property of the chapter). */
    var speed: Double = minSpeed + rng.nextDouble() * (maxSpeed - minSpeed)
        private set

    /** Current heading in radians (diagnostic property of the chapter). */
    var directionRad: Double = TWO_PI * rng.nextDouble()
        private set

    /**
     * Moves the car one time step: acceleration and turn are drawn (BS-1), the turn is applied
     * to the heading, the speed is clamped to `[0, maxSpeed]` (BS-3), and the position advances
     * by the updated speed and direction and wraps on the torus (BS-2, BS-4).
     */
    override fun move(car: Car) {
        val dv = (2.0 * rng.nextDouble() - 1.0) * maxAccel
        val dtheta = (2.0 * rng.nextDouble() - 1.0) * maxTurn
        directionRad += dtheta
        speed = (speed + dv).coerceIn(0.0, maxSpeed)
        val w = area.width.toDouble()
        val h = area.height.toDouble()
        car.position.x = (car.position.x + speed * cosine(directionRad)).mod(w)
        car.position.y = (car.position.y + speed * sine(directionRad)).mod(h)
    }

    /** `cos` of the update rule: `StrictMath.cos` (REQ-P-7). */
    private fun cosine(a: Double): Double = StrictMath.cos(a)

    /** `sin` of the update rule: `StrictMath.sin` (REQ-P-7). */
    private fun sine(a: Double): Double = StrictMath.sin(a)

    private companion object {
        /** `π/2` as a binary64 constant (`generators/boundless.md` §2). */
        const val PI_OVER_2 = 1.5707963267948966

        /** The binary64 nearest 2π (`generators/boundless.md` §4). */
        const val TWO_PI = 6.283185307179586
    }
}
