// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Validation of `SimulationConfig` on construction.
 *
 * The base configuration is a valid thesis-like configuration; each case changes one field to an
 * invalid value and expects `IllegalArgumentException` whose message names the field (B5: NaN for
 * `history >= duration`; B7: truncation of a non-integer radius). The valid boundary
 * `history = duration` must still construct.
 */
class SimulationConfigTest {
    /** The V1 base configuration: `(5, Area(5000, 5000), 60, 50.0, RandomWaypoint, 5.0, 15.0, 0, 1, -1, "")`. */
    private fun base(): SimulationConfig = SimulationConfig(
        carCount = 5,
        area = Area(5000, 5000),
        duration = 60,
        radius = 50.0,
        mobilityModelType = "RandomWaypoint",
        tripMinSpeed = 5.0,
        tripMaxSpeed = 15.0,
        waitTime = 0,
        seed = 1L,
        history = -1,
        logFile = "",
    )

    /**
     * V1: every invalid field is rejected on construction with a message naming the field.
     */
    @Test
    fun validationRejectsInvalidConfigs() {
        val valid = base()
        val invalid: List<Pair<String, () -> SimulationConfig>> = listOf(
            "radius" to { valid.copy(radius = 50.5) },
            "radius" to { valid.copy(radius = -1.0) },
            "duration" to { valid.copy(duration = 0) },
            "carCount" to { valid.copy(carCount = 0) },
            "area" to { valid.copy(area = Area(0, 5000)) },
            "tripMinSpeed" to { valid.copy(tripMinSpeed = -1.0) },
            "tripMaxSpeed" to { valid.copy(tripMaxSpeed = 4.0) },
            "waitTime" to { valid.copy(waitTime = -1) },
            "history" to { valid.copy(history = 61) },
        )
        for ((field, make) in invalid) {
            val error = assertFailsWith<IllegalArgumentException>("$field must be validated") { make() }
            val message = error.message ?: ""
            assertTrue(message.contains(field), "V1: message for $field must name the field, was: $message")
            println("V1: rejected $field: $message")
        }
        val boundary = valid.copy(history = 60)
        assertEquals(60, boundary.history, "V1: history = duration must construct")
        println("V1: valid boundary history=duration=60 constructed")
    }
}
