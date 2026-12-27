// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Invariants of movement, I1-I4 of the validation tests.
 *
 * I1 checks that every position stays inside the area for all three models; I2 and I3 check the
 * step lengths of Random Direction and Random Waypoint; I4 checks that an Enterprise step never
 * exceeds the current speed.
 *
 * The tests document the behaviour of the current models. I2 checks the fixed Random Direction rule: the constructor draws the direction and the speed once, and
 * every step is a folded, specularly reflected step of path length `currentSpeed`, so its
 * displacement is at most `currentSpeed` and equals it exactly when no wall is crossed; the SmartIoT2025 version
 * kept the last interior point, lost the step and redrew direction and speed. I3 checks the
 * fixed Random Waypoint rule: with wait 0 every step displaces
 * the car, by at most the speed chosen for the current leg (`<= vmax`); a leg of length
 * `d` at speed `s` takes `ceil(d / s)` steps (the last one covers the remainder), whereas the SmartIoT2025 version
 * moved `d / floor(d / s)` in `[s, 2s)` and exceeded `vmax`. I4 documents B15/B18: the
 * Enterprise speed is a Double in km/h (the initial speed is continuous, the applied changes are
 * whole km/h); a boundary strike is folded specularly with `foldAxis` (the SmartIoT2025 version mirrored the position, `Enterprise.kt:120-141`) and shortens
 * the step below the minimum speed, so the valid bound is `(0, currentSpeedMps]`, not
 * `[vmin, vmax]`.
 *
 * I1 also covers Enterprise and I4 tests Enterprise.
 * `Enterprise.generateValue` draws from the seeded `random` stream instead of the
 * unseeded `Math.random()`, so their printed counts (e.g. the reflection counts) are the
 * same on every build. The assertions hold for any draw: positions stay in the box and a step
 * never exceeds the current speed. All four tests use only the seeded stream and are
 * deterministic; I1's bound is asserted for every step of its 3 fixed seeds, and for every step of
 * its additional Enterprise Area(10, 10) case (stream `Random(7)`).
 */
class MovementInvariantsTest {
    /**
     * I1: positions stay inside the area.
     *
     * For model in {RandomWaypoint, RandomDirection, Enterprise}, W = L = 5000, speeds 5-15 m/s,
     * wait 0, n = 50, seeds 0, 1, 2 and 5000 steps: every position, after every step, satisfies
     * `0 <= x <= 5000` and `0 <= y <= 5000` (exact inequalities, tolerance 0). This case only
     * requires the speed to be at most `min(W, L)`, which holds here (15 << 5000).
     *
     * The additional Enterprise case (the V10 fixture):
     * Area(10, 10), speeds 25-30 m/s, 50 cars from `Random(7)`, 2000 steps. Now the step exceeds
     * the area dimension, which is beyond the range of the SmartIoT2025 version's single mirror per axis per step;
     * `foldAxis` keeps every position in `[0, 10] x [0, 10]` (exact inequalities, tolerance 0).
     */
    @Test
    fun positionsInsideArea() {
        val w = 5000.0
        val l = 5000.0
        val steps = 5000
        val models = listOf("RandomWaypoint", "RandomDirection", "Enterprise")
        var checked = 0L
        for (model in models) {
            for (seed in 0..2) {
                val cars = VvSupport.makeCars(model, w.toInt(), l.toInt(), V_MIN, V_MAX, 0, CARS, Random(seed))
                for (step in 0 until steps) {
                    for (car in cars) {
                        car.move()
                        val x = car.position.x
                        val y = car.position.y
                        if (x < 0.0 || x > w || y < 0.0 || y > l) {
                            fail("I1: $model seed=$seed step=$step car=${car.id} left the area at ($x, $y)")
                        }
                        checked++
                    }
                }
            }
        }
        assertEquals(3L * 3 * CARS * steps, checked, "I1: one check per car per step")
        println(
            "I1: $checked positions checked (3 models x 3 seeds x $CARS cars x $steps steps), " +
                "all in [0, ${w.toInt()}] x [0, ${l.toInt()}]",
        )

        // I1, Enterprise large-speed case (the V10 fixture): Area(10, 10), speeds 25-30 m/s.
        val small = 10.0
        val fastCars = VvSupport.makeCars(
            "Enterprise",
            small.toInt(),
            small.toInt(),
            FAST_V_MIN,
            FAST_V_MAX,
            0,
            CARS,
            Random(7),
        )
        var fastChecked = 0L
        for (step in 0 until FAST_STEPS) {
            for (car in fastCars) {
                car.move()
                val x = car.position.x
                val y = car.position.y
                if (x < 0.0 || x > small || y < 0.0 || y > small) {
                    fail(
                        "I1 (Enterprise Area(10,10)): step=$step car=${car.id} " +
                            "left the area at ($x, $y)",
                    )
                }
                fastChecked++
            }
        }
        assertEquals(
            CARS.toLong() * FAST_STEPS,
            fastChecked,
            "I1: one check per car per step (Enterprise Area(10,10) case)",
        )
        val fastReflections = fastCars.sumOf { (it.mobilityModel as Enterprise).reflectionCount }
        println(
            "I1: $fastChecked positions checked (Enterprise, Area(10,10), speeds $FAST_V_MIN-$FAST_V_MAX " +
                "m/s, $CARS cars, Random(7), $FAST_STEPS steps), all in [0, ${small.toInt()}] x " +
                "[0, ${small.toInt()}], reflections=$fastReflections",
        )
    }

