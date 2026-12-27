// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The validation cases of the three parameterised generator chapters:
 * `generators/gauss-markov.md` §7 (GM1-GM5), `generators/boundless.md` §7 (BS1-BS6) and
 * `generators/smooth-random.md` §7 (SR1-SR6), i.e. TC-50 (BS1-BS6), TC-51 (SR1) and TC-52 (SR3)
 * of `conformance.md` §3.2.
 *
 * The cases are the chapters' own setups: the model class is driven with the `Random(k)` seed of
 * the row (`KotlinRandomRng(Random(k))`, one construction: one shared stream, two
 * `nextDouble` draws for each car's initial position, then the model) in the spec arithmetic
 * (`StrictMath.sin`/`cos`). Each long run prints its elapsed time and asserts
 * it is below 60 s, as the other long stationary-law tests do.
 *
 * The tolerances are the chapters' (4 SE, KS at alpha = 0.01, chi-square at alpha = 0.001, the
 * critical values).
 */
class ParameterisedGeneratorValidationTest {
    /** One shared stream for all cars (one construction: `Random(seed)`). */
    private fun shared(seed: Int): Rng = KotlinRandomRng(Random(seed))

    private fun mean(xs: DoubleArray): Double = xs.sum() / xs.size

    /** Sample standard deviation (denominator n - 1). */
    private fun sd(xs: DoubleArray): Double {
        val m = mean(xs)
        var sum = 0.0
        for (x in xs) sum += (x - m) * (x - m)
        return sqrt(sum / (xs.size - 1))
    }

    /** One-sample Kolmogorov-Smirnov statistic of [values] against [cdf]. */
    private fun ks(values: DoubleArray, cdf: (Double) -> Double): Double {
        val s = values.sortedArray()
        val n = s.size
        var d = 0.0
        for (i in s.indices) {
            val f = cdf(s[i])
            val above = (i + 1).toDouble() / n - f
            val below = f - i.toDouble() / n
            if (above > d) d = above
            if (below > d) d = below
        }
        return d
    }

    private fun chi2(observed: LongArray, expected: DoubleArray): Double {
        var x = 0.0
        for (i in observed.indices) {
            val e = expected[i]
            x += (observed[i] - e) * (observed[i] - e) / e
        }
        return x
    }

    // ---------------------------------------------------------------------------- GaussMarkov

    /**
     * The cars of GM1-GM5: `n` cars on the shared stream [seed], position drawn first (x, then
     * y), then the model (`generators/gauss-markov.md` §5).
     */
    private fun gaussMarkovCars(
        area: Area,
        seed: Int,
        n: Int,
        alpha: Double,
        meanSpeed: Double,
        velocityStdDev: Double,
        meanDirectionDeg: Double?,
    ): List<Car> {
        val rng = shared(seed)
        val cars = ArrayList<Car>(n)
        for (i in 0 until n) {
            val x = rng.nextDouble(area.width.toDouble())
            val y = rng.nextDouble(area.height.toDouble())
            val model = GaussMarkov(area, rng, alpha, meanSpeed, velocityStdDev, meanDirectionDeg)
            cars.add(Car(i, Point(x, y), model))
        }
        return cars
    }

    private fun gaussMarkov(car: Car): GaussMarkov = car.mobilityModel as GaussMarkov

