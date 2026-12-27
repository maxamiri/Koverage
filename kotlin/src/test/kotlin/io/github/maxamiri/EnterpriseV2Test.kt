// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The Enterprise model, cases V8, V9 and V10.
 *
 * V9 (Step 5, F11 and F17) is the Enterprise class lookup above 100 km/h; V8 (Step 6, F12) is the
 * whole-km/h speed change; V10 (Step 7, F13) is the boundary fold: a speed larger than the area
 * dimension keeps every position inside the area.
 *
 * Before the fix the class lookup `x in it.min until it.max` found no class for `x >= 100` km/h
 * because the last table row ends at 100 (B17; the publication's last class is the open-ended
 * "Class 60+"). Since F11 the last class is open-ended: `generateValue`
 * with `x` in {100, 101, 120, 150, 200, 400} returns a value of the speed range 0..80 or of the
 * direction range 0..180 without an exception, and the `ComputeModels` functions return the
 * parameters of the last class; 0 km/h returns class 0-20 and a negative speed throws.
 */
class EnterpriseV2Test {
    /**
     * V9: `generateValue` above 100 km/h, and the parameter lookups at 0, 120 and -1 km/h.
     *
     * `Enterprise(Area(100, 100), 5.0, 30.0, 0, Random(1))`; for x in {100, 101, 120, 150, 200,
     * 400}: `generateValue(x, speedParams)` in 0..80 and `generateValue(x, directionParams)` in
     * 0..180, no exception, and the class selected is the last one. `getSpeedModelParams(120.0) =
     * (0.5937, 0.0999)`, `getDirectionModelParams(120.0) = (0.7830, 0.0999)`,
     * `getSpeedModelParams(0.0) = (0.7186, 0.0999)`; `getSpeedModelParams(-1.0)` throws
     * `IllegalArgumentException`. The pair values are compared with tolerance 1e-12.
     *
     * Also checks the class boundaries against the thesis labels 1-19, 20-39, 40-59, 60+
     * (checked at 19/20/39/40/59/60): `selectClass` returns 0-20, 20-40,
     * 40-60 and the last class respectively.
     */
    @Test
    fun classLookupAbove100() {
        val enterprise = Enterprise(Area(100, 100), 5.0, 30.0, 0, KotlinRandomRng(Random(1)))
        val lastSpeedClass = EnterpriseParams.speedClasses.last()
        for (x in speedsAbove100) {
            assertEquals(
                lastSpeedClass,
                selectClass(x, enterprise.speedParams),
                "V9: x=$x km/h must select the open-ended last speed class",
            )
            val speedChange = enterprise.generateValue(x, enterprise.speedParams)
            assertTrue(
                speedChange in 0..80,
                "V9: generateValue($x, speedParams) = $speedChange is outside 0..80",
            )
            val directionChange = enterprise.generateValue(x, enterprise.directionParams)
            assertTrue(
                directionChange in 0..180,
                "V9: generateValue($x, directionParams) = $directionChange is outside 0..180",
            )
            println(
                "V9: x=$x km/h -> speed change $speedChange (0..80), " +
                    "direction change $directionChange (0..180), class ${lastSpeedClass.min}-${lastSpeedClass.max}",
            )
        }
        for ((x, expected) in boundaryClasses) {
            val cls = selectClass(x, enterprise.speedParams)
            assertEquals(expected.first, cls.min, "V9: class of $x km/h: min")
            assertEquals(expected.second, cls.max, "V9: class of $x km/h: max")
        }
        println(
            "V9: class boundaries 19->0-20, 20->20-40, 39->20-40, 40->40-60, 59->40-60, 60->60-100 (thesis labels)",
        )
        assertParams(0.5937, 0.0999, getSpeedModelParams(120.0), "V9: getSpeedModelParams(120.0)")
        assertParams(0.7830, 0.0999, getDirectionModelParams(120.0), "V9: getDirectionModelParams(120.0)")
        assertParams(0.7186, 0.0999, getSpeedModelParams(0.0), "V9: getSpeedModelParams(0.0)")
        assertFailsWith<IllegalArgumentException>("V9: getSpeedModelParams(-1.0) must throw") {
            getSpeedModelParams(-1.0)
        }
        println(
            "V9: getSpeedModelParams(120.0)=(0.5937, 0.0999), getDirectionModelParams(120.0)=(0.7830, 0.0999), " +
                "getSpeedModelParams(0.0)=(0.7186, 0.0999), getSpeedModelParams(-1.0) throws",
        )
    }