    /**
     * I2: Random Direction step lengths.
     *
     * Same setup as I3 with RandomDirection: W = L = 5000, speeds 5-15 m/s, wait 0, n = 50, 5000
     * steps, seed 0. The constructor draws the direction and the speed once and `move()` makes no
     * draw; a step is the path of length `currentSpeed` folded specularly into the box. With wait
     * 0 every step displaces the car, by at most `currentSpeed + 1e-9` and so by at most
     * `vmax + 1e-9`. A step that crosses no wall displaces the car by exactly `currentSpeed`
     * (tolerance 1e-9); a step that crosses a wall is mirrored there and its displacement (the
     * chord of the broken path) is shorter. `reflectionCount` counts the crossings, so a step is
     * a reflecting one exactly when that count increases during it; `reflectionCount > 0`.
     * (the SmartIoT2025 version kept the last interior point, paused for that step and redrew direction and speed.)
     */
    @Test
    fun randomDirectionStepLengths() {
        val cars = VvSupport.makeCars("RandomDirection", 5000, 5000, V_MIN, V_MAX, 0, CARS, Random(0))
        var moving = 0L
        var zeroSteps = 0L
        var plainSteps = 0L
        var reflectedSteps = 0L
        var minStep = Double.MAX_VALUE
        var maxStep = 0.0
        for (step in 0 until STEPS) {
            for (car in cars) {
                val model = car.mobilityModel as RandomDirection
                val x0 = car.position.x
                val y0 = car.position.y
                val crossingsBefore = model.reflectionCount
                car.move()
                val displacement = hypot(car.position.x - x0, car.position.y - y0)
                val speed = model.currentSpeed
                val reflected = model.reflectionCount != crossingsBefore
                if (displacement == 0.0) {
                    zeroSteps++
                    continue
                }
                if (displacement > speed + EPS) {
                    fail(
                        "I2: RandomDirection displacement $displacement exceeds currentSpeed $speed " +
                            "at step $step, car ${car.id}",
                    )
                }
                if (reflected) {
                    if (displacement >= speed) {
                        fail(
                            "I2: reflecting step displaced $displacement, not less than currentSpeed $speed " +
                                "at step $step, car ${car.id}",
                        )
                    }
                    reflectedSteps++
                } else {
                    assertEquals(
                        speed,
                        displacement,
                        EPS,
                        "I2: a step without a wall crossing must displace currentSpeed " +
                            "at step $step, car ${car.id}",
                    )
                    plainSteps++
                }
                moving++
                minStep = minOf(minStep, displacement)
                maxStep = maxOf(maxStep, displacement)
            }
        }
        val reflectionCount = cars.sumOf { (it.mobilityModel as RandomDirection).reflectionCount }
        println(
            "I2: RandomDirection steps=$STEPS cars=$CARS moving=$moving zero=$zeroSteps " +
                "plain=$plainSteps reflected=$reflectedSteps reflections=$reflectionCount " +
                "min=$minStep max=$maxStep vmax=$V_MAX",
        )
        assertEquals(0L, zeroSteps, "I2: every step must displace the car (wait 0)")
        assertTrue(moving > 0, "I2: no moving step observed")
        assertTrue(plainSteps > 0, "I2: no step without a wall crossing observed")
        assertTrue(reflectedSteps > 0, "I2: no reflecting step observed")
        assertTrue(reflectionCount > 0, "I2: reflectionCount is 0")
        assertTrue(maxStep <= V_MAX + EPS, "I2: largest step $maxStep is above vmax=$V_MAX")
    }

