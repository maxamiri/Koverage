// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Test support for the verification and validation (V&V) test suite.
 *
 * This object is in the test source set only; it contains no production code. The
 * project has no statistics dependency (build.gradle.kts has only `kotlin("test")`),
 * so the one statistical function needed by the chi-square tests, [chiSquareP], is
 * implemented here.
 */
object VvSupport {
    /** Relative convergence tolerance of the incomplete-gamma iterations. */
    private const val EPS = 1.0e-15

    /** Floor value used to avoid division by zero in the continued fraction. */
    private const val TINY = 1.0e-300

    /** Maximum number of iterations of the series / continued fraction. */
    private const val MAX_ITER = 10_000

    /** Bernoulli numbers B_2, B_4, ..., B_16, the coefficients of Stirling's series for ln(Gamma). */
    private val bernoulli = doubleArrayOf(
        1.0 / 6.0,
        -1.0 / 30.0,
        1.0 / 42.0,
        -1.0 / 30.0,
        5.0 / 66.0,
        -691.0 / 2730.0,
        7.0 / 6.0,
        -3617.0 / 510.0,
    )

    /**
     * Upper-tail probability P(X >= chi2) of the chi-square distribution with [df] degrees of freedom.
     *
     * Returns `Q(df/2, chi2/2)` of the regularised upper incomplete gamma function. For
     * `x < a + 1` the series for `P(a, x)` is summed and the result is `1 - P`; otherwise
     * the Lentz continued fraction for `Q(a, x)` is evaluated. The log-Gamma factor is
     * `lnGamma(a)` (the spec's `Math.lgamma` does not exist in Java/Kotlin; see [lnGamma]).
     *
     * @param chi2 The chi-square statistic; must be non-negative.
     * @param df The degrees of freedom; must be positive.
     * @return The p-value P(X >= chi2), in [0, 1].
     */
    fun chiSquareP(chi2: Double, df: Int): Double {
        require(df > 0) { "df must be positive, was $df" }
        require(chi2 >= 0.0) { "chi2 must be non-negative, was $chi2" }
        if (chi2 == 0.0) return 1.0
        val a = df / 2.0
        val x = chi2 / 2.0
        return if (x < a + 1.0) 1.0 - gammaSeriesP(a, x) else gammaContinuedFractionQ(a, x)
    }

    /**
     * Sections the values [xs] into [bins] equal bins on `[lo, hi)`.
     *
     * Bin `k` holds the values with `min(floor((x - lo) / (hi - lo) * bins), bins - 1) == k`;
     * a value equal to `hi` therefore falls in the last bin. Values below `lo` are counted
     * in bin 0 (this lower clamp is not in the spec formula, which only clamps at the top;
     * it affects no value in `[lo, hi)`).
     *
     * @param xs The samples to bin.
     * @param lo Lower edge of the histogram range.
     * @param hi Upper edge of the histogram range; must be greater than [lo].
     * @param bins Number of bins; must be positive.
     * @return The count per bin.
     */
    fun histogramInt(xs: DoubleArray, lo: Double, hi: Double, bins: Int): LongArray {
        require(bins > 0) { "bins must be positive, was $bins" }
        require(hi > lo) { "hi must be greater than lo (lo=$lo, hi=$hi)" }
        val counts = LongArray(bins)
        for (x in xs) {
            val bin = floor((x - lo) / (hi - lo) * bins).toInt().coerceIn(0, bins - 1)
            counts[bin]++
        }
        return counts
    }

