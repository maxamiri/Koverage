// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * I10 and I11 of the validation tests: same seed -> same result.
 *
 * I10 runs the generated trace of the RandomWaypoint and RandomDirection lines twice through the
 * core and requires bit-equal results (`assertEquals(a, b, 0.0)`).
 *
 * I11 is the same check for Enterprise.
 * `Enterprise.generateValue` draws from the seeded `random` stream instead of the
 * unseeded `Math.random()`, so Enterprise results are reproducible from the seed.
 *
 * The spec row I10 fixes W = L = 5000, n = 5, r = 50, duration 60 and seed 12345; the fields it
 * does not name are set to the values used throughout the V&V tests: speeds 5-15 m/s, wait 0,
 * history -1 (cumulative union over the whole run, the metric of chapter 3) and no log file.
 * The run is the core on the generated trace of the line: the two
 * independent generations give the same trace bytes and the same value.
 */
class SameSeedTest {
    /**
     * I10: the same seed gives the same result for RandomWaypoint and RandomDirection.
     *
     * Two independent generations of the same line (seed 12345) return bit-equal values
     * for each model.
     */
    @Test
    fun sameSeedGivesSameResult() {
        for (model in listOf("RandomWaypoint", "RandomDirection")) {
            val line = VvSupport.lineOf(config(model))
            val first = VvSupport.percentage(VvSupport.coverageRun(line))
            val second = VvSupport.percentage(VvSupport.coverageRun(line))
            assertEquals(first, second, 0.0, "I10: $model seed 12345: two runs differ ($first vs $second)")
            println("I10: $model seed=12345 result=$first (bit-equal on a second generation)")
        }
    }

    /**
     * I11: Enterprise reproducibility.
     *
     * Same as I10 with Enterprise. `Enterprise.generateValue`
     * draws with the seeded `random` (not `Math.random()`), so two independent generations
     * of the same line (seed 12345) return bit-equal results.
     */
    @Test
    fun enterpriseSameSeedIsReproducible() {
        val line = VvSupport.lineOf(config("Enterprise"))
        val first = VvSupport.percentage(VvSupport.coverageRun(line))
        val second = VvSupport.percentage(VvSupport.coverageRun(line))
        assertEquals(
            first,
            second,
            0.0,
            "I11: Enterprise seed 12345: two runs differ ($first vs $second)",
        )
        println("I11: Enterprise seed=12345 result=$first (bit-equal on a second generation)")
    }

    /** The I10/I11 configuration: W = L = 5000, n = 5, r = 50, duration 60, seed 12345. */
    private fun config(model: String) = SimulationConfig(
        carCount = 5,
        area = Area(5000, 5000),
        duration = 60,
        radius = 50.0,
        mobilityModelType = model,
        tripMinSpeed = 5.0,
        tripMaxSpeed = 15.0,
        waitTime = 0,
        seed = 12345,
        history = -1,
        logFile = "",
    )
}