    /**
     * I3: Random Waypoint step lengths.
     *
     * Same setup as I2 with RandomWaypoint, wait 0, seed 0. With no wait every step displaces the
     * car, so every displacement is > 0 and at most the speed chosen for the current leg
     * (`currentSpeed + 1e-9`), read after the move, hence at most `vmax + 1e-9`. A leg of length `d`
     * at speed `s` takes `ceil(d / s)` steps: `s` metres per step and one arrival step of the
     * remaining `r = d - (n - 1) s` in `(0, s]`, so a partial arrival step below `vmin` occurs, and
     * the largest step is above `vmin`. (the SmartIoT2025 version moved `d / floor(d / s)` in `[s, 2s)` and the largest
     * step exceeded `vmax`, B11; that assertion and the `>= vmin` lower bound are gone.)
     */
    @Test
    fun randomWaypointStepLengths() {
        val cars = VvSupport.makeCars("RandomWaypoint", 5000, 5000, V_MIN, V_MAX, 0, CARS, Random(0))
        var moving = 0L
        var zeroSteps = 0L
        var shortSteps = 0L
        var minStep = Double.MAX_VALUE
        var maxStep = 0.0
        for (step in 0 until STEPS) {
            for (car in cars) {
                val model = car.mobilityModel as RandomWaypoint
                val x0 = car.position.x
                val y0 = car.position.y
                car.move()
                val displacement = hypot(car.position.x - x0, car.position.y - y0)
                val speed = model.currentSpeed
                if (displacement == 0.0) {
                    zeroSteps++
                    continue
                }
                if (displacement > speed + EPS) {
                    fail(
                        "I3: RandomWaypoint displacement $displacement exceeds currentSpeed $speed " +
                            "at step $step, car ${car.id}",
                    )
                }
                moving++
                if (displacement < V_MIN) shortSteps++
                minStep = minOf(minStep, displacement)
                maxStep = maxOf(maxStep, displacement)
            }
        }
        println(
            "I3: RandomWaypoint steps=$STEPS cars=$CARS moving=$moving zero=$zeroSteps " +
                "min=$minStep max=$maxStep short(<$V_MIN)=$shortSteps vmax=$V_MAX",
        )
        assertEquals(0L, zeroSteps, "I3: wait 0 must have no zero-displacement step")
        assertTrue(moving > 0, "I3: no moving step observed")
        assertTrue(maxStep <= V_MAX + EPS, "I3: largest step $maxStep is above vmax=$V_MAX")
        assertTrue(maxStep > V_MIN, "I3: largest step $maxStep does not exceed vmin=$V_MIN")
        assertTrue(
            shortSteps > 0,
            "I3: no partial arrival step with 0 < displacement < vmin=$V_MIN was observed",
        )
    }

