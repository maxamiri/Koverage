// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Random Waypoint dwell, landing and the
 * step bound.
 *
 * `makeCars("RandomWaypoint", 500, 500, 5.0, 15.0, wait = 3, 20, Random(0))`, 3000 steps per car.
 * For every step the displacement is at most `currentSpeed + 1e-9`; every interior maximal run of
 * zero-displacement steps has length exactly `wait = 3` (the dwell is the wait time, not
 * `waitTime + 1`); on an arrival step (`remainingDistance` becomes 0 with a non-zero displacement)
 * the position equals `currentTarget` exactly; and a run with `wait = 0` has no zero displacement.
 *
 * In the SmartIoT2025 version a leg took `floor(d / s)` steps of length `d / floor(d / s)` in `[s, 2s)` and every
 * waypoint cost an extra no-movement target-selection step, so the dwell was `waitTime + 1` and the
 * largest step exceeded `vmax`.
 */
class RandomWaypointLegTest {
    /**
     * V7: dwell = `waitTime`, arrival lands on the target, no step exceeds the current speed.
     *
     * The cars are moved one at a time so that the per-car sequence of displacements is kept
     * (`VvSupport.moveAll` keeps none). A zero run is *interior* when it neither starts at the first
     * step nor ends at the last one (the last run can be cut short by the end of the observation).
     * `currentSpeed`, `remainingDistance` and `currentTarget` are read after the move, so they
     * describe the leg the step belongs to.
     */
    @Test
    fun dwellLandingAndStepBound() {
        val wait = 3
        val steps = 3000
        val cars = VvSupport.makeCars("RandomWaypoint", 500, 500, 5.0, 15.0, wait, 20, Random(0))
        var arrivals = 0
        var zeroRuns = 0
        var zeroSteps = 0L
        var maxStep = 0.0
        for (car in cars) {
            val model = car.mobilityModel as RandomWaypoint
            val displacements = DoubleArray(steps)
            for (step in 0 until steps) {
                val x0 = car.position.x
                val y0 = car.position.y
                car.move()
                val displacement = hypot(car.position.x - x0, car.position.y - y0)
                displacements[step] = displacement
                maxStep = maxOf(maxStep, displacement)
                val speed = model.currentSpeed
                assertTrue(
                    displacement <= speed + EPS,
                    "V7: car ${car.id} step $step displacement $displacement exceeds currentSpeed $speed",
                )
                if (displacement > 0.0 && model.remainingDistance == 0.0) {
                    val target = assertNotNull(model.currentTarget, "V7: car ${car.id} step $step has no target")
                    assertEquals(target.x, car.position.x, 0.0, "V7: car ${car.id} step $step arrival x")
                    assertEquals(target.y, car.position.y, 0.0, "V7: car ${car.id} step $step arrival y")
                    arrivals++
                }
            }
            var i = 0
            while (i < steps) {
                if (displacements[i] != 0.0) {
                    i++
                    continue
                }
                var j = i
                while (j < steps && displacements[j] == 0.0) j++
                zeroSteps += (j - i)
                if (i > 0 && j < steps) {
                    assertEquals(wait, j - i, "V7: car ${car.id} zero run at steps $i..${j - 1}")
                    zeroRuns++
                }
                i = j
            }
        }
        println(
            "V7: cars=${cars.size} steps=$steps wait=$wait arrivals=$arrivals " +
                "interiorZeroRuns=$zeroRuns zeroSteps=$zeroSteps maxStep=$maxStep",
        )
        assertTrue(arrivals > 0, "V7: no arrival observed")
        assertTrue(zeroRuns > 0, "V7: no interior zero-displacement run observed")
    }

    /**
     * V7 (last clause): with `waitTime = 0` no step has zero displacement.
     *
     * Same setup with `wait = 0` and seed 1: the wait branch is never entered and a target that
     * coincides with the position has probability 0, so every step moves the car.
     */
    @Test
    fun zeroWaitHasNoZeroSteps() {
        val steps = 3000
        val cars = VvSupport.makeCars("RandomWaypoint", 500, 500, 5.0, 15.0, 0, 20, Random(1))
        var zeroSteps = 0L
        var movingSteps = 0L
        for (car in cars) {
            for (step in 0 until steps) {
                val x0 = car.position.x
                val y0 = car.position.y
                car.move()
                val displacement = hypot(car.position.x - x0, car.position.y - y0)
                if (displacement == 0.0) zeroSteps++ else movingSteps++
            }
        }
        println("V7: wait=0 zeroSteps=$zeroSteps movingSteps=$movingSteps")
        assertEquals(0L, zeroSteps, "V7: waitTime = 0 must have no zero-displacement step")
        assertTrue(movingSteps > 0, "V7: no moving step observed")
    }

    private companion object {
        /** Absolute tolerance for the step-length comparisons (spec: 1e-9). */
        const val EPS = 1e-9
    }
}