    /**
     * V8: an Enterprise speed change is a whole number of km/h.
     *
     * `Enterprise(Area(1_000_000, 1_000_000), 5.0, 25.0, 0, Random(1))`: `vMinKmh` = 18.0 and
     * `vMaxKmh` = 90.0 km/h. One car at (500000, 500000); 5005 moves; `currentSpeedKmh` is read
     * after each move. The value after move 1 is the continuous initial speed, not a change; the
     * speed is updated at moves 5, 10, ..., 5005 (1001 update events, one every 5 moves), and a
     * change is `delta = currentSpeedKmh(after move n) - currentSpeedKmh(after move n - 1)` at one
     * of those n. A change is clamped when its new speed equals a bound (18.0 or 90.0 km/h) and
     * unclamped otherwise.
     *
     * (a) every unclamped change is a whole number of km/h: `|delta - round(delta)| <= 1e-9` and
     * `|delta| <= 80`. A non-integer delta can only be a clamp, because the initial speed is
     * continuous (89.7 + 5 -> 90 gives delta = 0.3) and every speed after the first clamp is a
     * bound plus an integer; at most one such change per run, ending at 18.0 or 90.0 km/h.
     * (b) with the unclamped changes as the denominator, the fraction with `1 <= |delta| <= 3` is
     * in [0.05, 0.40] (expected about 0.23 = M4's P(1 <= k <= 3) = 0.2344 for b = 0.0999 before
     * conditioning on the change not being clamped; the SmartIoT2025 version gives 0 because `(x / 3.6).toInt()`
     * mapped 0-3 km/h on to 0 m/s), and at least one such change occurs.
     */
    @Test
    fun speedChangesAreWholeKmh() {
        val model = Enterprise(Area(1_000_000, 1_000_000), 5.0, 25.0, 0, KotlinRandomRng(Random(1)))
        val car = Car(0, Point(500_000.0, 500_000.0), model)
        val vMinKmh = 5.0 * 3.6
        val vMaxKmh = 25.0 * 3.6
        assertEquals(18.0, vMinKmh, 0.0, "V8: vMinKmh is 18.0 km/h")
        assertEquals(90.0, vMaxKmh, 0.0, "V8: vMaxKmh is 90.0 km/h")
        val speeds = DoubleArray(MOVES + 1)
        speeds[0] = model.currentSpeedKmh // 0.0 before the first move
        for (move in 1..MOVES) {
            car.move()
            speeds[move] = model.currentSpeedKmh
        }
        val initialSpeed = speeds[1]
        assertTrue(
            initialSpeed >= vMinKmh && initialSpeed <= vMaxKmh,
            "V8: the initial speed $initialSpeed km/h is outside [$vMinKmh, $vMaxKmh]",
        )
        var updates = 0
        var clamped = 0
        var unclamped = 0
        var nonIntegerChanges = 0
        var smallChanges = 0
        var maxAbsChange = 0.0
        for (move in UPDATE_INTERVAL..MOVES step UPDATE_INTERVAL) {
            val after = speeds[move]
            val delta = after - speeds[move - 1]
            updates++
            val clampedChange = after == vMinKmh || after == vMaxKmh
            val whole = abs(delta - round(delta)) <= WHOLE_TOL
            if (clampedChange) clamped++ else unclamped++
            if (!whole) {
                nonIntegerChanges++
                assertTrue(
                    clampedChange,
                    "V8: unclamped change $delta km/h at move $move is not a whole number of km/h",
                )
            }
            if (abs(delta) > MAX_CHANGE + WHOLE_TOL) {
                fail("V8: change $delta km/h at move $move exceeds $MAX_CHANGE km/h")
            }
            if (!clampedChange && abs(delta) >= 1.0 && abs(delta) <= 3.0) smallChanges++
            maxAbsChange = maxOf(maxAbsChange, abs(delta))
        }
        val fraction = smallChanges.toDouble() / unclamped
        println(
            "V8: updates=$updates clamped=$clamped unclamped=$unclamped nonInteger=$nonIntegerChanges " +
                "small(1..3 km/h)=$smallChanges fraction=${"%.3f".format(fraction)} " +
                "maxAbsChange=$maxAbsChange initialSpeed=$initialSpeed",
        )
        assertEquals(1001, updates, "V8: the speed is updated at moves 5, 10, ..., 5005")
        assertTrue(unclamped > 0, "V8: no unclamped change observed")
        assertTrue(clamped > 0, "V8: no clamped change observed")
        assertTrue(nonIntegerChanges <= 1, "V8: $nonIntegerChanges non-integer changes, at most one expected")
        assertTrue(maxAbsChange <= MAX_CHANGE + WHOLE_TOL, "V8: largest |delta| $maxAbsChange exceeds $MAX_CHANGE")
        assertTrue(smallChanges >= 1, "V8: no change of 1..3 km/h occurred")
        assertTrue(
            fraction >= 0.05 && fraction <= 0.40,
            "V8: fraction of unclamped changes of 1..3 km/h is $fraction, outside [0.05, 0.40]",
        )
    }