    /**
     * I4: an Enterprise step never exceeds the current speed.
     *
     * W = L = 5000, speeds 5-15 m/s, wait 0, n = 20, 2000 steps, seed 0. Every step displacement is
     * at most the model's current speed in m/s `currentSpeedMps`, and so at most `vmax = 15`. Since
     * F12 the speed is kept in km/h as a Double (the SmartIoT2025 version kept an integer m/s `speed` read by
     * reflection, B15; B18 truncated the km/h changes), so the initial speed and the applied
     * changes are no longer whole m/s.
     *
     * The bound is **not** `[5, 15]`: at a boundary strike the step is folded specularly
     * (`foldAxis`; the SmartIoT2025 version mirrored the position with
     * `x = 2 * width - x` and a direction turn of 180 degrees), which shortens the step below the
     * minimum speed (e.g. 5 m/s at y = 4998 gives 1 m). The current speed is read from the public
     * `currentSpeedMps` before the move, which is the speed used for that step: the speed changes
     * only after the position update, at every 5th call. The first step of each car is exempt
     * because `move()` draws the initial speed there. On a step that does not touch a boundary the
     * displacement equals the current speed; a boundary-folded step is strictly shorter (the
     * printed `maxRatio`, the largest displacement/speed ratio, is at most 1). The test also
     * asserts that at least one step shorter than `vmin` occurs, documenting the folding above
     * (with the seeded stream of F1 the count is the same on every build).
     */
    @Test
    fun enterpriseStepLengths() {
        val cars = VvSupport.makeCars("Enterprise", 5000, 5000, V_MIN, V_MAX, 0, 20, Random(0))
        var moving = 0L
        var zeroSteps = 0L
        var shortSteps = 0L
        var maxStep = 0.0
        var maxStepRatio = 0.0
        for (step in 0 until STEP_COUNT_ENTERPRISE) {
            for (car in cars) {
                val model = car.mobilityModel as Enterprise
                val speed = model.currentSpeedMps
                val x0 = car.position.x
                val y0 = car.position.y
                car.move()
                val displacement = hypot(car.position.x - x0, car.position.y - y0)
                if (step > 0) {
                    if (displacement > speed + EPS) {
                        fail(
                            "I4: Enterprise displacement $displacement exceeds the current speed $speed " +
                                "at step $step, car ${car.id}",
                        )
                    }
                    if (displacement > V_MAX + EPS) {
                        fail("I4: Enterprise displacement $displacement exceeds vmax=$V_MAX at step $step")
                    }
                    if (speed > 0.0) maxStepRatio = maxOf(maxStepRatio, displacement / speed)
                }
                if (displacement == 0.0) {
                    zeroSteps++
                } else {
                    moving++
                }
                if (displacement < V_MIN - EPS) shortSteps++
                maxStep = maxOf(maxStep, displacement)
            }
        }
        println(
            "I4: Enterprise steps=$STEP_COUNT_ENTERPRISE cars=20 moving=$moving zero=$zeroSteps " +
                "short=$shortSteps maxStep=$maxStep maxRatio=${"%.6f".format(maxStepRatio)} vmax=$V_MAX",
        )
        assertTrue(moving > 0, "I4: no moving step observed")
        assertTrue(maxStep <= V_MAX + EPS, "I4: largest step $maxStep exceeds vmax=$V_MAX")
        assertTrue(maxStepRatio <= 1.0 + EPS, "I4: largest displacement/speed ratio $maxStepRatio exceeds 1")
        assertTrue(
            shortSteps > 0,
            "I4: no step shorter than vmin=$V_MIN (the boundary-folding case) was observed",
        )
    }

    private companion object {
        /** Minimum trip speed in m/s (spec rows I1-I4: v 5-15). */
        const val V_MIN = 5.0

        /** Maximum trip speed in m/s. */
        const val V_MAX = 15.0

        /** Cars per model in I1-I3 (spec: n = 50). */
        const val CARS = 50

        /** Steps in I1-I3 (spec: steps 5000). */
        const val STEPS = 5000

        /** Steps in I4 (spec: n = 20, steps 2000). */
        const val STEP_COUNT_ENTERPRISE = 2000

        /** Absolute tolerance for the step-length comparisons (spec: 1e-9). */
        const val EPS = 1e-9

        /** Minimum speed in m/s of the I1 Enterprise Area(10, 10) case (V10 fixture: 25-30 m/s). */
        const val FAST_V_MIN = 25.0

        /** Maximum speed in m/s of the I1 Enterprise Area(10, 10) case. */
        const val FAST_V_MAX = 30.0

        /** Steps of the I1 Enterprise Area(10, 10) case (V10 fixture: 2000 steps). */
        const val FAST_STEPS = 2000
    }
}
