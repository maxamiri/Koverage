// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

// This file is Geometry.kt; ktlint's standard `filename` rule
// sees a single top-level class (`FoldResult`) and wants the file called FoldResult.kt; this name
// is kept (as in Version.kt for `KoverageVersion`).
@file:Suppress("ktlint:standard:filename")

package io.github.maxamiri

import kotlin.math.abs
import kotlin.math.floor

/**
 * Result of folding one coordinate of an unfolded straight-line path back into `[0, size]`.
 *
 * @property position The folded coordinate, in `[0, size]`.
 * @property crossings The number of wall crossings between the start (assumed in `[0, size]`)
 *   and the unfolded coordinate; touching a wall exactly counts as one.
 */
internal data class FoldResult(val position: Double, val crossings: Int)

/**
 * Folds the unfolded coordinate [p] of a particle moving with constant velocity in [0, size]
 * back into the box (specular reflection). [crossings] is the number of wall crossings
 * between the start (assumed in [0, size]) and [p]; touching a wall exactly counts as one.
 *
 * `foldAxis(x + d, size)` is the position reached after travelling the signed distance `d` from
 * a start `x` in `[0, size]`, with walls at `0` and `size` that reflect the velocity. The folded coordinate is the triangle wave of period `2 * size`:
 * `p mod 2 * size` in the first half period and `2 * size - (p mod 2 * size)` in the second.
 * The crossing count is `|floor(p / size)|`, so the direction component along the axis is
 * mirrored at every crossing (`crossings % 2 == 1` means a reversal).
 *
 * @param p The unfolded coordinate (start plus signed travel along the axis).
 * @param size Length of the axis; must be positive.
 * @return The folded position and the number of wall crossings.
 */
internal fun foldAxis(p: Double, size: Double): FoldResult {
    require(size > 0.0) { "size must be > 0, was $size" }
    val period = 2.0 * size
    val m = p.mod(period) // in [0, period)
    val folded = if (m <= size) m else period - m // in [0, size]
    val crossings = abs(floor(p / size)).toInt()
    return FoldResult(folded, crossings)
}