    /**
     * Creates [n] cars on one shared random stream.
     *
     * For `i in 0 until n`: first draw the initial position
     * `Point(random.nextDouble(W), random.nextDouble(L))`, then construct the model with
     * the same [random]. The order matters: the `RandomDirection` constructor consumes two
     * further draws, `RandomWaypoint` and `Enterprise` consume none. One `Random` instance
     * is shared by all cars; the generators use one stream per device instead ([streamCars]).
     *
     * @param model One of `"RandomWaypoint"`, `"RandomDirection"`, `"Enterprise"`.
     * @param W Width of the area in metres.
     * @param L Height of the area in metres.
     * @param vmin Minimum trip speed in m/s.
     * @param vmax Maximum trip speed in m/s.
     * @param wait Wait-time parameter of the model (seconds).
     * @param n Number of cars.
     * @param random The random stream (one instance, shared by all cars).
     * @return The list of cars, in creation order (`id` 0 to `n - 1`).
     */
    fun makeCars(
        model: String,
        W: Int,
        L: Int,
        vmin: Double,
        vmax: Double,
        wait: Int,
        n: Int,
        random: Random,
    ): List<Car> {
        val area = Area(W, L)
        val rng = KotlinRandomRng(random)
        val cars = ArrayList<Car>(n)
        for (i in 0 until n) {
            val position = Point(
                random.nextDouble(W.toDouble()),
                random.nextDouble(L.toDouble()),
            )
            val mobilityModel = when (model) {
                "RandomWaypoint" -> RandomWaypoint(area, vmin, vmax, wait, rng)
                "RandomDirection" -> RandomDirection(area, vmin, vmax, wait, rng)
                "Enterprise" -> Enterprise(area, vmin, vmax, wait, rng)
                else -> throw IllegalArgumentException("Unsupported mobility model: $model")
            }
            cars.add(Car(i, position, mobilityModel))
        }
        return cars
    }

    /**
     * Calls `move()` on every car in list order, [steps] times.
     *
     * @param cars The cars to move.
     * @param steps Number of time steps.
     */
    fun moveAll(cars: List<Car>, steps: Int) {
        repeat(steps) { cars.forEach { it.move() } }
    }

    /**
     * Exact number of lattice cells in a disk of integer radius [r]: equation (A-1) of the spec.
     *
     * `N(r) = 4r + 1 + 4 * sum_{k=1..r} floor(sqrt(r^2 - k^2))`, evaluated with integer
     * arithmetic only (an `isqrt` loop), so the result is exact.
     *
     * @param r Radius in cells; must be non-negative.
     * @return The number of integer points `(u, v)` with `u^2 + v^2 <= r^2`.
     */
    fun diskCellCount(r: Int): Long {
        require(r >= 0) { "r must be non-negative, was $r" }
        val rSquared = r.toLong() * r.toLong()
        var total = 4L * r + 1L
        for (k in 1..r) {
            total += 4L * isqrt(rSquared - k.toLong() * k.toLong())
        }
        return total
    }

    /**
     * Number of grid cells covered by a disk of radius [r] anchored at `(cx, cy)`.
     *
     * Counts the pairs `(i, j)` with `0 <= i < W`, `0 <= j < L` and
     * `(i - cx)^2 + (j - cy)^2 <= r^2`; that is the predicate of the disk model (`DiskRange.covers`,
     * DEF-3) after clipping the bounding box to the grid (the "boundary effect" of Case B).
     * Cost O(r^2).
     *
     * @param W Width of the grid in cells.
     * @param L Height of the grid in cells.
     * @param r Radius in cells; must be non-negative.
     * @param cx X coordinate of the anchor (may lie outside the grid).
     * @param cy Y coordinate of the anchor (may lie outside the grid).
     * @return The number of covered cells.
     */
    fun clipDiskCells(W: Int, L: Int, r: Int, cx: Int, cy: Int): Int {
        require(r >= 0) { "r must be non-negative, was $r" }
        val rSquared = r.toLong() * r.toLong()
        var count = 0
        for (i in maxOf(0, cx - r)..minOf(W - 1, cx + r)) {
            val dx = i.toLong() - cx
            for (j in maxOf(0, cy - r)..minOf(L - 1, cy + r)) {
                val dy = j.toLong() - cy
                if (dx * dx + dy * dy <= rSquared) count++
            }
        }
        return count
    }

    /**
     * The generator line (`trace-format.md` REQ-T-10) of [config]: the 12 fields of the
     * `simulation_configs.csv` grammar.
     */
    fun lineOf(config: SimulationConfig): String = listOf(
        config.carCount.toString(),
        config.area.width.toString(),
        config.area.height.toString(),
        config.duration.toString(),
        config.radius.toString(),
        config.mobilityModelType,
        config.tripMinSpeed.toString(),
        config.tripMaxSpeed.toString(),
        config.waitTime.toString(),
        config.seed.toString(),
        config.history.toString(),
        config.logFile,
    ).joinToString(",")

