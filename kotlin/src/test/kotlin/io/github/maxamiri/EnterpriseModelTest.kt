// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.exp
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Case F of the validation tests: the Specialised (Enterprise) model.
 *
 * F1 checks the two parameter tables against the published table (M7),
 * against the single `EnterpriseParams` object and against the
 * delegating functions of `ComputeModels.kt`; F2 checks the normalised probability formula (F-1);
 * F3 and F4 sample `generateValue` 200 000 times per speed class and compare the counts of the
 * values 0..60 plus one tail bin with the table (chi-square, df 61).
 *
 * Since F1 (Step 5 of the fix round) `generateValue` draws from the seeded `random` stream, so
 * F3 and F4 are deterministic: the `Enterprise(..., Random(1))` of each test fixes the stream. The
 * level is tightened to p >= 1e-6 (df 61, critical 128.524); the false-fail probability is 1e-6 per
 * table, 8 tables in total (4 speed classes in F3, 4 direction classes in F4).
 */
class EnterpriseModelTest {
    /**
     * F1: the Enterprise parameter tables equal the thesis table (M7), are the `EnterpriseParams`
     * tables and agree with the `ComputeModels` delegation functions.
     *
     * The Enterprise tables are checked for min, max, a, b and range (0..80 for speed, 0..180 for
     * direction), and for identity with `EnterpriseParams.speedClasses` / `directionClasses`.
     * `getDirectionModelParams` and `getSpeedModelParams` are checked at 1, 20, 40 and 60 km/h
     * (classes 0, 1, 2, 3), at 0.0 km/h (both return the class 0-20 parameters; the SmartIoT2025 version
     * covered speeds above 0) and at 120.0 km/h (both return the last class, the open-ended "Class 60+", F11);
     * `getSpeedModelParams(-1.0)` must throw `IllegalArgumentException`. `generateValue(120,
     * speedParams)` is in 0..80.
     */
    @Test
    fun parameterTablesMatchThesis() {
        val enterprise = Enterprise(Area(100, 100), 5.0, 15.0, 0, KotlinRandomRng(Random(1)))
        // M7: class min, max (km/h), direction a, direction b, speed a, speed b.
        val thesis = listOf(
            doubleArrayOf(0.0, 20.0, 0.3679, 0.0647, 0.7186, 0.0999),
            doubleArrayOf(20.0, 40.0, 0.5312, 0.0982, 0.7443, 0.0999),
            doubleArrayOf(40.0, 60.0, 0.7148, 0.0999, 0.5538, 0.0896),
            doubleArrayOf(60.0, 100.0, 0.7830, 0.0999, 0.5937, 0.0999),
        )
        assertEquals(thesis.size, enterprise.speedParams.size, "F1: four speed classes")
        assertEquals(thesis.size, enterprise.directionParams.size, "F1: four direction classes")
        for (k in thesis.indices) {
            val row = thesis[k]
            val direction = enterprise.directionParams[k]
            val speed = enterprise.speedParams[k]
            assertEquals(row[0].toInt(), direction.min, "F1: directionParams[$k].min")
            assertEquals(row[1].toInt(), direction.max, "F1: directionParams[$k].max")
            assertEquals(row[0].toInt(), speed.min, "F1: speedParams[$k].min")
            assertEquals(row[1].toInt(), speed.max, "F1: speedParams[$k].max")
            assertEquals(row[2], direction.a, 1e-12, "F1: directionParams[$k].a")
            assertEquals(row[3], direction.b, 1e-12, "F1: directionParams[$k].b")
            assertEquals(row[4], speed.a, 1e-12, "F1: speedParams[$k].a")
            assertEquals(row[5], speed.b, 1e-12, "F1: speedParams[$k].b")
            assertEquals((0..180).toList(), direction.range, "F1: direction change range is 0..180")
            assertEquals((0..80).toList(), speed.range, "F1: speed change range is 0..80")
        }
        assertEquals(
            EnterpriseParams.speedClasses,
            enterprise.speedParams,
            "F1: speedParams is the EnterpriseParams speed table",
        )
        assertEquals(
            EnterpriseParams.directionClasses,
            enterprise.directionParams,
            "F1: directionParams is the EnterpriseParams direction table",
        )

        // The delegating ComputeModels functions: speed 1 selects class 0, 20 class 1, 40 class 2,
        // 60 class 3.
        val probeSpeeds = doubleArrayOf(1.0, 20.0, 40.0, 60.0)
        for (k in probeSpeeds.indices) {
            val (directionA, directionB) = getDirectionModelParams(probeSpeeds[k])
            val (speedA, speedB) = getSpeedModelParams(probeSpeeds[k])
            assertEquals(
                enterprise.directionParams[k].a,
                directionA,
                1e-12,
                "F1: getDirectionModelParams(${probeSpeeds[k]}) a",
            )
            assertEquals(
                enterprise.directionParams[k].b,
                directionB,
                1e-12,
                "F1: getDirectionModelParams(${probeSpeeds[k]}) b",
            )
            assertEquals(
                enterprise.speedParams[k].a,
                speedA,
                1e-12,
                "F1: getSpeedModelParams(${probeSpeeds[k]}) a",
            )
            assertEquals(
                enterprise.speedParams[k].b,
                speedB,
                1e-12,
                "F1: getSpeedModelParams(${probeSpeeds[k]}) b",
            )
        }

        // 0 km/h is class 0-20 in the table, and since F17 both functions return that class
        // (the SmartIoT2025 version covered speeds above 0).
        assertEquals(
            0,
            enterprise.speedParams.indexOfFirst { 0 in it.min until it.max },
            "F1: 0 km/h belongs to Enterprise class 0-20",
        )
        assertParams(0.3679, 0.0647, getDirectionModelParams(0.0), "F1: getDirectionModelParams(0.0)")
        assertParams(0.7186, 0.0999, getSpeedModelParams(0.0), "F1: getSpeedModelParams(0.0)")
        // 120 km/h is in the open-ended last class (the SmartIoT2025 version covered speeds up to 100 km/h).
        assertParams(0.5937, 0.0999, getSpeedModelParams(120.0), "F1: getSpeedModelParams(120.0)")
        assertParams(0.7830, 0.0999, getDirectionModelParams(120.0), "F1: getDirectionModelParams(120.0)")
        assertFailsWith<IllegalArgumentException>("F1: getSpeedModelParams(-1.0) must throw") {
            getSpeedModelParams(-1.0)
        }
        val drawnAbove100 = enterprise.generateValue(120, enterprise.speedParams)
        assertTrue(
            drawnAbove100 in 0..80,
            "F1: generateValue(120, speedParams) = $drawnAbove100 is outside 0..80",
        )
        println(
            "F1: tables equal the M7 table and EnterpriseParams; get*ModelParams at 0.0 and 120.0 " +
                "as tabled, -1.0 throws; generateValue(120, speedParams) = $drawnAbove100 in 0..80",
        )
    }

