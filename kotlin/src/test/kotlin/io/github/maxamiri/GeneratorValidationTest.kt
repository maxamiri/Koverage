// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The generator chapters' validation cases at generator level: §7 of
 * `generators/random-waypoint.md` (TC-37), `generators/random-direction.md` (TC-40, TC-41, TC-42)
 * and `generators/enterprise-markov.md` (TC-45, TC-46, TC-47, TC-48).
 *
 * Each case is built the way `KvTraceGen` builds a run: the configuration line is parsed by
 * [KvTraceGen.config]; device `k` draws from its own stream `StreamRng(seed(seed64, k))`
 * (REQ-P-1 of `prng.md`); its initial position is drawn first (`x = W·u`, then `y = H·u`); and the
 * model comes from [makeModel]. TC-41 uses that construction for 20 000 cars
 * of 4 000 steps and histograms the final positions (a trace of 80 million rows is not written).
 * TC-40, TC-42 and TC-48 name an angle and a speed that no configuration line fixes, so those two
 * draws come from [FixedRng].
 *
 * TC-38 uses the thin strip where the 1-D law
 * holds (W = 2000, L = 1, 20 equal bins of x, df 17, chi-square < 33.409), through the generator
 * path in spec mode, with the optional D2 central 4 x 4 part as its second test; both are below
 * (`tc38ThinStrip…`, `tc38D2…`). The earlier 20-bin x histogram of the 5 000 x 5 000 square
 * could not be met: the 1-D density is the law of a thin strip, and the 2-D product
 * is an approximation that is poor near the border; measured with the
 * generator's streams it gave chi-square 115.90 on 19 df.
 */
class GeneratorValidationTest {
    /** The triangle wave of period `2W` of `generators/random-direction.md` §4. */
    private fun triangle(p: Double, w: Double): Double {
        val m = p.mod(2.0 * w)
        return if (m <= w) m else 2.0 * w - m
    }

    /**
     * The two draws of the cases that name them: the angle ([angleDeg], the first draw) and the
     * speed (the second draw, used only with `minSpeed = maxSpeed`). Every other draw is 0.
     */
    private class FixedRng(private val angleDeg: Double) : Rng {
        override fun nextDouble(): Double = 0.0

        override fun nextDouble(until: Double): Double = 0.0

        override fun nextDouble(from: Double, until: Double): Double = angleDeg

        override fun nextInt(until: Int): Int = 0

        override fun nextBoolean(): Boolean = false
    }

    // ------------------------------------------------------------------------------- TC-42

    /**
     * TC-42 (fold unit vector row): `foldAxis(0, W) = (0, 0)`, `foldAxis(W, W) = (W, 1)`,
     * `foldAxis(1.5W, W) = (0.5W, 1)`, `foldAxis(−1, W) = (1, 1)`, `foldAxis(2.5W, W) = (0.5W, 2)`;
     * a touch at a wall counts one crossing — exact, at `W = 8` (the width of TC-42's car) and at
     * `W = 5000`.
     */
    @Test
    fun tc42FoldUnitVectorsAreExact() {
        for (w in listOf(8.0, 5000.0)) {
            val cases = listOf(
                Triple(0.0, 0.0, 0),
                Triple(w, w, 1),
                Triple(1.5 * w, 0.5 * w, 1),
                Triple(-1.0, 1.0, 1),
                Triple(2.5 * w, 0.5 * w, 2),
            )
            for ((p, position, crossings) in cases) {
                val folded = foldAxis(p, w)
                assertEquals(position, folded.position, 0.0, "TC-42: foldAxis($p, $w) position")
                assertEquals(crossings, folded.crossings, "TC-42: foldAxis($p, $w) crossings")
            }
            println("TC-42 fold vectors at W=$w: (0,0) (W,1) (0.5W,1) (1,1) (0.5W,2) exact")
        }
    }

