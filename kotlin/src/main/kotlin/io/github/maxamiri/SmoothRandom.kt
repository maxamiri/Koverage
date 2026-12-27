// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.abs

/**
 * The Smooth Random Mobility Model of `generators/smooth-random.md`: the
 * model of Bettstetter (2001, DOI 10.1145/381591.381600, §3.1-3.2, eqs. (1)-(7)). The speed and
 * the direction change at random event times (exponential inter-arrival); between events the
 * speed accelerates at a bounded rate towards a target speed drawn from a distribution with
 * preferred speeds, and the direction turns smoothly at a rate set by a random curve time
 * towards a target direction.
 *
 * Constructor draws: one `uniform01` for the target speed, one for the direction, and one per
 * exponential event time (4 in all). Each `move` draws three per speed event (two when
 * `targetSpeed = speed`) and three per direction event (§5, SR-6).
 *
 * @property area The simulation area boundaries.
 * @property rng One device's stream of `prng.md` for the generator ([StreamRng]).
 * @property maxSpeed `V_max` (column 8), `> 0`.
 * @property preferredSpeeds The preferred speeds `(v, p)` sorted by `v` ascending; empty = only
 *   the uniform component.
 * @property maxAccel `a_max` in m/s² (default 1.0).
 * @property minAccel `a_min`, the strongest deceleration, in m/s² (default −1.0).
 * @property speedChangeRate `λ_v`, speed change events per second (default 1/60).
 * @property directionChangeRate `λ_θ`, direction change events per second (default 1/60).
 * @property curveTimeMin Lower bound of the curve time `Δt_c` in seconds (default 2.0).
 * @property curveTimeMax Upper bound of the curve time `Δt_c` in seconds (default 10.0).
 */