    /**
     * The cars of the generator [line], built as `prng.md` REQ-P-1 says and without the generator:
     * one stream `seed(seed64, k)` per car, two draws for its position, then its model.
     */
    fun streamCars(line: String): List<Car> {
        val cfg = KvTraceGen.config(line)
        return (0 until cfg.carCount).map { k ->
            val rng = StreamRng(seed(cfg.seed, k.toLong()))
            val x = rng.nextDouble(cfg.area.width.toDouble())
            val y = rng.nextDouble(cfg.area.height.toDouble())
            Car(k, Point(x, y), makeModel(cfg, rng))
        }
    }

    /** The core's result on the generated trace of [line], read with the line's radius and history. */
    fun coverageRun(line: String): CoverageResult {
        val cfg = KvTraceGen.config(line)
        val trace = KvTraceGen.generateRows(line)
        return CoverageCore(cfg.area, DiskRange(cfg.radius.toInt()), cfg.history).run(trace.meta, trace.rows)
    }

    /** [coverageRun] of [config] through its generator line. */
    fun coverageRun(config: SimulationConfig): CoverageResult = coverageRun(lineOf(config))

    /** The percentage of [result]: `percent_num / percent_den` in binary64 (DEF-8). */
    fun percentage(result: CoverageResult): Double =
        result.percentNum.toDouble() / result.percentDen.toDouble()

    /** Regularised lower incomplete gamma function `P(a, x)` by its series (for `x < a + 1`). */
    private fun gammaSeriesP(a: Double, x: Double): Double {
        var ap = a
        var sum = 1.0 / a
        var del = sum
        for (n in 1..MAX_ITER) {
            ap += 1.0
            del *= x / ap
            sum += del
            if (abs(del) < abs(sum) * EPS) break
        }
        return sum * exp(-x + a * Math.log(x) - lnGamma(a))
    }

    /** Regularised upper incomplete gamma function `Q(a, x)` by the modified Lentz continued fraction. */
    private fun gammaContinuedFractionQ(a: Double, x: Double): Double {
        var b = x + 1.0 - a
        var c = 1.0 / TINY
        var d = 1.0 / b
        var h = d
        for (i in 1..MAX_ITER) {
            val an = -i * (i - a)
            b += 2.0
            d = an * d + b
            if (abs(d) < TINY) d = TINY
            c = b + an / c
            if (abs(c) < TINY) c = TINY
            d = 1.0 / d
            val delta = d * c
            h *= delta
            if (abs(delta - 1.0) < EPS) break
        }
        return exp(-x + a * Math.log(x) - lnGamma(a)) * h
    }

    /** Integer floor of the square root of a non-negative [Long]. */
    private fun isqrt(n: Long): Long {
        var s = sqrt(n.toDouble()).toLong()
        while ((s + 1) * (s + 1) <= n) s++
        while (s * s > n) s--
        return s
    }

    /**
     * Natural logarithm of the Gamma function for `x > 0`.
     *
     * Java and Kotlin have no `lgamma` (the function named in the spec is C's), so it is
     * computed here: the argument is shifted up until `z >= 10`
     * (`lnGamma(x) = lnGamma(x + m) - sum_{k=0}^{m-1} ln(x + k)`), then Stirling's series is
     * summed with the Bernoulli numbers B_2 ... B_16; the first omitted term at `z = 10` is
     * below 1e-17. Checked against Python's `math.lgamma` over x in [0.001, 200] (maximum
     * absolute difference 3.4e-13, and 2.8e-14 at x = 49.5).
     */
    private fun lnGamma(x: Double): Double {
        require(x > 0.0) { "lnGamma needs x > 0, was $x" }
        var z = x
        var logSum = 0.0
        while (z < 10.0) {
            logSum += Math.log(z)
            z += 1.0
        }
        var result = (z - 0.5) * Math.log(z) - z + 0.5 * Math.log(2.0 * PI)
        for (k in bernoulli.indices) {
            val twoN = 2.0 * (k + 1)
            result += bernoulli[k] / (twoN * (twoN - 1.0) * Math.pow(z, twoN - 1.0))
        }
        return result - logSum
    }
}