    /**
     * TC-42 (triangle-wave row): one car starting at `(x, 5)` with `angleDeg = 0`, `speed = 10`,
     * `W = 8`. For `x = 0` (a wall touch every fourth step) and `x = 3`: the position follows the
     * triangle wave of period `2W = 16` m; the heading turns to `180° − θ` at each crossing; the
     * crossings are counted in `reflectionCount`.
     */
    @Test
    fun tc42TriangleWaveCarTurnsAtEveryCrossing() {
        val w = 8.0
        val speed = 10.0
        for (startX in listOf(0.0, 3.0)) {
            val model = RandomDirection(Area(8, 8), speed, speed, 0, FixedRng(0.0))
            val car = Car(0, Point(startX, 5.0), model)
            assertEquals(0.0, model.currentDirectionDeg, 0.0, "TC-42: the initial angleDeg = 0")
            assertEquals(speed, model.currentSpeed, 0.0, "TC-42: the initial speed = 10")
            var heading = 0.0
            var crossings = 0L
            val positions = DoubleArray(17)
            positions[0] = startX
            for (t in 1..16) {
                val before = model.reflectionCount
                car.move()
                assertEquals(
                    triangle(startX + speed * t, w),
                    car.position.x,
                    1e-9,
                    "TC-42: the triangle wave of period 2W at t=$t (start x=$startX)",
                )
                assertEquals(5.0, car.position.y, 1e-9, "TC-42: y stays 5 at t=$t (start x=$startX)")
                val stepCrossings = model.reflectionCount - before
                assertTrue(stepCrossings >= 1, "TC-42: a wall crossing in every step, t=$t")
                if (stepCrossings % 2 == 1L) heading = (180.0 - heading).mod(360.0)
                assertEquals(heading, model.currentDirectionDeg, 0.0, "TC-42: heading at t=$t")
                crossings += stepCrossings
                assertEquals(crossings, model.reflectionCount, "TC-42: the crossings counted at t=$t")
                positions[t] = car.position.x
            }
            for (t in 0..8) {
                assertEquals(positions[t], positions[t + 8], 1e-9, "TC-42: period 2W = 80 m at t=$t")
            }
            assertTrue(crossings >= 16L, "TC-42: the crossings accumulate, was $crossings")
            println("TC-42 car x=$startX: 16 steps, $crossings crossings, heading 0/180 by parity")
        }
    }

    // ------------------------------------------------------------------------------- TC-40

    /**
     * TC-40: the reference line twice is byte-identical, the step length equals the drawn speed
     * for every step that does not touch a wall (and never exceeds it), the positions stay in
     * `[0, W] × [0, L]`; and the 1-car run with a fixed angle (30°, 10 m/s, 8 × 8 m) travels
     * exactly `speed` per step along the specular (folded) path, which is the triangle wave on
     * the unfolded coordinate (RD-1: the path length, not the chord, is `speed` on a reflecting
     * step).
     */
    @Test
    fun tc40StepLengthOfTheReferenceLineAndOfTheFixedAngleRun() {
        val line = "5,5000,5000,600,50,RandomDirection,5,15,0,42,-1,"
        val cfg = KvTraceGen.config(line)
        val first = KvTraceGen.generateRows(line)
        val second = KvTraceGen.generateRows(line)
        assertEquals(first.rows, second.rows, "TC-40: the two runs of the line are the same rows")
        assertEquals(cfg.carCount * cfg.duration, first.rows.size, "TC-40: the row count of the line")
        for (k in 0 until cfg.carCount) {
            val rng = StreamRng(seed(cfg.seed, k.toLong()))
            val x = rng.nextDouble(cfg.area.width.toDouble())
            val y = rng.nextDouble(cfg.area.height.toDouble())
            val model = makeModel(cfg, rng) as RandomDirection
            val speedCm = 100.0 * model.currentSpeed
            val rows = first.rows.filter { it.id == k }
            var previous: TraceRow? = null
            var onSpeed = 0
            var shorter = 0
            for (row in rows) {
                assertTrue(row.xCm in 0..500_000 && row.yCm in 0..500_000, "TC-40: the position in the area")
                val p = previous
                if (p != null) {
                    val dx = (row.xCm - p.xCm).toDouble()
                    val dy = (row.yCm - p.yCm).toDouble()
                    val step = sqrt(dx * dx + dy * dy)
                    assertTrue(
                        step <= speedCm + 3.0,
                        "TC-40: step $step cm above the drawn speed $speedCm cm (car $k, t=${row.t})",
                    )
                    if (step >= speedCm - 3.0) onSpeed++ else shorter++
                }
                previous = row
            }
            assertTrue(onSpeed > 0, "TC-40: car $k has steps of its drawn speed $speedCm cm")
            println("TC-40 line car $k: speed=$speedCm cm, $onSpeed steps at speed, $shorter shorter")
        }

        val speed = 10.0
        val w = 8.0
        val model = RandomDirection(Area(8, 8), speed, speed, 0, FixedRng(30.0))
        val car = Car(0, Point(2.0, 3.0), model)
        assertEquals(30.0, model.currentDirectionDeg, 0.0, "TC-40: the fixed angle")
        assertEquals(speed, model.currentSpeed, 0.0, "TC-40: the fixed speed")
        val radians = 30.0 * 0.017453292519943295
        val vx = speed * StrictMath.cos(radians)
        val vy = speed * StrictMath.sin(radians)
        var reflecting = 0
        repeat(20) { t ->
            val x = car.position.x
            val y = car.position.y
            val before = model.reflectionCount
            car.move()
            assertTrue(car.position.x >= 0.0 && car.position.x <= w, "TC-40: x in [0, W] at step $t")
            assertTrue(car.position.y >= 0.0 && car.position.y <= w, "TC-40: y in [0, L] at step $t")
            assertEquals(
                triangle(2.0 + vx * (t + 1), w),
                car.position.x,
                1e-9,
                "TC-40: the folded x of the fixed-angle step at $t",
            )
            assertEquals(
                triangle(3.0 + vy * (t + 1), w),
                car.position.y,
                1e-9,
                "TC-40: the folded y of the fixed-angle step at $t",
            )
            if (model.reflectionCount > before) {
                reflecting++
            } else {
                val dx = car.position.x - x
                val dy = car.position.y - y
                assertEquals(speed, sqrt(dx * dx + dy * dy), 1e-9, "TC-40: the step length without a reflection")
            }
        }
        assertTrue(reflecting > 0, "TC-40: the fixed-angle run reflects at the walls")
        println("TC-40 fixed-angle run: 20 steps at 30 degrees, $reflecting reflecting")
    }

