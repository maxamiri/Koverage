// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.sqrt

/**
 * Random Waypoint mobility model implementation.
 *
 * In this model, a mobile node selects a random destination (waypoint) within the
 * simulation area, travels to it at a randomly chosen speed, and pauses for the
 * configured wait time before selecting the next waypoint.
 *
 * This implements the classic Random Waypoint model:
 * a leg of length `d` at speed `s` is travelled in `ceil(d / s)`
 * steps of `s` metres and one arrival step of the remaining `r = d - (n - 1) s` metres
 * (`0 < r <= s`), so every step displaces the car by at most the speed chosen for the leg
 * and the car lands on the waypoint exactly. The dwell at a waypoint is exactly `waitTime`
 * steps: the arrival step sets the wait counter, the next `waitTime` calls do not move the
 * car, and the call after them starts the next leg and moves in that same call. With
 * `tripMinSpeed = tripMaxSpeed = 0` the car never moves.
 *
 * @property area The simulation area boundaries.
 * @property tripMinSpeed Minimum travel speed in meters per second.
 * @property tripMaxSpeed Maximum travel speed in meters per second.
 * @property waitTime Duration to pause at each waypoint in seconds (time steps).
 * @property rng Random draws for waypoint selection and speed: one device's stream of `prng.md`
 *   ([StreamRng]).
 */
class RandomWaypoint(
    area: Area,
    private val tripMinSpeed: Double,
    private val tripMaxSpeed: Double,
    private val waitTime: Int,
    rng: Rng,
) : MobilityModel(area, rng) {
    private var targetX = 0.0
    private var targetY = 0.0
    private var hasTarget = false
    private var dirX = 0.0
    private var dirY = 0.0
    private var legSpeed = 0.0 // metres per second, chosen when the current leg started
    private var legRemaining = 0.0 // metres still to travel on the current leg
    private var legWait = 0 // wait steps still to serve at the current waypoint

    /** The target of the current leg, or `null` before the first leg starts. */
    val currentTarget: Point?
        get() = if (hasTarget) Point(targetX, targetY) else null

    /** Speed of the current leg in metres per second; 0 before the first leg starts. */
    val currentSpeed: Double
        get() = legSpeed

    /** Distance still to travel on the current leg in metres. */
    val remainingDistance: Double
        get() = legRemaining

    /** Wait steps still to serve at the current waypoint. */
    val currentWaitTime: Int
        get() = legWait

    /**
     * Moves the car one time step according to the Random Waypoint model.
     *
     * The car either
     * - advances along the current leg at its speed (the arrival step covers the remaining
     *   distance and lands on the waypoint),
     * - waits a step at the waypoint, or
     * - selects a new waypoint and speed and starts the next leg, moving in this same call.
     *
     * @param car The car to move.
     */
    override fun move(car: Car) {
        if (legRemaining > 0.0) {
            advance(car)
            return
        }
        if (legWait > 0) {
            legWait -= 1
            return
        }
        startLeg(car)
    }

    /**
     * Starts a new leg: draws the waypoint (x, then y) and the leg speed, and takes the first
     * step of the leg in this same call when the speed is positive.
     *
     * Three draws: `nextDouble(width)`, `nextDouble(height)`, `nextDouble()` (the speed).
     *
     * @param car The car to move.
     */
    private fun startLeg(car: Car) {
        val tx = rng.nextDouble(area.width.toDouble())
        val ty = rng.nextDouble(area.height.toDouble())
        val dx = tx - car.position.x
        val dy = ty - car.position.y
        val distance = sqrt(dx * dx + dy * dy)
        targetX = tx
        targetY = ty
        hasTarget = true
        legSpeed = tripMinSpeed + rng.nextDouble() * (tripMaxSpeed - tripMinSpeed)
        if (distance <= EPS) { // the target coincides with the position (probability 0)
            car.position.x = tx
            car.position.y = ty
            legRemaining = 0.0
            legWait = waitTime
            return
        }
        dirX = dx / distance
        dirY = dy / distance
        legRemaining = distance
        if (legSpeed > 0.0) advance(car)
    }

    /**
     * Advances the car along the current leg by one step: `legSpeed` metres, or the remaining
     * distance when that is at most one step (the arrival step, which lands on the target and
     * starts the wait).
     *
     * @param car The car to move.
     */
    private fun advance(car: Car) {
        if (legRemaining <= legSpeed + EPS) { // arrival: this step covers the remainder (0 < r <= s)
            car.position.x = targetX
            car.position.y = targetY
            legRemaining = 0.0
            legWait = waitTime
        } else { // full step at exactly legSpeed
            car.position.x += dirX * legSpeed
            car.position.y += dirY * legSpeed
            legRemaining -= legSpeed
        }
    }

    private companion object {
        /** Absolute tolerance on the distance comparisons (metres). */
        const val EPS = 1e-9
    }
}