    /**
     * F2: the normalised probability table has the form (F-1) `p_k = e^(-bk) / sum_j e^(-bj)`.
     *
     * For every `ClassParams` of both tables and every `k` in its `range`: `probabilities[k]` equals
     * the formula within 1e-12, the probabilities sum to 1, and they do not depend on `a` (a
     * `ClassParams` built with `a = 1.0` gives the same table).
     */
    @Test
    fun normalisedProbabilityTableMatchesTheFormula() {
        val enterprise = Enterprise(Area(100, 100), 5.0, 15.0, 0, KotlinRandomRng(Random(1)))
        val tables = listOf("speed" to enterprise.speedParams, "direction" to enterprise.directionParams)
        for ((name, table) in tables) {
            for (params in table) {
                val weights = params.range.map { exp(-params.b * it) }
                val total = weights.sum()
                assertEquals(1.0, params.probabilities.sum(), 1e-12, "F2: $name probabilities sum to 1")
                assertEquals(
                    params.range.size,
                    params.probabilities.size,
                    "F2: $name one probability per range value",
                )
                for (k in params.range.indices) {
                    assertEquals(
                        weights[k] / total,
                        params.probabilities[k],
                        1e-12,
                        "F2: $name p_${params.range[k]} equals e^(-bk)/sum_j e^(-bj)",
                    )
                }
                // The formula (F-1) does not depend on a: ClassParams with a = 1 gives the same table.
                val unitAmplitude = Enterprise.ClassParams(params.min, params.max, params.range, 1.0, params.b)
                for (k in params.range.indices) {
                    assertEquals(
                        params.probabilities[k],
                        unitAmplitude.probabilities[k],
                        1e-12,
                        "F2: $name p_${params.range[k]} is independent of a",
                    )
                }
            }
        }
        println("F2: 8 class tables match p_k = e^(-bk)/sum_j e^(-bj) (sum 1, independent of a)")
    }

    /**
     * F3: the sampled speed changes match the speed-change table.
     *
     * For x in {10, 30, 50, 70} (classes 0..3): 200 000 calls of
     * `generateValue(x, enterprise.speedParams)`; the values 0..60 are binned individually and
     * 61..80 form one tail bin (62 bins, df 61). Expected counts are `N * probabilities[k]` (the
     * published table F-1, not the rounded m/s increment). Asserts chi-square < 128.524 and
     * p >= 1e-6. The draws come from the seeded `Random(1)` stream, so the statistic is the
     * same on every build.
     */
    @Test
    fun sampledSpeedChangesMatchTable() {
        val enterprise = Enterprise(Area(100, 100), 5.0, 15.0, 0, KotlinRandomRng(Random(1)))
        for (x in classMidpoints) {
            val cls = enterprise.speedParams.first { x in it.min until it.max }
            val result = sampleAndTest(enterprise, x, enterprise.speedParams, 80)
            println(
                "F3: speed changes x=$x class=${cls.min}-${cls.max} N=$SAMPLES " +
                    "chi2=${"%.2f".format(result.chi2)} df=${result.df} p=${result.p}",
            )
            assertTrue(
                result.chi2 < CRITICAL_DF61,
                "F3: x=$x chi2=${result.chi2} exceeds the df 61 1e-6 critical value $CRITICAL_DF61",
            )
            assertTrue(result.p >= P_LIMIT, "F3: x=$x p=${result.p} is below $P_LIMIT")
        }
    }

