// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The exact wall crossings of [foldAxis].
 *
 * A case is a triple `(start, step, size)` whose start lies in `[0, size]` (the precondition of
 * the [foldAxis] KDoc); the expected value is `foldAxis(start + step, size) = (position, crossings)`.
 * The position is compared with absolute tolerance 1e-12, the crossing count exactly.
 */
class GeometryTest {
    /** One triple `(start, step, size)` and its expected `foldAxis(start + step, size)`. */
    private data class Case(
        val start: Double,
        val step: Double,
        val size: Double,
        val position: Double,
        val crossings: Int,
    )

    /**
     * V6: the eight vectors of the spec: one reflection at a vertical wall, a step longer than
     * twice the box, a start on the lower wall, a reflection just before and exactly at the upper
     * wall, a touch at `p = size` (counts as one crossing), a step of 0 away from the walls, and a
     * negative step.
     */
    @Test
    fun foldAxisExact() {
        val cases = listOf(
            Case(9.5, 2.0, 10.0, 8.5, 1), // p = 11.5: 11.5 mod 20 = 11.5 > 10, so 20 - 11.5
            Case(1.0, 10.0, 5.0, 1.0, 2), // p = 11: 11 mod 10 = 1, floor(11 / 5) = 2
            Case(0.0, 0.5, 10.0, 0.5, 0), // start on the lower wall, no crossing
            Case(4999.0, 10.0, 5000.0, 4991.0, 1), // p = 5009: 10 000 - 5009 = 4991
            Case(5000.0, 10.0, 5000.0, 4990.0, 1), // p = 5010: 10 000 - 5010 = 4990
            Case(5000.0, 0.0, 5000.0, 5000.0, 1), // touch at p = size counts as one crossing
            Case(3.0, 0.0, 10.0, 3.0, 0), // a step of 0 away from the walls
            Case(1.0, -10.0, 5.0, 1.0, 2), // p = -9: -9 mod 10 = 1, |floor(-9 / 5)| = 2
        )
        for (case in cases) {
            val result = foldAxis(case.start + case.step, case.size)
            assertEquals(
                case.position,
                result.position,
                1e-12,
                "V6: foldAxis(${case.start} + ${case.step}, ${case.size}).position",
            )
            assertEquals(
                case.crossings,
                result.crossings,
                "V6: foldAxis(${case.start} + ${case.step}, ${case.size}).crossings",
            )
        }
        println(
            "V6: foldAxis ${cases.size} vectors (start + step, size) -> (position, crossings): " +
                cases.joinToString("; ") {
                    "(${it.start} + ${it.step}, ${it.size}) -> (${it.position}, ${it.crossings})"
                },
        )
    }
}