    // ------------------------------------------------------------------------------- TC-37

    /**
     * TC-37: one car, `minSpeed = 5, maxSpeed = 15`, seed 7, `waitTime = 0` and `waitTime = 3`:
     * every moving step is at most `legSpeed + 1e-9`; a leg of length `d` at speed `s` takes
     * `⌈d/s⌉` steps; at least one step has `0 < displacement < minSpeed`; the dwell between the
     * arrival and the next move is exactly `waitTime` calls.
     */
    @Test
    fun tc37LegStepsAndDwell() {
        for (wait in listOf(0, 3)) {
            val line = "1,5000,5000,2000,50,RandomWaypoint,5,15,$wait,7,-1,"
            val cfg = KvTraceGen.config(line)
            val rng = StreamRng(seed(cfg.seed, 0))
            val x = rng.nextDouble(cfg.area.width.toDouble())
            val y = rng.nextDouble(cfg.area.height.toDouble())
            val model = makeModel(cfg, rng) as RandomWaypoint
            val car = Car(0, Point(x, y), model)
            var legs = 0
            var legSteps = 0
            var legD = 0.0
            var legSpeed = 0.0
            var dwell = 0
            var shortSteps = 0
            var movingSteps = 0
            for (t in 1..cfg.duration) {
                val px = car.position.x
                val py = car.position.y
                val remainingBefore = model.remainingDistance
                val waitBefore = model.currentWaitTime
                val starting = remainingBefore == 0.0 && waitBefore == 0
                car.move()
                val dx = car.position.x - px
                val dy = car.position.y - py
                val moved = sqrt(dx * dx + dy * dy)
                if (starting) {
                    if (legs > 0) {
                        assertEquals(wait, dwell, "TC-37: the dwell after the leg (waitTime=$wait, t=$t)")
                        assertEquals(
                            ceil(legD / legSpeed).toInt(),
                            legSteps,
                            "TC-37: ceil(d/s) steps for d=$legD s=$legSpeed (waitTime=$wait, t=$t)",
                        )
                    }
                    legs++
                    val target = model.currentTarget
                    assertTrue(target != null, "TC-37: a target after the leg starts (waitTime=$wait, t=$t)")
                    legD = sqrt((target.x - px) * (target.x - px) + (target.y - py) * (target.y - py))
                    legSpeed = model.currentSpeed
                    legSteps = 0
                    dwell = 0
                }
                if (moved > 0.0) {
                    assertTrue(
                        moved <= legSpeed + 1e-9,
                        "TC-37: step $moved above legSpeed $legSpeed (waitTime=$wait, t=$t)",
                    )
                    legSteps++
                    movingSteps++
                    if (moved < cfg.tripMinSpeed) shortSteps++
                } else {
                    assertTrue(
                        remainingBefore == 0.0 && waitBefore > 0,
                        "TC-37: a zero step is a wait step (waitTime=$wait, t=$t)",
                    )
                    dwell++
                }
            }
            if (model.remainingDistance == 0.0) {
                assertEquals(
                    ceil(legD / legSpeed).toInt(),
                    legSteps,
                    "TC-37: ceil(d/s) steps for the last leg (waitTime=$wait)",
                )
            }
            assertTrue(legs > 1, "TC-37: more than one leg in the run (waitTime=$wait), was $legs")
            assertTrue(shortSteps > 0, "TC-37: a step with 0 < displacement < minSpeed (waitTime=$wait)")
            println(
                "TC-37 waitTime=$wait: legs=$legs movingSteps=$movingSteps shortSteps=$shortSteps " +
                    "dwell=$wait",
            )
        }
    }

