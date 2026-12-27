// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

/**
 * Random Direction mobility model implementation.
 *
 * A mobile node travels at the constant speed and in the direction drawn at construction and
 * reflects specularly at the boundary of the simulation area: the wall mirrors the velocity component normal to it, the node reaches the wall at the
 * true intersection point and spends the remaining part of the step in the reflected direction.
 * One step is folded into the box with [foldAxis] on each axis, so the path length of every step
 * is exactly `speed`, the node stays in `[0, width] x [0, height]`, and an odd number of crossings
 * on an axis mirrors the direction there (`180 - angle` at a vertical wall, `-angle` at a
 * horizontal wall). There is no pause at the boundary and no redraw: the constructor makes two
 * draws (direction `[0, 360)` degrees, then speed in `[tripMinSpeed, tripMaxSpeed)`) and [move]
 * makes none.
 *
 * The stationary position law is uniform on the box: for a fixed direction the step map is a
 * piecewise isometry, so a uniform position with a uniform, independent direction stays uniform
 * at every time (C1).
 *
 * The arithmetic is `radians(a) = a·0.017453292519943295` and `java.lang.StrictMath.cos`/`sin`
 * (REQ-P-7).
 *
 * @property area The simulation area boundaries.
 * @property tripMinSpeed Minimum travel speed in meters per second.
 * @property tripMaxSpeed Maximum travel speed in meters per second.
 * @property waitTime ignored (the SmartIoT2025 version: a uniform maximum pause of 0..waitTime at each
 *   boundary hit). Kept for source compatibility; the callers pass it positionally.
 * @property rng Random draws for the initial direction and speed: one device's stream of `prng.md`
 *   ([StreamRng]).
 */
class RandomDirection(
    area: Area,
    private val tripMinSpeed: Double,
    private val tripMaxSpeed: Double,
    @Suppress("unused") private val waitTime: Int,
    rng: Rng,
) : MobilityModel(area, rng) {
    private var angleDeg = rng.nextDouble(0.0, 360.0) // 1st draw
    private val speed = tripMinSpeed + rng.nextDouble() * (tripMaxSpeed - tripMinSpeed) // 2nd draw

    /** Total number of wall crossings, on both axes, the car has made so far. */
    var reflectionCount: Long = 0L
        private set

    /** Speed of the car in metres per second, drawn once at construction. */
    val currentSpeed: Double
        get() = speed

    /** Current direction in degrees, in `[0, 360)`. */
    val currentDirectionDeg: Double
        get() = angleDeg

    /**
     * Moves the car one time step of path length [currentSpeed] in the current direction, folded
     * specularly into the area: the position is the reflected end point of the step, the direction
     * is mirrored at every wall crossed an odd number of times, and [reflectionCount] grows by the
     * number of crossings. No random draw is made.
     *
     * @param car The car to move.
     */
    override fun move(car: Car) {
        val radians = radians(angleDeg)
        val fx = foldAxis(car.position.x + speed * cosine(radians), area.width.toDouble())
        val fy = foldAxis(car.position.y + speed * sine(radians), area.height.toDouble())
        car.position.x = fx.position
        car.position.y = fy.position
        if (fx.crossings % 2 == 1) angleDeg = (180.0 - angleDeg).mod(360.0) // mirror at a vertical wall
        if (fy.crossings % 2 == 1) angleDeg = (-angleDeg).mod(360.0) // mirror at a horizontal wall
        reflectionCount += (fx.crossings + fy.crossings).toLong()
    }

    /** `radians(a)` of `generators/random-direction.md` §4: the constant. */
    private fun radians(a: Double): Double = a * RAD_PER_DEG

    /** `cos` of the update rule: `StrictMath.cos` (REQ-P-7). */
    private fun cosine(x: Double): Double = StrictMath.cos(x)

    /** `sin` of the update rule: `StrictMath.sin` (REQ-P-7). */
    private fun sine(x: Double): Double = StrictMath.sin(x)

    private companion object {
        /** The binary64 nearest π/180 (`generators/random-direction.md` §5). */
        const val RAD_PER_DEG = 0.017453292519943295
    }
}