    /**
     * F4: the sampled direction changes match the direction-change table.
     *
     * Same as F3 with `enterprise.directionParams`: values 0..60 binned individually, 61..180 as
     * one tail bin (62 bins, df 61), x in {10, 30, 50, 70}. Asserts chi-square < 128.524 and
     * p >= 1e-6. The draws come from the seeded `Random(1)` stream, so the statistic is the
     * same on every build.
     */
    @Test
    fun sampledDirectionChangesMatchTable() {
        val enterprise = Enterprise(Area(100, 100), 5.0, 15.0, 0, KotlinRandomRng(Random(1)))
        for (x in classMidpoints) {
            val cls = enterprise.directionParams.first { x in it.min until it.max }
            val result = sampleAndTest(enterprise, x, enterprise.directionParams, 180)
            println(
                "F4: direction changes x=$x class=${cls.min}-${cls.max} N=$SAMPLES " +
                    "chi2=${"%.2f".format(result.chi2)} df=${result.df} p=${result.p}",
            )
            assertTrue(
                result.chi2 < CRITICAL_DF61,
                "F4: x=$x chi2=${result.chi2} exceeds the df 61 1e-6 critical value $CRITICAL_DF61",
            )
            assertTrue(result.p >= P_LIMIT, "F4: x=$x p=${result.p} is below $P_LIMIT")
        }
    }

    /** Asserts that a parameter pair equals (a, b) within 1e-12. */
    private fun assertParams(expectedA: Double, expectedB: Double, actual: Pair<Double, Double>, label: String) {
        assertEquals(expectedA, actual.first, 1e-12, "$label: a")
        assertEquals(expectedB, actual.second, 1e-12, "$label: b")
    }

    /** Chi-square statistic, degrees of freedom and p-value of one sampled table. */
    private class TableResult(val chi2: Double, val df: Int, val p: Double)

    /**
     * Samples `generateValue(x, table)` [SAMPLES] times and compares the binned counts with the
     * normalised table of the class selected by [x].
     *
     * Bins: the values 0..60 individually, plus one tail bin 61..[maxValue] (62 bins, df 61).
     * Expected count of bin k <= 60 is `SAMPLES * probabilities[k]`, of the tail bin
     * `SAMPLES * sum_{k=61..maxValue} probabilities[k]`.
     */
    private fun sampleAndTest(
        enterprise: Enterprise,
        x: Int,
        table: List<Enterprise.ClassParams>,
        maxValue: Int,
    ): TableResult {
        val params = table.first { x in it.min until it.max }
        val counts = LongArray(maxValue + 1)
        repeat(SAMPLES) {
            val value = enterprise.generateValue(x, table)
            if (value !in 0..maxValue) {
                fail("F3/F4: generateValue($x, ...) returned $value, outside 0..$maxValue")
            }
            counts[value]++
        }
        val binCount = 62
        val observed = DoubleArray(binCount)
        val expected = DoubleArray(binCount)
        for (k in 0..60) {
            observed[k] = counts[k].toDouble()
            expected[k] = SAMPLES * params.probabilities[k]
        }
        for (k in 61..maxValue) {
            observed[61] += counts[k].toDouble()
            expected[61] += SAMPLES * params.probabilities[k]
        }
        var chi2 = 0.0
        for (k in 0 until binCount) {
            val diff = observed[k] - expected[k]
            chi2 += diff * diff / expected[k]
        }
        val df = binCount - 1
        return TableResult(chi2, df, VvSupport.chiSquareP(chi2, df))
    }

    private companion object {
        /** Draws per class table (spec rows F3/F4: N = 200 000). */
        const val SAMPLES = 200_000

        /** 1e-6 critical value of the chi-square distribution with df 61 (spec M8, D4 F3/F4). */
        const val CRITICAL_DF61 = 128.524

        /** Significance level of F3/F4 after F1 (spec D4: p >= 1e-6). */
        const val P_LIMIT = 1.0e-6

        /** Class representatives: 10 -> class 0-20, 30 -> 20-40, 50 -> 40-60, 70 -> 60-100 km/h. */
        val classMidpoints = intArrayOf(10, 30, 50, 70)
    }
}