    /**
     * V10: an Enterprise speed larger than the area stays inside.
     *
     * The model is `Enterprise(Area(10, 10), 25.0, 30.0, 0, ...)`: speeds of 25-30 m/s in a
     * 10 m x 10 m area, so every step crosses two or three walls per axis. 50 cars from
     * `VvSupport.makeCars("Enterprise", 10, 10, 25.0, 30.0, 0, 50, Random(7))`, 2000 steps. Every
     * position, after every step, satisfies `0 <= x <= 10` and `0 <= y <= 10` (exact inequalities,
     * tolerance 0); `reflectionCount > 0`; every displacement is at most `currentSpeedMps + 1e-9`.
     * The speed is read before the move (the speed used for that step, since the 5-second update
     * happens after the position update); on the first step of a car it is read after the move,
     * because `move()` draws the initial speed there and does not change it again in that call.
     *
     * the SmartIoT2025 version mirrored once per axis per step, which suits speeds up to the area
     * dimension; `foldAxis` applies as many reflections as the step needs.
     */
    @Test
    fun largeSpeedStaysInside() {
        val w = 10.0
        val l = 10.0
        val cars = VvSupport.makeCars(
            "Enterprise",
            w.toInt(),
            l.toInt(),
            FAST_V_MIN,
            FAST_V_MAX,
            0,
            FAST_CARS,
            Random(7),
        )
        var checked = 0L
        var multiCrossingSteps = 0L
        var maxStep = 0.0
        for (step in 0 until FAST_STEPS) {
            for (car in cars) {
                val model = car.mobilityModel as Enterprise
                val speedBefore = model.currentSpeedMps
                val crossingsBefore = model.reflectionCount
                val x0 = car.position.x
                val y0 = car.position.y
                car.move()
                val x = car.position.x
                val y = car.position.y
                val speed = if (step == 0) model.currentSpeedMps else speedBefore
                if (x < 0.0 || x > w || y < 0.0 || y > l) {
                    fail("V10: step=$step car=${car.id} left the area at ($x, $y)")
                }
                val displacement = hypot(x - x0, y - y0)
                if (displacement > speed + EPS) {
                    fail(
                        "V10: displacement $displacement exceeds currentSpeedMps $speed " +
                            "at step $step, car ${car.id}",
                    )
                }
                if (model.reflectionCount - crossingsBefore > 1) multiCrossingSteps++
                checked++
                maxStep = maxOf(maxStep, displacement)
            }
        }
        val reflections = cars.sumOf { (it.mobilityModel as Enterprise).reflectionCount }
        println(
            "V10: Enterprise Area(10,10) v 25-30 m/s cars=$FAST_CARS steps=$FAST_STEPS " +
                "positionsChecked=$checked reflections=$reflections " +
                "multiCrossingSteps=$multiCrossingSteps maxStep=$maxStep",
        )
        assertEquals(
            FAST_CARS.toLong() * FAST_STEPS,
            checked,
            "V10: one check per car per step",
        )
        assertTrue(reflections > 0, "V10: reflectionCount is 0")
        assertTrue(
            multiCrossingSteps > 0,
            "V10: no step crossed more than one wall, so the B19 case was not exercised",
        )
    }

    /** Asserts that a parameter pair equals (a, b) within 1e-12. */
    private fun assertParams(expectedA: Double, expectedB: Double, actual: Pair<Double, Double>, label: String) {
        assertEquals(expectedA, actual.first, 1e-12, "$label: a")
        assertEquals(expectedB, actual.second, 1e-12, "$label: b")
    }

    private companion object {
        /** Speeds of V9, all at or above the 100 km/h end of the last table row. */
        val speedsAbove100 = intArrayOf(100, 101, 120, 150, 200, 400)

        /** Class boundaries of the thesis labels: x (km/h) -> expected (min, max) of its class. */
        val boundaryClasses = mapOf(
            19 to (0 to 20),
            20 to (20 to 40),
            39 to (20 to 40),
            40 to (40 to 60),
            59 to (40 to 60),
            60 to (60 to 100),
        )

        /** Moves of V8 (spec: 5005 moves, 1001 update events). */
        const val MOVES = 5005

        /** Moves between two speed updates of V8 (the Enterprise update interval). */
        const val UPDATE_INTERVAL = 5

        /** Largest speed change in km/h drawn by `generateValue` (range 0..80). */
        const val MAX_CHANGE = 80.0

        /** Tolerance on a whole-number check of a change in km/h (spec: 1e-9). */
        const val WHOLE_TOL = 1e-9

        /** Minimum speed in m/s of V10 (Area(10, 10), 25-30 m/s: the step exceeds the area). */
        const val FAST_V_MIN = 25.0

        /** Maximum speed in m/s of V10. */
        const val FAST_V_MAX = 30.0

        /** Cars of V10 (spec: 50 cars). */
        const val FAST_CARS = 50

        /** Steps of V10 (spec: 2000 steps). */
        const val FAST_STEPS = 2000

        /** Absolute tolerance for the V10 step-length comparison (spec: 1e-9). */
        const val EPS = 1e-9
    }
}
