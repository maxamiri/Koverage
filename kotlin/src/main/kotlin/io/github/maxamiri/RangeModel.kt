// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

/**
 * A range model of `engine.md` DEF-10: the integer predicate that decides which cells a device
 * at a position covers.
 *
 * A model is the pair of total functions of DEF-10: [box] returns the closed cell box
 * `(i0, i1, j0, j1)` that may hold covered cells (the core clips it to the grid `G`), and
 * [covers] decides a cell inside that box. Both functions are integer-only and deterministic.
 * The `disk` model is DEF-3 and the `reach` model is DEF-13.
 */
interface RangeModel {
    /** The model name of `--range` and of the `range=` line of a v2 output file. */
    val name: String

    /**
     * The inclusive cell box `[i0, i1, j0, j1]` that may be covered by a device at ([xCm], [yCm]),
     * with `i0 <= i1` and `j0 <= j1`. The core clips the box to `G`.
     */
    fun box(xCm: Int, yCm: Int): IntArray

    /**
     * True iff cell ([i], [j]) is covered by a device at ([xCm], [yCm]); the core calls it only
     * for cells of the closed box of [box].
     */
    fun covers(xCm: Int, yCm: Int, i: Int, j: Int): Boolean

    /** True iff the model reads the per-row `reach_cm` column of a `kvtrace 2` trace (DEF-13). */
    val perRowReach: Boolean
        get() = false

    /**
     * Sets the reach in centimetres of the row about to be marked (the `reach` model, DEF-13).
     * A model without a reach column ignores the call.
     */
    fun setReach(reachCm: Int) {}
}

/**
 * The disk range model (DEF-3, `disk`): radius [radiusM] metres, a box of `anchor ± r` and the
 * predicate `(i − ax)² + (j − ay)² ≤ r²`.
 *
 * @property radiusM the radius in metres; `0 <= radiusM <= 10^6` (REQ-E-4, E21).
 */
class DiskRange(val radiusM: Int) : RangeModel {
    init {
        if (radiusM < 0 || radiusM > MAX_RADIUS_M) {
            throw CoreException("E21", "radius must be an integer in 0..$MAX_RADIUS_M, was $radiusM")
        }
    }

    override val name: String
        get() = "disk"

    override fun box(xCm: Int, yCm: Int): IntArray {
        val ax = xCm / 100
        val ay = yCm / 100
        return intArrayOf(ax - radiusM, ax + radiusM, ay - radiusM, ay + radiusM)
    }

    override fun covers(xCm: Int, yCm: Int, i: Int, j: Int): Boolean {
        val dx = (i - xCm / 100).toLong()
        val dy = (j - yCm / 100).toLong()
        val r = radiusM.toLong()
        return dx * dx + dy * dy <= r * r
    }

    companion object {
        /** Largest radius of the envelope `V` (REQ-E-4): `10^6` metres. */
        const val MAX_RADIUS_M: Int = 1_000_000
    }
}

/**
 * The reach range model (DEF-13, `reach`): the sampled reach `reach_cm` of the row, carried by a
 * `kvtrace 2` trace. The cell `(i, j)` is covered iff `d2 <= (R·R) div 10^4` and the loop box has
 * half-width `R div 100` around the anchor.
 *
 * [setReach] must be called with the reach of the row before [box] and [covers]; the core does so
 * for every row of a `kvtrace 2` trace.
 */
class ReachRange : RangeModel {
    private var currentReachCm: Int = 0

    override val name: String
        get() = "reach"

    override val perRowReach: Boolean
        get() = true

    override fun setReach(reachCm: Int) {
        if (reachCm < 0 || reachCm > KvTrace.MAX_REACH_CM) {
            throw CoreException("E13", "reach_cm $reachCm outside 0..${KvTrace.MAX_REACH_CM}")
        }
        currentReachCm = reachCm
    }

    /** The reach (centimetres) of the current row. */
    fun reachCm(): Int = currentReachCm

    override fun box(xCm: Int, yCm: Int): IntArray {
        val ax = xCm / 100
        val ay = yCm / 100
        val half = currentReachCm / 100
        return intArrayOf(ax - half, ax + half, ay - half, ay + half)
    }

    override fun covers(xCm: Int, yCm: Int, i: Int, j: Int): Boolean {
        val dx = (i - xCm / 100).toLong()
        val dy = (j - yCm / 100).toLong()
        val reach = currentReachCm.toLong()
        return dx * dx + dy * dy <= reach * reach / 10_000L
    }
}

/** The range-model registry of `--range` (engine.md REQ-E-2, REQ-E-23, REQ-E-26). */
object RangeModels {
    /**
     * The range model named [name] (`disk` or `reach`) with its arguments [args].
     *
     * For `disk` the argument `radius_m` is required; for `reach` no argument is used. An
     * unknown name is `E23` (exit 4 in the CLI), a bad or missing radius is `E21`.
     */
    fun from(name: String, args: Map<String, String> = emptyMap()): RangeModel = when (name) {
        "disk" -> {
            val radius = args["radius_m"]
                ?: throw CoreException("E21", "range model 'disk' needs the argument radius_m")
            val r = radius.toIntOrNull()
                ?: throw CoreException("E21", "radius must be an integer in 0..${DiskRange.MAX_RADIUS_M}, was $radius")
            DiskRange(r)
        }
        "reach" -> ReachRange()
        else -> throw CoreException("E23", "unknown range model '$name'")
    }
}