    // ------------------------------------------------------------------------------- TC-41

    /**
     * TC-41: 20 000 cars, 4 000 steps, 5 000 × 5 000 m, 10 × 10 histogram of the final positions
     * (speeds 5–15 m/s, seed 7, the generator's own streams, RandomDirection in spec mode): χ² on
     * 99 df below 134.642, the outer ring of the 36 % border band within 4 SE of 0.36, every
     * position in `[0, 5000]`.
     */
    @Test
    fun tc41StationaryLawIsUniformOnTheGeneratorStreams() {
        val line = "20000,5000,5000,4000,50,RandomDirection,5,15,0,7,-1,"
        val cfg = KvTraceGen.config(line)
        val n = cfg.carCount
        val bins = 10
        val w = cfg.area.width.toDouble()
        val h = cfg.area.height.toDouble()
        val counts = Array(bins) { LongArray(bins) }
        val started = System.nanoTime()
        for (k in 0 until n) {
            val rng = StreamRng(seed(cfg.seed, k.toLong()))
            val x = rng.nextDouble(w)
            val y = rng.nextDouble(h)
            val model = makeModel(cfg, rng)
            val car = Car(k, Point(x, y), model)
            repeat(cfg.duration) { car.move() }
            assertTrue(
                car.position.x >= 0.0 && car.position.x <= w && car.position.y >= 0.0 && car.position.y <= h,
                "TC-41: the position in [0, 5000] (car $k)",
            )
            val i = minOf((car.position.x / w * bins).toInt(), bins - 1)
            val j = minOf((car.position.y / h * bins).toInt(), bins - 1)
            counts[i][j]++
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val expected = n.toDouble() / (bins * bins)
        var chi2 = 0.0
        var outerRing = 0L
        for (i in 0 until bins) {
            for (j in 0 until bins) {
                val observed = counts[i][j].toDouble()
                chi2 += (observed - expected) * (observed - expected) / expected
                if (i == 0 || i == bins - 1 || j == 0 || j == bins - 1) {
                    outerRing += counts[i][j]
                }
            }
        }
        val df = bins * bins - 1
        val p = VvSupport.chiSquareP(chi2, df)
        val outerShare = outerRing.toDouble() / n
        val inner = (bins - 2).toDouble() / bins
        val ringArea = 1.0 - inner * inner
        val tolerance = 4.0 * sqrt(ringArea * (1.0 - ringArea) / n)

        println(
            "TC-41: N=$n steps=${cfg.duration} bins=${bins}x$bins chi2=${"%.2f".format(chi2)} df=$df " +
                "p=${"%.4f".format(p)} outerRing=$outerRing share=${"%.4f".format(outerShare)} " +
                "target=${"%.4f".format(ringArea)} tolerance=${"%.5f".format(tolerance)} elapsed=${elapsedMs}ms",
        )

        assertEquals(200.0, expected, 1e-12, "TC-41: 20 000 positions in 100 bins give 200 per bin")
        assertTrue(chi2 <= 134.642, "TC-41: chi2 = $chi2 exceeds the df 99 1 % critical value 134.642")
        assertTrue(p >= 0.01, "TC-41: p = $p is below 0.01")
        assertTrue(
            abs(outerShare - ringArea) <= tolerance,
            "TC-41: the outer-ring share $outerShare is not within $tolerance of $ringArea",
        )
        assertTrue(elapsedMs < 60_000, "TC-41: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    // ------------------------------------------------------------------------------- TC-38

    /** The 1-D Random Waypoint CDF `F(u) = 3u² − 2u³`. */
    private fun cdf(u: Double): Double = 3.0 * u * u - 2.0 * u * u * u

    /**
     * TC-38, strip part (`conformance.md` §3.2, restated): the RWP stationary x-law
     * on the thin strip of through the generator path: line
     * `20000,2000,1,4000,50,RandomWaypoint,5,15,0,20260101,-1,` (20 000 cars, 4 000 steps,
     * W = 2000 m, L = 1 m), one `StreamRng(seed(seed64, k))` per device in spec mode; 20 equal
     * bins of x in [0, 2000), `p_k = F((k+1)/20) - F(k/20)`, bins 0 and 19 excluded. Asserts:
     * chi-square on 17 df < 33.409 (p >= 0.01), the largest inner-bin relative deviation <= 15 %,
     * and the central half [500, 1500) share within 3 SE (0.0098) of 0.6875.
     */
    @Test
    fun tc38ThinStripMatchesTheOneDimensionalDensity() {
        val line = "20000,2000,1,4000,50,RandomWaypoint,5,15,0,20260101,-1,"
        val cfg = KvTraceGen.config(line)
        val n = cfg.carCount
        val w = cfg.area.width.toDouble()
        val h = cfg.area.height.toDouble()
        val bins = 20
        val started = System.nanoTime()
        val xs = DoubleArray(n)
        for (k in 0 until n) {
            val rng = StreamRng(seed(cfg.seed, k.toLong()))
            val x = rng.nextDouble(w)
            val y = rng.nextDouble(h)
            val model = makeModel(cfg, rng)
            val car = Car(k, Point(x, y), model)
            repeat(cfg.duration) { car.move() }
            xs[k] = car.position.x
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        val counts = VvSupport.histogramInt(xs, 0.0, w, bins)
        val expected = DoubleArray(bins) { k ->
            n * (cdf((k + 1).toDouble() / bins) - cdf(k.toDouble() / bins))
        }
        var chi2 = 0.0
        var maxRelDev = 0.0
        var maxRelDevBin = -1
        for (k in 1 until bins - 1) {
            val observed = counts[k].toDouble()
            val exp = expected[k]
            chi2 += (observed - exp) * (observed - exp) / exp
            val relDev = abs(observed - exp) / exp
            if (relDev > maxRelDev) {
                maxRelDev = relDev
                maxRelDevBin = k
            }
        }
        val df = bins - 3
        val p = VvSupport.chiSquareP(chi2, df)
        val centralObserved = (bins / 4 until 3 * bins / 4).sumOf { counts[it] }.toDouble() / n
        val centralExpected = cdf(0.75) - cdf(0.25)
        val centralSe = sqrt(centralExpected * (1.0 - centralExpected) / n)
        println(
            "TC-38 strip: N=$n steps=${cfg.duration} chi2=${"%.2f".format(chi2)} df=$df " +
                "p=${"%.4f".format(p)} maxRelDev=${"%.4f".format(maxRelDev)} (bin $maxRelDevBin) " +
                "central=${"%.4f".format(centralObserved)} 3SE=${"%.4f".format(3.0 * centralSe)} " +
                "elapsed=${elapsedMs}ms",
        )
        assertEquals(0.6875, centralExpected, 1e-12, "TC-38: F(0.75) - F(0.25) = 0.6875")
        assertTrue(chi2 < 33.409, "TC-38: chi2 = $chi2 exceeds the df 17 threshold 33.409")
        assertTrue(p >= 0.01, "TC-38: p = $p is below 0.01")
        assertTrue(maxRelDev <= 0.15, "TC-38: max relative deviation $maxRelDev exceeds 15 %")
        assertTrue(
            abs(centralObserved - centralExpected) <= 3.0 * centralSe,
            "TC-38: central half share $centralObserved is not within 3 SE of 0.6875",
        )
        assertTrue(elapsedMs < 120_000, "TC-38: sampling took $elapsedMs ms (limit 120 000 ms)")
    }

    /**
     * TC-38, optional D2 part: line `20000,5000,5000,4000,50,RandomWaypoint,5,15,0,20260102,-1,`,
     * a 10 x 10 histogram of the final positions, the central 4 x 4 (bins 3...6, [1500, 3500]^2)
     * against the expected counts conditional on that region (16 bins, df 15), relative
     * deviation <= 25 % against `N p_i p_j`, the central mass within 0.03 of 0.3226, and the full
     * 10 x 10 chi-square against uniform > 180.792.
     */
    @Test
    fun tc38D2CentralRegionOfTheSquare() {
        val line = "20000,5000,5000,4000,50,RandomWaypoint,5,15,0,20260102,-1,"
        val cfg = KvTraceGen.config(line)
        val n = cfg.carCount
        val w = 5000.0
        val h = 5000.0
        val bins = 10
        val started = System.nanoTime()
        val counts = Array(bins) { LongArray(bins) }
        for (k in 0 until n) {
            val rng = StreamRng(seed(cfg.seed, k.toLong()))
            val x = rng.nextDouble(w)
            val y = rng.nextDouble(h)
            val model = makeModel(cfg, rng)
            val car = Car(k, Point(x, y), model)
            repeat(cfg.duration) { car.move() }
            val i = minOf((car.position.x / w * bins).toInt(), bins - 1)
            val j = minOf((car.position.y / h * bins).toInt(), bins - 1)
            counts[i][j]++
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        val binProbability = DoubleArray(bins) { k ->
            cdf((k + 1).toDouble() / bins) - cdf(k.toDouble() / bins)
        }
        val centralFirst = 3
        val centralLast = 6
        val halfMass = cdf(0.7) - cdf(0.3)
        val predictedCentralMass = halfMass * halfMass
        var centralObserved = 0L
        for (i in centralFirst..centralLast) {
            for (j in centralFirst..centralLast) centralObserved += counts[i][j]
        }
        var chi2Central = 0.0
        var maxRelDev = 0.0
        var maxRelDevCell = "(?,?)"
        for (i in centralFirst..centralLast) {
            for (j in centralFirst..centralLast) {
                val product = binProbability[i] * binProbability[j]
                val conditional = centralObserved.toDouble() * product / predictedCentralMass
                val observed = counts[i][j].toDouble()
                chi2Central += (observed - conditional) * (observed - conditional) / conditional
                val productCount = n * product
                val relDev = abs(observed - productCount) / productCount
                if (relDev > maxRelDev) {
                    maxRelDev = relDev
                    maxRelDevCell = "($i,$j)"
                }
            }
        }
        val centralCells = (centralLast - centralFirst + 1) * (centralLast - centralFirst + 1)
        val pCentral = VvSupport.chiSquareP(chi2Central, centralCells - 1)
        val centralMass = centralObserved.toDouble() / n

        val uniformExpected = n.toDouble() / (bins * bins)
        var chi2Uniform = 0.0
        for (i in 0 until bins) {
            for (j in 0 until bins) {
                val observed = counts[i][j].toDouble()
                chi2Uniform += (observed - uniformExpected) * (observed - uniformExpected) / uniformExpected
            }
        }
        val pUniform = VvSupport.chiSquareP(chi2Uniform, bins * bins - 1)
        println(
            "TC-38 D2: central chi2=${"%.2f".format(chi2Central)} df=${centralCells - 1} " +
                "p=${"%.4f".format(pCentral)} maxRelDev=${"%.4f".format(maxRelDev)} at $maxRelDevCell " +
                "centralMass=${"%.5f".format(centralMass)} uniform chi2=${"%.2f".format(chi2Uniform)} " +
                "elapsed=${elapsedMs}ms",
        )
        assertEquals(0.3226, predictedCentralMass, 1e-4, "TC-38 D2: (F(0.7) - F(0.3))^2 = 0.3226")
        assertTrue(chi2Central < 30.578, "TC-38 D2: central chi2 = $chi2Central exceeds 30.578")
        assertTrue(pCentral >= 0.01, "TC-38 D2: central p = $pCentral is below 0.01")
        assertTrue(maxRelDev <= 0.25, "TC-38 D2: max relative deviation $maxRelDev exceeds 25 %")
        assertTrue(
            abs(centralMass - 0.3226) <= 0.03,
            "TC-38 D2: central mass $centralMass is not within 0.03 of 0.3226",
        )
        assertTrue(chi2Uniform > 180.792, "TC-38 D2: full 10 x 10 chi2 = $chi2Uniform does not exceed 180.792")
        assertTrue(pUniform < 1e-6, "TC-38 D2: full 10 x 10 p = $pUniform is not below 1e-6")
        assertTrue(elapsedMs < 120_000, "TC-38 D2: sampling took $elapsedMs ms (limit 120 000 ms)")
    }

    // ------------------------------------------------------------------------------- TC-45

    /**
     * TC-45: the EM-2 change distribution, `p_k = E_k / S` with `E_k = expFixed(−b·k)` over the
     * support `0…80` (speed) and `0…180` (direction) of the spec tables the Enterprise generator
     * reads in spec mode: `p_0 = (1 − e^(−b))/(1 − e^(−(K+1)b))` and `Σ_{k=1}^{3} p_k` agree with
     * the closed form to 1e-15; for `b = 0.0999` `p_0 = 0.0951012`, `Σ_{k=1}^{3} p_k = 0.2344114`;
     * for `b = 0.0896` `p_0 = 0.0857636`, `Σ_{k=1}^{3} p_k = 0.2156553`.
     */
    @Test
    fun tc45ChangeDistributionOfTheGeneratorTables() {
        val quoted = mapOf(0.0999 to Pair(0.0951012, 0.2344114), 0.0896 to Pair(0.0857636, 0.2156553))
        val tables = listOf(
            "speed" to EnterpriseParams.speedClasses,
            "direction" to EnterpriseParams.directionClasses,
        )
        for ((name, table) in tables) {
            for (cls in table) {
                val terms = cls.range.size
                val b = cls.b
                val closedP0 = (1.0 - exp(-b)) / (1.0 - exp(-terms * b))
                val closedSum = (exp(-b) + exp(-2.0 * b) + exp(-3.0 * b)) *
                    (1.0 - exp(-b)) / (1.0 - exp(-terms * b))
                val probabilities = cls.probabilities
                val p0 = probabilities[0]
                val sum13 = probabilities[1] + probabilities[2] + probabilities[3]
                assertEquals(terms, probabilities.size, "TC-45: the support of the $name class $b")
                assertEquals(1.0, probabilities.sum(), 1e-12, "TC-45: the $name distribution sums to 1")
                assertEquals(closedP0, p0, 1e-15, "TC-45: p_0 vs the closed form ($name, b=$b)")
                assertEquals(closedSum, sum13, 1e-15, "TC-45: sum p_k vs the closed form ($name, b=$b)")
                val q = quoted[b]
                if (name == "speed" && q != null) {
                    assertEquals(q.first, p0, 5e-8, "TC-45: p_0 for b=$b")
                    assertEquals(q.second, sum13, 5e-8, "TC-45: sum_{k=1..3} p_k for b=$b")
                    println("TC-45 speed b=$b: p0=${"%.7f".format(p0)} sum13=${"%.7f".format(sum13)}")
                }
            }
        }
        // the generator's own table in spec mode is the EM-2 table
        val model = Enterprise(Area(10, 10), 5.0, 15.0, 0, StreamRng(seed(7, 0)))
        assertEquals(EnterpriseParams.speedClasses, model.speedParams, "TC-45: the generator speed table")
        assertEquals(
            EnterpriseParams.directionClasses,
            model.directionParams,
            "TC-45: the generator direction table",
        )
    }

    // ------------------------------------------------------------------------------- TC-46

    /**
     * TC-46: `minSpeed = maxSpeed = 10 m/s` (`vMinKmh = vMaxKmh = 36`), 100 cars, 100 steps:
     * `speedKmh` stays in `[36, 36]`, the class is selected by `floor(speedKmh)` (the 20–40 class
     * for 36), the direction stays in `[0, 360)`, the positions in the area; the trace of the line
     * has the 10 000 rows.
     */
    @Test
    fun tc46ConstantSpeedStaysInItsClass() {
        val line = "100,1000,1000,100,50,Enterprise,10,10,0,7,-1,"
        val cfg = KvTraceGen.config(line)
        val class36 = selectClass(36, EnterpriseParams.speedClasses)
        assertEquals(20, class36.min, "TC-46: floor(36) km/h is in the 20-40 class")
        assertEquals(40, class36.max, "TC-46: floor(36) km/h is in the 20-40 class")
        for (k in 0 until cfg.carCount) {
            val rng = StreamRng(seed(cfg.seed, k.toLong()))
            val x = rng.nextDouble(cfg.area.width.toDouble())
            val y = rng.nextDouble(cfg.area.height.toDouble())
            val model = makeModel(cfg, rng) as Enterprise
            assertEquals(
                EnterpriseParams.speedClasses,
                model.speedParams,
                "TC-46: the EM-2 speed table of the spec",
            )
            val car = Car(k, Point(x, y), model)
            for (t in 1..cfg.duration) {
                car.move()
                assertEquals(36.0, model.currentSpeedKmh, 0.0, "TC-46: speedKmh in [36, 36] at t=$t")
                assertEquals(
                    class36,
                    selectClass(floor(model.currentSpeedKmh).toInt(), model.speedParams),
                    "TC-46: the class of floor(speedKmh) at t=$t",
                )
                assertTrue(model.currentDirectionDeg in 0 until 360, "TC-46: directionDeg in [0, 360) at t=$t")
                assertTrue(
                    car.position.x >= 0.0 && car.position.x <= 1000.0 &&
                        car.position.y >= 0.0 && car.position.y <= 1000.0,
                    "TC-46: the position in [0, 1000] (car $k, t=$t)",
                )
            }
        }
        val rows = KvTraceGen.generateRows(line).rows
        assertEquals(cfg.carCount * cfg.duration, rows.size, "TC-46: the row count of the trace")
        for (row in rows) {
            assertTrue(row.xCm in 0..100_000 && row.yCm in 0..100_000, "TC-46: a trace position in the area")
        }
        println("TC-46: ${cfg.carCount} cars x ${cfg.duration} steps, speedKmh=36, class 20-40, ${rows.size} rows")
    }

    // ------------------------------------------------------------------------------- TC-47

    /**
     * TC-47: `maxSpeed = 50 m/s` (180 km/h): class selection at 60, 100 and 150 km/h is the
     * open-ended last class (60–100) and throws nothing; the generator run at 50 m/s (180 km/h,
     * the top class) completes with its 10 000 rows inside the area.
     */
    @Test
    fun tc47TopClassIsOpenEnded() {
        val classes = EnterpriseParams.speedClasses
        val last = classes.last()
        assertEquals(60, last.min, "TC-47: the last class is 60-100 km/h")
        assertEquals(100, last.max, "TC-47: the last class is 60-100 km/h")
        for (x in listOf(60, 100, 150, 180)) {
            assertEquals(last, selectClass(x, classes), "TC-47: the last class for $x km/h")
        }
        val line = "100,1000,1000,100,50,Enterprise,50,50,0,7,-1,"
        val rows = KvTraceGen.generateRows(line).rows
        assertEquals(100 * 100, rows.size, "TC-47: the row count of the 50 m/s run")
        for (row in rows) {
            assertTrue(row.xCm in 0..100_000 && row.yCm in 0..100_000, "TC-47: a trace position in the area")
        }
        println("TC-47: selectClass 60/100/150/180 km/h -> class 60-100; 10 000 rows at 50 m/s")
    }

    // ------------------------------------------------------------------------------- TC-48

    /**
     * TC-48: a car at `(x, 5)` moving east with `W = 8`, speed 10 m/s (Enterprise, spec mode): the
     * fold reflects it at the true intersection (the triangle wave of period 16 m), the heading is
     * turned by +180° per crossing (`0`/`180`), the position stays in `[0, W]` and the crossings
     * are counted.
     */
    @Test
    fun tc48FoldReflectsAtTheTrueIntersection() {
        val w = 8.0
        val speed = 10.0
        for (startX in listOf(0.0, 3.0)) {
            val model = Enterprise(Area(8, 8), speed, speed, 0, FixedRng(0.0))
            val car = Car(0, Point(startX, 5.0), model)
            for (t in 1..16) {
                val before = model.reflectionCount
                car.move()
                assertEquals(
                    triangle(startX + speed * t, w),
                    car.position.x,
                    1e-9,
                    "TC-48: the fold at the true intersection, t=$t (start x=$startX)",
                )
                assertEquals(5.0, car.position.y, 1e-9, "TC-48: y stays 5 at t=$t")
                val stepCrossings = model.reflectionCount - before
                assertTrue(stepCrossings >= 1, "TC-48: a wall crossing in every step, t=$t")
                assertEquals(
                    if (model.reflectionCount % 2 == 0L) 0 else 180,
                    model.currentDirectionDeg,
                    "TC-48: +180 degrees per crossing at t=$t",
                )
                assertEquals(36.0, model.currentSpeedKmh, 0.0, "TC-48: the speed of 10 m/s at t=$t")
                assertTrue(car.position.x >= 0.0 && car.position.x <= w, "TC-48: x in [0, W] at t=$t")
            }
            println("TC-48 car x=$startX: 16 steps, ${model.reflectionCount} crossings, heading 0/180")
        }
    }
}
