// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TC-49 of `conformance.md` §3.2 and TC-36: each generator is compared to its model class
 * driven directly.
 *
 * For the three default reference lines of `conformance.md` §7 (GaussMarkov, Boundless,
 * SmoothRandom) and the seeds 42, 1001 and 1002: the rows of the trace the generator writes
 * (`KvTraceGen.generateRows`, spec mode) are compared with the model class built directly on the
 * same device stream `StreamRng(seed(seed64, k))` (REQ-P-1) after 2 initial-position draws. Every
 * step: the anchor `x_cm div 100` equals `floor(x)` and `100·x − x_cm ∈ [0, 1)` (TC-49: "equal
 * anchors; `100x − x_cm ∈ [0,1)`"), so the class and the generator are the same positions before
 * the quantisation of `trace-format.md` REQ-T-9.
 */
class GeneratorEquivalenceTest {
    private val gaussMarkovLine =
        "5,5000,5000,600,50,GaussMarkov,5,15,0,42,-1,,alpha=0.75;meanSpeed=10;velocityStdDev=2"
    private val boundlessLine =
        "5,5000,5000,600,50,Boundless,5,15,0,42,-1,,maxAccel=1.5;maxTurn=1.5707963267948966"
    private val smoothRandomLine =
        "5,5000,5000,600,50,SmoothRandom,5,15,0,42,-1,,prefSpeeds=5:0.25|10:0.25|15:0.25;" +
            "maxAccel=1;minAccel=-1;speedChangeRate=0.016666666666666666;" +
            "directionChangeRate=0.016666666666666666;curveTimeMin=2;curveTimeMax=10"

    private val plainLines = listOf("RandomWaypoint", "RandomDirection", "Enterprise")
        .map { "5,5000,5000,600,50,$it,5,15,0,42,-1," }

    /** The line with its `seed` field (column 10) replaced by [seed]. */
    private fun withSeed(line: String, seed: Long): String {
        val fields = line.split(',').toMutableList()
        fields[9] = seed.toString()
        return fields.joinToString(",")
    }

    /**
     * Compares the generator's rows of [line] with the model class driven directly, for every
     * device and every step; returns the number of rows checked.
     */
    private fun checkEquivalence(line: String): Int {
        val cfg = KvTraceGen.config(line)
        val trace = KvTraceGen.generateRows(line)
        val rows = trace.rows
        assertEquals(cfg.carCount * cfg.duration, rows.size, "the row count of $line")
        val w = cfg.area.width.toDouble()
        val h = cfg.area.height.toDouble()
        for (k in 0 until cfg.carCount) {
            val rng = StreamRng(seed(cfg.seed, k.toLong()))
            val x = rng.nextDouble(w)
            val y = rng.nextDouble(h)
            val model = makeModel(cfg, rng)
            val car = Car(k, Point(x, y), model)
            for (t in 1..cfg.duration) {
                car.move()
                val row = rows[(t - 1) * cfg.carCount + k]
                assertEquals(t, row.t, "row time of $line")
                assertEquals(k, row.id, "row id of $line")
                assertEquals(floor(car.position.x).toInt(), row.xCm / 100, "anchor x of $line t=$t id=$k")
                assertEquals(floor(car.position.y).toInt(), row.yCm / 100, "anchor y of $line t=$t id=$k")
                val ex = 100.0 * car.position.x - row.xCm
                val ey = 100.0 * car.position.y - row.yCm
                assertTrue(ex >= 0.0 && ex < 1.0, "100x - x_cm in [0,1) of $line t=$t id=$k, was $ex")
                assertTrue(ey >= 0.0 && ey < 1.0, "100y - y_cm in [0,1) of $line t=$t id=$k, was $ey")
            }
        }
        return rows.size
    }

    /**
     * TC-49: the GaussMarkov generator trace equals the GaussMarkov class driven directly, seeds
     * 42, 1001 and 1002; equal anchors and `100·x − x_cm ∈ [0, 1)` at every step.
     */
    @Test
    fun tc49GaussMarkovGeneratorEqualsTheClass() {
        var checked = 0
        for (seedValue in listOf(42L, 1001L, 1002L)) {
            val line = withSeed(gaussMarkovLine, seedValue)
            val n = checkEquivalence(line)
            checked += n
            println("TC-49 GaussMarkov seed=$seedValue: $n rows, anchors equal, 100x - x_cm in [0,1)")
        }
        assertEquals(3 * 3000, checked, "TC-49: three seeds of 5 cars x 600 steps")
    }

    /**
     * The same class equivalence for Boundless and SmoothRandom, seeds 42, 1001 and 1002.
     */
    @Test
    fun boundlessAndSmoothRandomGeneratorsEqualTheirClasses() {
        for ((name, line0) in listOf("Boundless" to boundlessLine, "SmoothRandom" to smoothRandomLine)) {
            for (seedValue in listOf(42L, 1001L, 1002L)) {
                val line = withSeed(line0, seedValue)
                val n = checkEquivalence(line)
                println("class equivalence $name seed=$seedValue: $n rows, anchors equal, 100x - x_cm in [0,1)")
            }
        }
    }

    /** The same class equivalence for the three models without `modelParams` (TC-36), three seeds. */
    @Test
    fun plainGeneratorsEqualTheirClasses() {
        for (line0 in plainLines) {
            for (seedValue in listOf(42L, 1001L, 1002L)) {
                val n = checkEquivalence(withSeed(line0, seedValue))
                assertEquals(3000, n, "TC-36: 5 cars x 600 steps of $line0")
            }
        }
    }
}
