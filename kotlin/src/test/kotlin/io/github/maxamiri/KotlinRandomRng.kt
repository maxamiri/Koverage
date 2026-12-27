// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.random.Random

/** `kotlin.random.Random` as an [Rng], for tests that drive a model class with one shared stream. */
class KotlinRandomRng(private val random: Random) : Rng {
    override fun nextDouble(): Double = random.nextDouble()

    override fun nextDouble(until: Double): Double = random.nextDouble(until)

    override fun nextDouble(from: Double, until: Double): Double = random.nextDouble(from, until)

    override fun nextInt(until: Int): Int = random.nextInt(until)

    override fun nextBoolean(): Boolean = random.nextBoolean()
}