    /**
     * GM1: the stationary mean and variance (fixed mean direction): `GaussMarkov(Area(1e8,1e8),
     * Random(1), alpha=0.75, meanSpeed=10, velocityStdDev=2, meanDirectionDeg=0)`, N = 4000,
     * T = 300; velocityX/Y after the last move: mean(vx) 10.0, sd(vx) 2.0, mean(vy) 0,
     * mean|v| 10.2021, mean|v|^2 108.0, sd|v| 1.9790, all at 4 SE (0.126, 0.0894, 0.126, 0.125,
     * 2.58, 0.0885).
     */
    @Test
    fun gm1StationaryMeanAndVariance() {
        val n = 4000
        val cars = gaussMarkovCars(Area(100_000_000, 100_000_000), 1, n, 0.75, 10.0, 2.0, 0.0)
        val started = System.nanoTime()
        VvSupport.moveAll(cars, 300)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val vx = DoubleArray(n) { gaussMarkov(cars[it]).velocityX }
        val vy = DoubleArray(n) { gaussMarkov(cars[it]).velocityY }
        val speed = DoubleArray(n) { sqrt(vx[it] * vx[it] + vy[it] * vy[it]) }
        val speed2 = DoubleArray(n) { speed[it] * speed[it] }
        val m = mean(vx)
        val s = sd(vx)
        val my = mean(vy)
        val ms = mean(speed)
        val ms2 = mean(speed2)
        val sds = sd(speed)
        println(
            "GM1: mean(vx)=${"%.4f".format(m)} sd(vx)=${"%.4f".format(s)} mean(vy)=${"%.4f".format(my)} " +
                "mean|v|=${"%.4f".format(ms)} mean|v|^2=${"%.4f".format(ms2)} sd|v|=${"%.4f".format(sds)} " +
                "elapsed=${elapsedMs}ms",
        )
        assertEquals(10.0, m, 0.126, "GM1: mean(vx)")
        assertEquals(2.0, s, 0.0894, "GM1: sd(vx)")
        assertEquals(0.0, my, 0.126, "GM1: mean(vy)")
        assertEquals(10.2021, ms, 0.125, "GM1: mean|v|")
        assertEquals(108.0, ms2, 2.58, "GM1: mean|v|^2")
        assertEquals(1.9790, sds, 0.0885, "GM1: sd|v|")
        assertTrue(elapsedMs < 60_000, "GM1: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    /**
     * GM2: the autocorrelation of a velocity component: same construction, `Random(2)`, T = 300,
     * velocityX recorded every step; pooled rho_k = sum_i sum_t (vx-10)(vx shifted k - 10) /
     * sum_i sum_t (vx-10)^2 for k = 1, 5, 10 within 0.01 of alpha^k (0.75, 0.2373, 0.0563).
     */
    @Test
    fun gm2Autocorrelation() {
        val n = 4000
        val steps = 300
        val cars = gaussMarkovCars(Area(100_000_000, 100_000_000), 2, n, 0.75, 10.0, 2.0, 0.0)
        val started = System.nanoTime()
        val v = Array(n) { DoubleArray(steps) }
        for (t in 0 until steps) {
            for (i in 0 until n) {
                cars[i].move()
                v[i][t] = gaussMarkov(cars[i]).velocityX
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        var den = 0.0
        for (i in 0 until n) for (t in 0 until steps) den += (v[i][t] - 10.0) * (v[i][t] - 10.0)
        val text = StringBuilder("GM2:")
        for (k in listOf(1, 5, 10)) {
            var num = 0.0
            for (i in 0 until n) for (t in 0 until steps - k) {
                num += (v[i][t] - 10.0) * (v[i][t + k] - 10.0)
            }
            val rho = num / den
            val alphaK = Math.pow(0.75, k.toDouble())
            text.append(" rho_$k=${"%.4f".format(rho)} (alpha^$k=${"%.4f".format(alphaK)})")
            assertEquals(alphaK, rho, 0.01, "GM2: pooled rho_$k within 0.01 of alpha^$k")
        }
        println("$text elapsed=${elapsedMs}ms")
        assertTrue(elapsedMs < 60_000, "GM2: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    /**
     * GM3: the Rayleigh speed law with mu = 0: `Random(3)`, meanSpeed = 0, meanDirectionDeg = 0,
     * N = 4000, T = 300; speed ~ Rayleigh(sigma = 2), F(r) = 1 - exp(-r^2/8): one-sample KS <=
     * 0.0258; |mean - 2.5066| <= 0.0829; |mean|v|^2 - 8| <= 0.506.
     */
    @Test
    fun gm3RayleighSpeedLaw() {
        val n = 4000
        val cars = gaussMarkovCars(Area(100_000_000, 100_000_000), 3, n, 0.75, 0.0, 2.0, 0.0)
        val started = System.nanoTime()
        VvSupport.moveAll(cars, 300)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val speed = DoubleArray(n) {
            val m = gaussMarkov(cars[it])
            sqrt(m.velocityX * m.velocityX + m.velocityY * m.velocityY)
        }
        val ksStat = ks(speed) { r -> 1.0 - exp(-r * r / 8.0) }
        val m = mean(speed)
        val ms2 = mean(DoubleArray(n) { speed[it] * speed[it] })
        println(
            "GM3: KS=${"%.4f".format(ksStat)} mean=${"%.4f".format(m)} mean|v|^2=${"%.4f".format(ms2)} " +
                "elapsed=${elapsedMs}ms",
        )
        assertTrue(ksStat <= 0.0258, "GM3: KS = $ksStat exceeds 0.0258")
        assertEquals(2.5066, m, 0.0829, "GM3: mean speed vs the Rayleigh mean")
        assertEquals(8.0, ms2, 0.506, "GM3: mean|v|^2")
        assertTrue(elapsedMs < 60_000, "GM3: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    /**
     * GM4: the alpha boundaries. (a) alpha = 1, `Random(4)`, N = 100, T = 50: the velocity never
     * changes and `x_T = x_0 + T·vx` (tolerance 1e-12). (b) alpha = 0, `Random(5)`, N = 4000,
     * T = 300: the pooled lag-1 autocorrelation is 0 (|rho_1| <= 0.01).
     */
    @Test
    fun gm4AlphaBoundaries() {
        val n = 100
        val steps = 50
        val cars = gaussMarkovCars(Area(100_000_000, 100_000_000), 4, n, 1.0, 10.0, 2.0, 0.0)
        for (car in cars) {
            val model = gaussMarkov(car)
            val vx0 = model.velocityX
            val vy0 = model.velocityY
            val x0 = car.position.x
            val y0 = car.position.y
            repeat(steps) {
                car.move()
                assertEquals(vx0, model.velocityX, 1e-12, "GM4a: velocityX constant at alpha = 1 (car ${car.id})")
                assertEquals(vy0, model.velocityY, 1e-12, "GM4a: velocityY constant at alpha = 1 (car ${car.id})")
            }
            var ax = x0
            var ay = y0
            val xClosed = x0 + steps * vx0
            val yClosed = y0 + steps * vy0
            val tolX = 1e-12 * maxOf(1.0, abs(xClosed))
            val tolY = 1e-12 * maxOf(1.0, abs(yClosed))
            repeat(steps) {
                ax += vx0
                ay += vy0
            }
            assertEquals(xClosed, car.position.x, tolX, "GM4a: x_T vs x_0 + T·vx (1e-12 relative, car ${car.id})")
            assertEquals(yClosed, car.position.y, tolY, "GM4a: y_T vs y_0 + T·vy (1e-12 relative, car ${car.id})")
            assertEquals(ax, car.position.x, 0.0, "GM4a: x_T = x_0 + T·vx by repeated addition (car ${car.id})")
            assertEquals(ay, car.position.y, 0.0, "GM4a: y_T = y_0 + T·vy by repeated addition (car ${car.id})")
        }

        val n2 = 4000
        val steps2 = 300
        val cars2 = gaussMarkovCars(Area(100_000_000, 100_000_000), 5, n2, 0.0, 10.0, 2.0, 0.0)
        val started = System.nanoTime()
        val v = Array(n2) { DoubleArray(steps2) }
        for (t in 0 until steps2) {
            for (i in 0 until n2) {
                cars2[i].move()
                v[i][t] = gaussMarkov(cars2[i]).velocityX
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        var num = 0.0
        var den = 0.0
        for (i in 0 until n2) {
            for (t in 0 until steps2) {
                den += (v[i][t] - 10.0) * (v[i][t] - 10.0)
                if (t + 1 < steps2) num += (v[i][t] - 10.0) * (v[i][t + 1] - 10.0)
            }
        }
        val rho1 = num / den
        println("GM4a: 100 cars x 50 steps, velocity constant, x_T = x_0 + T·vx (1e-12)")
        println("GM4b: alpha=0 pooled rho_1=${"%.5f".format(rho1)} elapsed=${elapsedMs}ms")
        assertTrue(abs(rho1) <= 0.01, "GM4b: |rho_1| = ${abs(rho1)} exceeds 0.01")
        assertTrue(elapsedMs < 60_000, "GM4b: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    /**
     * GM5: the reflection invariants in a 100 x 100 area: alpha = 0.75, meanSpeed = 10,
     * velocityStdDev = 2, meanDirectionDeg = 45, `Random(6)`, N = 200, T = 2000: every step
     * 0 <= x, y <= 100 and finite; mean|v|^2 over the 200 cars at T = 108 +- 11.5.
     */
    @Test
    fun gm5ReflectionInvariants() {
        val n = 200
        val steps = 2000
        val cars = gaussMarkovCars(Area(100, 100), 6, n, 0.75, 10.0, 2.0, 45.0)
        val started = System.nanoTime()
        for (t in 1..steps) {
            for (car in cars) {
                car.move()
                val x = car.position.x
                val y = car.position.y
                assertTrue(x.isFinite() && y.isFinite(), "GM5: finite position at t=$t (car ${car.id})")
                assertTrue(x >= 0.0 && x <= 100.0, "GM5: x = $x outside [0, 100] at t=$t (car ${car.id})")
                assertTrue(y >= 0.0 && y <= 100.0, "GM5: y = $y outside [0, 100] at t=$t (car ${car.id})")
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val v2 = DoubleArray(n) {
            val m = gaussMarkov(cars[it])
            m.velocityX * m.velocityX + m.velocityY * m.velocityY
        }
        val m = mean(v2)
        println("GM5: mean|v|^2=${"%.3f".format(m)} (108 +- 11.5) elapsed=${elapsedMs}ms")
        assertEquals(108.0, m, 11.5, "GM5: mean|v|^2 at T")
        assertTrue(elapsedMs < 60_000, "GM5: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    // ----------------------------------------------------------------------------- Boundless

    private fun boundlessCars(area: Area, seed: Int, n: Int): List<Car> {
        val rng = shared(seed)
        val cars = ArrayList<Car>(n)
        for (i in 0 until n) {
            val x = rng.nextDouble(area.width.toDouble())
            val y = rng.nextDouble(area.height.toDouble())
            val model = Boundless(area, rng, 5.0, 15.0, 1.5, PI / 2.0)
            cars.add(Car(i, Point(x, y), model))
        }
        return cars
    }

    private fun boundless(car: Car): Boundless = car.mobilityModel as Boundless

    /**
     * BS1: the invariants: `Boundless(Area(5000,5000), Random(11), minSpeed = 5, maxSpeed = 15,
     * maxAccel = 1.5, maxTurn = pi/2)`, N = 200, T = 3000: every step 0 <= speed <= 15,
     * |delta speed| <= 1.5, |delta direction| <= pi/2, 0 <= x, y <= 5000, finite; at least one
     * wrap and one clamp in the run (tolerance 1e-12).
     */
    @Test
    fun bs1Invariants() {
        val area = Area(5000, 5000)
        val cars = boundlessCars(area, 11, 200)
        val started = System.nanoTime()
        var wraps = 0L
        var clamps = 0L
        for (t in 1..3000) {
            for (car in cars) {
                val model = boundless(car)
                val speedBefore = model.speed
                val dirBefore = model.directionRad
                val x0 = car.position.x
                val y0 = car.position.y
                car.move()
                val speed = model.speed
                val direction = model.directionRad
                val x = car.position.x
                val y = car.position.y
                assertTrue(x.isFinite() && y.isFinite() && speed.isFinite() && direction.isFinite(), "BS1 finite")
                assertTrue(speed >= 0.0 && speed <= 15.0, "BS1: speed $speed outside [0, 15] t=$t")
                assertTrue(abs(speed - speedBefore) <= 1.5 + 1e-12, "BS1: |delta speed| at t=$t")
                assertTrue(abs(direction - dirBefore) <= PI / 2.0 + 1e-12, "BS1: |delta direction| at t=$t")
                assertTrue(x >= 0.0 && x <= 5000.0, "BS1: x = $x outside [0, 5000] at t=$t")
                assertTrue(y >= 0.0 && y <= 5000.0, "BS1: y = $y outside [0, 5000] at t=$t")
                val rawX = x0 + speed * StrictMath.cos(direction)
                val rawY = y0 + speed * StrictMath.sin(direction)
                if (rawX < 0.0 || rawX >= 5000.0 || rawY < 0.0 || rawY >= 5000.0) wraps++
                if (speed == 0.0 || speed == 15.0) clamps++
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("BS1: 200 cars x 3000 steps, wraps=$wraps clamps=$clamps elapsed=${elapsedMs}ms")
        assertTrue(wraps > 0, "BS1: at least one wrap")
        assertTrue(clamps > 0, "BS1: at least one clamp")
        assertTrue(elapsedMs < 60_000, "BS1: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    /**
     * The reference-configuration run `Random(42)`, N = 4000, T = 300 (BS2): each car's last
     * step: its turn (direction change), the speed at T and whether a zero-speed step or a wrap
     * occurred in the last two steps.
     */
    private class BoundlessReferenceRun {
        val cars = ArrayList<Car>(4000)
        val turns = ArrayList<Double>(4000)
        val speedsAtT = DoubleArray(4000)
        val dirsAtT = DoubleArray(4000)
        val zeroOrWrap = BooleanArray(4000)
        val elapsedMs: Long

        init {
            val started = System.nanoTime()
            val area = Area(5000, 5000)
            val rng = KotlinRandomRng(Random(42))
            for (i in 0 until 4000) {
                val x = rng.nextDouble(5000.0)
                val y = rng.nextDouble(5000.0)
                val model = Boundless(area, rng, 5.0, 15.0, 1.5, PI / 2.0)
                cars.add(Car(i, Point(x, y), model))
            }
            val lastTurn = DoubleArray(4000)
            for (t in 1..300) {
                for (i in 0 until 4000) {
                    val car = cars[i]
                    val model = car.mobilityModel as Boundless
                    val x0 = car.position.x
                    val y0 = car.position.y
                    val dirBefore = model.directionRad
                    car.move()
                    val rawX = x0 + model.speed * StrictMath.cos(model.directionRad)
                    val rawY = y0 + model.speed * StrictMath.sin(model.directionRad)
                    val wrap = rawX < 0.0 || rawX >= 5000.0 || rawY < 0.0 || rawY >= 5000.0
                    val zero = model.speed == 0.0
                    if (t >= 299 && (wrap || zero)) zeroOrWrap[i] = true
                    if (t == 300) lastTurn[i] = model.directionRad - dirBefore
                }
            }
            for (i in 0 until 4000) {
                val model = cars[i].mobilityModel as Boundless
                speedsAtT[i] = model.speed
                dirsAtT[i] = model.directionRad
                turns.add(lastTurn[i])
            }
            elapsedMs = (System.nanoTime() - started) / 1_000_000
        }
    }

    private val boundReference: BoundlessReferenceRun by lazy { BoundlessReferenceRun() }

    /**
     * BS2: the last-step turn is uniform on [-pi/2, pi/2] (sd pi/(2 sqrt 3) = 0.9069):
     * excluding cars with a zero-speed step or a wrap in the last two steps; one-sample KS <=
     * 0.0267, max |turn| <= pi/2.
     */
    @Test
    fun bs2TurnIncrementIsUniform() {
        val run = boundReference
        val kept = ArrayList<Double>(4000)
        var maxTurn = 0.0
        for (i in 0 until 4000) {
            val turn = run.turns[i]
            assertTrue(abs(turn) <= PI / 2.0 + 1e-12, "BS2: |turn| = ${abs(turn)} exceeds pi/2 (car $i)")
            if (abs(turn) > maxTurn) maxTurn = abs(turn)
            if (!run.zeroOrWrap[i]) kept.add(turn)
        }
        val values = kept.toDoubleArray()
        val ksStat = ks(values) { x -> (x + PI / 2.0) / PI }
        val s = sd(values)
        println(
            "BS2: n=${values.size} KS=${"%.4f".format(ksStat)} sd=${"%.4f".format(s)} " +
                "maxAbsTurn=${"%.4f".format(maxTurn)} elapsed=${run.elapsedMs}ms",
        )
        assertEquals(0.9069, PI / (2.0 * sqrt(3.0)), 1e-4, "BS2: pi/(2 sqrt 3) = 0.9069")
        assertTrue(ksStat <= 0.0267, "BS2: KS = $ksStat exceeds 0.0267")
        assertTrue(values.size > 3000, "BS2: at least 3000 cars kept, was ${values.size}")
        assertTrue(run.elapsedMs < 60_000, "BS2: sampling took ${run.elapsedMs} ms (limit 60 000 ms)")
    }

    /** The reference-configuration run `Random(43)`, N = 4000, T = 300 (BS3-BS6). */
    private class BoundlessStationaryRun {
        val speeds = DoubleArray(4000)
        val dirs = DoubleArray(4000)
        val xs = DoubleArray(4000)
        val ys = DoubleArray(4000)
        val elapsedMs: Long

        init {
            val started = System.nanoTime()
            val area = Area(5000, 5000)
            val rng = KotlinRandomRng(Random(43))
            for (i in 0 until 4000) {
                val x = rng.nextDouble(5000.0)
                val y = rng.nextDouble(5000.0)
                val model = Boundless(area, rng, 5.0, 15.0, 1.5, PI / 2.0)
                val car = Car(i, Point(x, y), model)
                repeat(300) { car.move() }
                speeds[i] = model.speed
                dirs[i] = model.directionRad
                xs[i] = car.position.x
                ys[i] = car.position.y
            }
            elapsedMs = (System.nanoTime() - started) / 1_000_000
        }
    }

    private val boundStationary: BoundlessStationaryRun by lazy { BoundlessStationaryRun() }

    /**
     * BS3: the stationary speed moments (`Random(43)`, N = 4000, T = 300): mean 7.50 +- 0.29,
     * sd 4.58 +- 0.21, P(v = 0) 0.039 +- 0.012, P(v = 15) 0.038 +- 0.012.
     */
    @Test
    fun bs3StationarySpeedMoments() {
        val run = boundStationary
        val m = mean(run.speeds)
        val s = sd(run.speeds)
        val p0 = run.speeds.count { it == 0.0 }.toDouble() / run.speeds.size
        val p15 = run.speeds.count { it == 15.0 }.toDouble() / run.speeds.size
        println(
            "BS3: mean=${"%.3f".format(m)} sd=${"%.3f".format(s)} P(0)=${"%.4f".format(p0)} " +
                "P(15)=${"%.4f".format(p15)} elapsed=${run.elapsedMs}ms",
        )
        assertEquals(7.50, m, 0.29, "BS3: mean speed")
        assertEquals(4.58, s, 0.21, "BS3: sd speed")
        assertEquals(0.039, p0, 0.012, "BS3: P(v = 0)")
        assertEquals(0.038, p15, 0.012, "BS3: P(v = 15)")
        assertTrue(run.elapsedMs < 60_000, "BS3: sampling took ${run.elapsedMs} ms (limit 60 000 ms)")
    }

    /**
     * BS4: the final positions are uniform: 10 x 10 histogram of `Random(43)`, N = 4000, T = 300;
     * chi-square on 99 df <= 148.23 (alpha = 0.001).
     */
    @Test
    fun bs4PositionsUniform() {
        val run = boundStationary
        val bins = 10
        val counts = Array(bins) { LongArray(bins) }
        for (i in 0 until 4000) {
            val bi = minOf((run.xs[i] / 5000.0 * bins).toInt(), bins - 1)
            val bj = minOf((run.ys[i] / 5000.0 * bins).toInt(), bins - 1)
            counts[bi][bj]++
        }
        val expected = DoubleArray(bins * bins) { 4000.0 / (bins * bins) }
        val observed = LongArray(bins * bins)
        for (i in 0 until bins) for (j in 0 until bins) observed[i * bins + j] = counts[i][j]
        val x2 = chi2(observed, expected)
        val p = VvSupport.chiSquareP(x2, bins * bins - 1)
        println("BS4: chi2=${"%.2f".format(x2)} df=99 p=${"%.4f".format(p)} elapsed=${run.elapsedMs}ms")
        assertTrue(x2 <= 148.23, "BS4: chi2 = $x2 exceeds 148.23")
        assertTrue(p >= 0.001, "BS4: p = $p is below 0.001")
        assertTrue(run.elapsedMs < 60_000, "BS4: sampling took ${run.elapsedMs} ms (limit 60 000 ms)")
    }

    /**
     * BS5: the direction is uniform: 12 bins of `directionRad mod 2 pi` of the same run;
     * chi-square on 11 df <= 31.264.
     */
    @Test
    fun bs5DirectionUniform() {
        val run = boundStationary
        val bins = 12
        val counts = LongArray(bins)
        for (i in 0 until 4000) {
            val angle = run.dirs[i].mod(2.0 * PI)
            val b = minOf((angle / (2.0 * PI) * bins).toInt(), bins - 1)
            counts[b]++
        }
        val expected = DoubleArray(bins) { 4000.0 / bins }
        val x2 = chi2(counts, expected)
        val p = VvSupport.chiSquareP(x2, bins - 1)
        println("BS5: chi2=${"%.2f".format(x2)} df=11 p=${"%.4f".format(p)} elapsed=${run.elapsedMs}ms")
        assertTrue(x2 <= 31.264, "BS5: chi2 = $x2 exceeds 31.264")
        assertTrue(p >= 0.001, "BS5: p = $p is below 0.001")
    }

    /**
     * BS6: the speed histogram: 15 bins of [0, 15] of the same run against the reference
     * proportions of the M4 table; chi-square on 14 df <= 36.123.
     */
    @Test
    fun bs6SpeedHistogram() {
        val run = boundStationary
        val proportions = doubleArrayOf(
            0.08974, 0.06358, 0.06237, 0.06294, 0.06296, 0.06287, 0.06274, 0.06265,
            0.06300, 0.06330, 0.06254, 0.06350, 0.06294, 0.06489, 0.08998,
        )
        val counts = VvSupport.histogramInt(run.speeds, 0.0, 15.0, proportions.size)
        val expected = DoubleArray(proportions.size) { 4000.0 * proportions[it] }
        val x2 = chi2(counts, expected)
        val p = VvSupport.chiSquareP(x2, proportions.size - 1)
        println("BS6: chi2=${"%.2f".format(x2)} df=14 p=${"%.4f".format(p)} elapsed=${run.elapsedMs}ms")
        assertTrue(x2 <= 36.123, "BS6: chi2 = $x2 exceeds 36.123")
        assertTrue(p >= 0.001, "BS6: p = $p is below 0.001")
    }

    // -------------------------------------------------------------------------- SmoothRandom

    /**
     * SR1 / TC-51: the target-speed sampler: `sampleSmoothRandomTargetSpeed(Random(7), 15.0,
     * [(5, 0.25), (10, 0.25), (15, 0.25)])`, n = 200 000: atom counts 50 000 +- 774; chi-square
     * over 4 categories (df 3) <= 16.266; the continuous draws (about 50 000) one-sample KS
     * against U(0, 15) <= 0.0073.
     */
    @Test
    fun tc51SmoothRandomTargetSampler() {
        val n = 200_000
        val rng = shared(7)
        val prefs = listOf(Pair(5.0, 0.25), Pair(10.0, 0.25), Pair(15.0, 0.25))
        val started = System.nanoTime()
        val atom = LongArray(3)
        val continuous = DoubleArray(n)
        var continuousCount = 0
        for (i in 0 until n) {
            val v = sampleSmoothRandomTargetSpeed(rng, 15.0, prefs)
            when (v) {
                5.0 -> atom[0]++
                10.0 -> atom[1]++
                15.0 -> atom[2]++
                else -> continuous[continuousCount++] = v
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val counts = longArrayOf(atom[0], atom[1], atom[2], continuousCount.toLong())
        val expected = DoubleArray(4) { n / 4.0 }
        val x2 = chi2(counts, expected)
        val p = VvSupport.chiSquareP(x2, 3)
        val cont = continuous.copyOf(continuousCount)
        val ksStat = ks(cont) { x -> x / 15.0 }
        println(
            "TC-51/SR1: atoms=${counts.toList()} chi2=${"%.2f".format(x2)} df=3 p=${"%.4f".format(p)} " +
                "KS=${"%.4f".format(ksStat)} elapsed=${elapsedMs}ms",
        )
        for (i in 0 until 3) {
            assertTrue(abs(counts[i] - 50_000L) <= 774L, "TC-51: atom $i count ${counts[i]} not 50 000 +- 774")
        }
        assertTrue(x2 <= 16.266, "TC-51: chi2 = $x2 exceeds 16.266")
        assertTrue(ksStat <= 0.0073, "TC-51: continuous KS = $ksStat exceeds 0.0073")
        assertTrue(elapsedMs < 60_000, "TC-51: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    /**
     * The SmoothRandom reference run `Random(42)`, N = 4000, T = 600 (SR2, SR4, SR5): the speed,
     * direction and position at T and the two event counters.
     */
    private class SmoothReferenceRun {
        val speeds = DoubleArray(4000)
        val dirs = DoubleArray(4000)
        val xs = DoubleArray(4000)
        val ys = DoubleArray(4000)
        val speedEvents = IntArray(4000)
        val directionEvents = IntArray(4000)
        val elapsedMs: Long

        init {
            val started = System.nanoTime()
            val area = Area(5000, 5000)
            val rng = KotlinRandomRng(Random(42))
            val prefs = listOf(Pair(5.0, 0.25), Pair(10.0, 0.25), Pair(15.0, 0.25))
            for (i in 0 until 4000) {
                val x = rng.nextDouble(5000.0)
                val y = rng.nextDouble(5000.0)
                val model = SmoothRandom(
                    area,
                    rng,
                    15.0,
                    preferredSpeeds = prefs,
                    maxAccel = 1.0,
                    minAccel = -1.0,
                    speedChangeRate = 1.0 / 60.0,
                    directionChangeRate = 1.0 / 60.0,
                    curveTimeMin = 2.0,
                    curveTimeMax = 10.0,
                )
                val car = Car(i, Point(x, y), model)
                repeat(600) { car.move() }
                speeds[i] = model.speed
                dirs[i] = model.directionRad
                xs[i] = car.position.x
                ys[i] = car.position.y
                speedEvents[i] = model.speedChangeEvents
                directionEvents[i] = model.directionChangeEvents
            }
            elapsedMs = (System.nanoTime() - started) / 1_000_000
        }
    }

    private val smoothReference: SmoothReferenceRun by lazy { SmoothReferenceRun() }

    /**
     * SR2: the event counters are Poisson(10): mean 10 +- 0.20; six bins [0,5), [5,8), [8,11),
     * [11,14), [14,17), [17, inf) with probabilities 0.0293, 0.1910, 0.3628, 0.2814, 0.1085,
     * 0.0270; chi-square on 5 df <= 20.515 for each counter.
     */
    @Test
    fun sr2PoissonEventCounts() {
        val run = smoothReference
        val probabilities = doubleArrayOf(0.0293, 0.1910, 0.3628, 0.2814, 0.1085, 0.0270)
        val bounds = intArrayOf(5, 8, 11, 14, 17)
        for ((name, events) in listOf("speed" to run.speedEvents, "direction" to run.directionEvents)) {
            val counts = LongArray(probabilities.size)
            var sum = 0.0
            for (e in events) {
                sum += e
                var bin = 0
                while (bin < bounds.size && e >= bounds[bin]) bin++
                counts[bin]++
            }
            val m = sum / events.size
            val expected = DoubleArray(probabilities.size) { 4000.0 * probabilities[it] }
            val x2 = chi2(counts, expected)
            val p = VvSupport.chiSquareP(x2, probabilities.size - 1)
            println(
                "SR2 $name: mean=${"%.4f".format(m)} bins=${counts.toList()} chi2=${"%.2f".format(x2)} " +
                    "df=5 p=${"%.4f".format(p)} elapsed=${run.elapsedMs}ms",
            )
            assertEquals(10.0, m, 0.20, "SR2 $name: |mean - 10| <= 0.20")
            assertTrue(x2 <= 20.515, "SR2 $name: chi2 = $x2 exceeds 20.515")
            assertTrue(p >= 0.001, "SR2 $name: p = $p is below 0.001")
        }
        assertTrue(run.elapsedMs < 60_000, "SR2: sampling took ${run.elapsedMs} ms (limit 60 000 ms)")
    }

    /**
     * SR3 / TC-52: the invariants of the reference configuration with `Random(13)`,
     * `Area(5000,5000)`, N = 200, T = 3000, the reflection of each step recorded: 0 <= speed <=
     * 15; |delta speed| <= 1.0; |delta direction| <= pi/2 on every step without a reflection
     * (<= pi on a reflection step); 0 <= x, y <= 5000; finite; at least one reflection
     * (tolerance 1e-12).
     */
    @Test
    fun tc52SmoothRandomInvariants() {
        val area = Area(5000, 5000)
        val n = 200
        val rng = shared(13)
        val prefs = listOf(Pair(5.0, 0.25), Pair(10.0, 0.25), Pair(15.0, 0.25))
        val cars = ArrayList<Car>(n)
        for (i in 0 until n) {
            val x = rng.nextDouble(5000.0)
            val y = rng.nextDouble(5000.0)
            val model = SmoothRandom(
                area, rng, 15.0, preferredSpeeds = prefs, maxAccel = 1.0, minAccel = -1.0,
                speedChangeRate = 1.0 / 60.0, directionChangeRate = 1.0 / 60.0,
                curveTimeMin = 2.0, curveTimeMax = 10.0,
            )
            cars.add(Car(i, Point(x, y), model))
        }
        val started = System.nanoTime()
        var reflections = 0L
        var maxNonReflectTurn = 0.0
        var maxReflectTurn = 0.0
        for (t in 1..3000) {
            for (car in cars) {
                val model = car.mobilityModel as SmoothRandom
                val speedBefore = model.speed
                val dirBefore = model.directionRad
                val refBefore = model.reflectionCount
                car.move()
                val reflected = model.reflectionCount > refBefore
                val x = car.position.x
                val y = car.position.y
                val speed = model.speed
                val direction = model.directionRad
                assertTrue(x.isFinite() && y.isFinite() && speed.isFinite() && direction.isFinite(), "TC-52 finite")
                assertTrue(speed >= 0.0 && speed <= 15.0, "TC-52: speed $speed outside [0, 15] at t=$t")
                assertTrue(abs(speed - speedBefore) <= 1.0 + 1e-12, "TC-52: |delta speed| at t=$t")
                assertTrue(x >= 0.0 && x <= 5000.0, "TC-52: x = $x outside [0, 5000] at t=$t")
                assertTrue(y >= 0.0 && y <= 5000.0, "TC-52: y = $y outside [0, 5000] at t=$t")
                val turn = abs(wrapPi(direction - dirBefore))
                if (reflected) {
                    reflections++
                    if (turn > maxReflectTurn) maxReflectTurn = turn
                    assertTrue(turn <= PI + 1e-12, "TC-52: reflection-step turn $turn exceeds pi at t=$t")
                } else {
                    if (turn > maxNonReflectTurn) maxNonReflectTurn = turn
                    assertTrue(turn <= PI / 2.0 + 1e-12, "TC-52: turn $turn exceeds pi/2 at t=$t")
                }
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println(
            "TC-52/SR3: 200 cars x 3000 steps, reflections=$reflections " +
                "max non-reflect turn=${"%.4f".format(maxNonReflectTurn)} " +
                "max reflect turn=${"%.4f".format(maxReflectTurn)} elapsed=${elapsedMs}ms",
        )
        assertTrue(reflections > 0, "TC-52: at least one reflection")
        assertTrue(elapsedMs < 60_000, "TC-52: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    /**
     * SR4: the stationary speed law of the reference run (N = 4000, T = 600, `Random(42)`):
     * mean 9.371 +- 0.254, sd 4.015 +- 0.18, and the 15-bin histogram of the M5 table;
     * chi-square on 14 df <= 36.123.
     */
    @Test
    fun sr4StationarySpeedLaw() {
        val run = smoothReference
        val proportions = doubleArrayOf(
            0.01230, 0.01338, 0.01400, 0.01668, 0.01864, 0.23240, 0.03372, 0.03362,
            0.03452, 0.03636, 0.24140, 0.03090, 0.03132, 0.03058, 0.22018,
        )
        val m = mean(run.speeds)
        val s = sd(run.speeds)
        val counts = VvSupport.histogramInt(run.speeds, 0.0, 15.0, proportions.size)
        val expected = DoubleArray(proportions.size) { 4000.0 * proportions[it] }
        val x2 = chi2(counts, expected)
        val p = VvSupport.chiSquareP(x2, proportions.size - 1)
        println(
            "SR4: mean=${"%.3f".format(m)} sd=${"%.3f".format(s)} chi2=${"%.2f".format(x2)} " +
                "df=14 p=${"%.4f".format(p)} elapsed=${run.elapsedMs}ms",
        )
        assertEquals(9.371, m, 0.254, "SR4: mean speed")
        assertEquals(4.015, s, 0.18, "SR4: sd speed")
        assertTrue(x2 <= 36.123, "SR4: chi2 = $x2 exceeds 36.123")
        assertTrue(p >= 0.001, "SR4: p = $p is below 0.001")
        assertTrue(run.elapsedMs < 60_000, "SR4: sampling took ${run.elapsedMs} ms (limit 60 000 ms)")
    }

    /**
     * SR5: positions and directions of the same run are uniform: 10 x 10 position histogram
     * chi-square on 99 df <= 148.23; 12 direction bins chi-square on 11 df <= 31.264.
     */
    @Test
    fun sr5PositionsAndDirectionsUniform() {
        val run = smoothReference
        val bins = 10
        val counts = Array(bins) { LongArray(bins) }
        for (i in 0 until 4000) {
            val bi = minOf((run.xs[i] / 5000.0 * bins).toInt(), bins - 1)
            val bj = minOf((run.ys[i] / 5000.0 * bins).toInt(), bins - 1)
            counts[bi][bj]++
        }
        val observed = LongArray(bins * bins)
        for (i in 0 until bins) for (j in 0 until bins) observed[i * bins + j] = counts[i][j]
        val expectedPosition = DoubleArray(bins * bins) { 4000.0 / (bins * bins) }
        val x2Pos = chi2(observed, expectedPosition)
        val pPos = VvSupport.chiSquareP(x2Pos, bins * bins - 1)

        val dirBins = 12
        val dirCounts = LongArray(dirBins)
        for (i in 0 until 4000) {
            val angle = run.dirs[i].mod(2.0 * PI)
            dirCounts[minOf((angle / (2.0 * PI) * dirBins).toInt(), dirBins - 1)]++
        }
        val expectedDir = DoubleArray(dirBins) { 4000.0 / dirBins }
        val x2Dir = chi2(dirCounts, expectedDir)
        val pDir = VvSupport.chiSquareP(x2Dir, dirBins - 1)
        println(
            "SR5: positions chi2=${"%.2f".format(x2Pos)} df=99 p=${"%.4f".format(pPos)}; " +
                "directions chi2=${"%.2f".format(x2Dir)} df=11 p=${"%.4f".format(pDir)} " +
                "elapsed=${run.elapsedMs}ms",
        )
        assertTrue(x2Pos <= 148.23, "SR5: positions chi2 = $x2Pos exceeds 148.23")
        assertTrue(pPos >= 0.001, "SR5: positions p = $pPos is below 0.001")
        assertTrue(x2Dir <= 31.264, "SR5: directions chi2 = $x2Dir exceeds 31.264")
        assertTrue(pDir >= 0.001, "SR5: directions p = $pDir is below 0.001")
    }

    /**
     * SR6: no speed decay: `Random(21)` at T = 100 and `Random(22)` at T = 600, N = 4000 each:
     * both means within 0.36 of 9.371 and |mean_100 - mean_600| <= 0.36.
     */
    @Test
    fun sr6NoSpeedDecay() {
        val started = System.nanoTime()
        val mean100 = smoothMeanSpeed(21, 100)
        val mean600 = smoothMeanSpeed(22, 600)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println(
            "SR6: mean(T=100)=${"%.4f".format(mean100)} mean(T=600)=${"%.4f".format(mean600)} " +
                "diff=${"%.4f".format(abs(mean100 - mean600))} elapsed=${elapsedMs}ms",
        )
        assertEquals(9.371, mean100, 0.36, "SR6: mean at T = 100")
        assertEquals(9.371, mean600, 0.36, "SR6: mean at T = 600")
        assertTrue(abs(mean100 - mean600) <= 0.36, "SR6: |mean_100 - mean_600| <= 0.36")
        assertTrue(elapsedMs < 60_000, "SR6: sampling took $elapsedMs ms (limit 60 000 ms)")
    }

    /** The mean speed at T of a reference-configuration ensemble of 4000 cars on `Random(seed)`. */
    private fun smoothMeanSpeed(seed: Int, steps: Int): Double {
        val area = Area(5000, 5000)
        val rng = shared(seed)
        val prefs = listOf(Pair(5.0, 0.25), Pair(10.0, 0.25), Pair(15.0, 0.25))
        var sum = 0.0
        for (i in 0 until 4000) {
            val x = rng.nextDouble(5000.0)
            val y = rng.nextDouble(5000.0)
            val model = SmoothRandom(
                area, rng, 15.0, preferredSpeeds = prefs, maxAccel = 1.0, minAccel = -1.0,
                speedChangeRate = 1.0 / 60.0, directionChangeRate = 1.0 / 60.0,
                curveTimeMin = 2.0, curveTimeMax = 10.0,
            )
            val car = Car(i, Point(x, y), model)
            repeat(steps) { car.move() }
            sum += model.speed
        }
        return sum / 4000
    }
}