class SmoothRandom(
    area: Area,
    rng: Rng,
    val maxSpeed: Double,
    val preferredSpeeds: List<Pair<Double, Double>> = emptyList(),
    val maxAccel: Double = 1.0,
    val minAccel: Double = -1.0,
    val speedChangeRate: Double = 1.0 / 60.0,
    val directionChangeRate: Double = 1.0 / 60.0,
    val curveTimeMin: Double = 2.0,
    val curveTimeMax: Double = 10.0,
) : MobilityModel(area, rng) {
    init {
        require(maxSpeed.isFinite() && maxSpeed > 0.0) { "maxSpeed must be > 0, was $maxSpeed" }
        require(maxAccel.isFinite() && maxAccel >= 0.0) { "maxAccel must be >= 0, was $maxAccel" }
        require(minAccel.isFinite() && minAccel <= 0.0) { "minAccel must be <= 0, was $minAccel" }
        require(speedChangeRate.isFinite() && speedChangeRate > 0.0) {
            "speedChangeRate must be > 0, was $speedChangeRate"
        }
        require(directionChangeRate.isFinite() && directionChangeRate > 0.0) {
            "directionChangeRate must be > 0, was $directionChangeRate"
        }
        require(curveTimeMin.isFinite() && curveTimeMin > 0.0) {
            "curveTimeMin must be > 0, was $curveTimeMin"
        }
        require(curveTimeMax.isFinite() && curveTimeMax >= curveTimeMin) {
            "curveTimeMax must be >= curveTimeMin, was $curveTimeMax (min $curveTimeMin)"
        }
        for (i in preferredSpeeds.indices) {
            val (v, p) = preferredSpeeds[i]
            require(v.isFinite() && v >= 0.0 && v <= maxSpeed) {
                "preferred speed $v is outside [0, $maxSpeed]"
            }
            require(p.isFinite() && p > 0.0) { "preferred-speed probability $p must be > 0" }
            require(i == 0 || preferredSpeeds[i - 1].first < v) {
                "preferred speeds must be strictly ascending (duplicate or unsorted at $v)"
            }
        }
        require(preferredSpeeds.sumOf { it.second } <= 1.0 + 1e-9) {
            "preferred-speed probabilities sum above 1"
        }
    }

    /** Current speed in m/s (diagnostic property of the chapter). */
    var speed: Double = sampleSmoothRandomTargetSpeed(rng, maxSpeed, preferredSpeeds)
        private set

    /** Current heading in radians (diagnostic property of the chapter). */
    var directionRad: Double = TWO_PI * rng.nextDouble()
        private set

    /** Number of speed change events since construction (diagnostic property). */
    var speedChangeEvents: Int = 0
        private set

    /** Number of direction change events since construction (diagnostic property). */
    var directionChangeEvents: Int = 0
        private set

    /** Number of wall mirrors (one per axis) since construction (diagnostic property). */
    var reflectionCount: Long = 0L
        private set

    private var targetSpeed: Double = speed
    private var targetDirectionRad: Double = directionRad
    private var turnStepRad: Double = 0.0
    private var acceleration: Double = 0.0
    private var nextSpeedEventTime: Double = rng.exponential(speedChangeRate)
    private var nextDirectionEventTime: Double = rng.exponential(directionChangeRate)
    private var t: Int = 0

    /**
     * Moves the car one time step in the order of §4 SR-5: speed events, direction events, the
     * speed update, the direction update, the position and the reflection.
     */
    override fun move(car: Car) {
        t += 1
        while (nextSpeedEventTime <= t) {
            targetSpeed = sampleSmoothRandomTargetSpeed(rng, maxSpeed, preferredSpeeds)
            acceleration = when {
                targetSpeed > speed -> rng.nextDouble() * maxAccel
                targetSpeed < speed -> -(rng.nextDouble() * abs(minAccel))
                else -> 0.0
            }
            nextSpeedEventTime += rng.exponential(speedChangeRate)
            speedChangeEvents += 1
        }
        while (nextDirectionEventTime <= t) {
            targetDirectionRad = TWO_PI * rng.nextDouble()
            val curveTime = curveTimeMin + rng.nextDouble() * (curveTimeMax - curveTimeMin)
            turnStepRad = wrapPi(targetDirectionRad - directionRad) / curveTime
            nextDirectionEventTime += rng.exponential(directionChangeRate)
            directionChangeEvents += 1
        }
        if (acceleration > 0.0) {
            speed = minOf(speed + acceleration, targetSpeed)
        } else if (acceleration < 0.0) {
            speed = maxOf(speed + acceleration, targetSpeed)
        }
        speed = speed.coerceIn(0.0, maxSpeed)
        val d = wrapPi(targetDirectionRad - directionRad)
        if (abs(d) <= abs(turnStepRad)) {
            directionRad = targetDirectionRad
            turnStepRad = 0.0
        } else {
            directionRad += turnStepRad
        }
        var x = car.position.x + speed * cosine(directionRad)
        var y = car.position.y + speed * sine(directionRad)
        val w = area.width.toDouble()
        val h = area.height.toDouble()
        if (x < 0.0) {
            x = -x
            directionRad = wrapPi(PI - directionRad)
            targetDirectionRad = wrapPi(PI - targetDirectionRad)
            reflectionCount += 1
        }
        if (x > w) {
            x = 2.0 * w - x
            directionRad = wrapPi(PI - directionRad)
            targetDirectionRad = wrapPi(PI - targetDirectionRad)
            reflectionCount += 1
        }
        if (y < 0.0) {
            y = -y
            directionRad = wrapPi(-directionRad)
            targetDirectionRad = wrapPi(-targetDirectionRad)
            reflectionCount += 1
        }
        if (y > h) {
            y = 2.0 * h - y
            directionRad = wrapPi(-directionRad)
            targetDirectionRad = wrapPi(-targetDirectionRad)
            reflectionCount += 1
        }
        car.position.x = x.coerceIn(0.0, w)
        car.position.y = y.coerceIn(0.0, h)
    }

    /** `cos` of the update rule: `StrictMath.cos` (REQ-P-7). */
    private fun cosine(a: Double): Double = StrictMath.cos(a)

    /** `sin` of the update rule: `StrictMath.sin` (REQ-P-7). */
    private fun sine(a: Double): Double = StrictMath.sin(a)

    private companion object {
        /** The binary64 nearest 2π (`generators/smooth-random.md` §4). */
        const val TWO_PI = 6.283185307179586

        /** The binary64 nearest π. */
        const val PI = 3.141592653589793
    }
}

/**
 * `sampleSmoothRandomTargetSpeed(s, maxSpeed, prefs)` of `generators/smooth-random.md` §4: one
 * `uniform01` draw `u`; if `u` is below the total probability `P` of the preferred speeds,
 * the preferred speed with the smallest index whose cumulative probability exceeds `u`, else
 * `maxSpeed·(u − P)/(1 − P)` (the uniform component). [preferredSpeeds] is sorted by speed
 * ascending. Consumes exactly one uniform.
 */
internal fun sampleSmoothRandomTargetSpeed(
    rng: Rng,
    maxSpeed: Double,
    preferredSpeeds: List<Pair<Double, Double>>,
): Double {
    val u = rng.nextDouble()
    var total = 0.0
    for ((_, p) in preferredSpeeds) total += p
    if (u < total) {
        var cumulative = 0.0
        for ((v, p) in preferredSpeeds) {
            cumulative += p
            if (u < cumulative) return v
        }
        return preferredSpeeds.last().first
    }
    return maxSpeed * (u - total) / (1.0 - total)
}

/**
 * `wrapPi(a)` of `generators/smooth-random.md` §4: `(a + π) mod 2π − π`, the signed angle of `a`
 * in `(−π, π]` (the binary64 constants of the chapter).
 */
internal fun wrapPi(a: Double): Double = (a + 3.141592653589793).mod(6.283185307179586) - 3.141592653589793
