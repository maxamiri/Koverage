// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.exp
import kotlin.math.floor

/**
 * Retrieves the exponential distribution parameters for direction changes.
 *
 * Returns the (a, b) parameters of the class selected by [speed] in
 * [EnterpriseParams.directionClasses]: the class whose
 * `[min, max)` interval contains `floor(speed)`, else the last class (the published open-ended
 * "Class 60+", F11). These parameters are derived from real-world trace analysis for the
 * Enterprise mobility model.
 *
 * @param speed Current speed in km/h; must be finite and >= 0.
 * @return Pair of (a, b) parameters for the exponential distribution.
 * @throws IllegalArgumentException if the speed is negative or not finite.
 */
fun getDirectionModelParams(speed: Double): Pair<Double, Double> {
    require(speed.isFinite() && speed >= 0.0) { "speed must be finite and >= 0, was $speed" }
    val x = floor(speed).toInt()
    val classes = EnterpriseParams.directionClasses
    val index = classes.indexOfFirst { x in it.min until it.max }.takeIf { it != -1 } ?: classes.lastIndex
    val params = classes[index]
    return Pair(params.a, params.b)
}

/**
 * Retrieves the exponential distribution parameters for speed changes.
 *
 * Returns the (a, b) parameters of the class selected by [speed] in
 * [EnterpriseParams.speedClasses]: the class whose
 * `[min, max)` interval contains `floor(speed)`, else the last class (the published open-ended
 * "Class 60+", F11). These parameters are derived from real-world trace analysis for the
 * Enterprise mobility model.
 *
 * @param speed Current speed in km/h; must be finite and >= 0.
 * @return Pair of (a, b) parameters for the exponential distribution.
 * @throws IllegalArgumentException if the speed is negative or not finite.
 */
fun getSpeedModelParams(speed: Double): Pair<Double, Double> {
    require(speed.isFinite() && speed >= 0.0) { "speed must be finite and >= 0, was $speed" }
    val x = floor(speed).toInt()
    val classes = EnterpriseParams.speedClasses
    val index = classes.indexOfFirst { x in it.min until it.max }.takeIf { it != -1 } ?: classes.lastIndex
    val params = classes[index]
    return Pair(params.a, params.b)
}

/**
 * Computes the value of an exponential distribution function.
 *
 * Calculates: f(x) = a * exp(-b * x)
 *
 * @param a Amplitude parameter of the exponential distribution.
 * @param b Decay rate parameter of the exponential distribution.
 * @param x Input value.
 * @return The exponential function value at x.
 */
fun computeExponentialModel(a: Double, b: Double, x: Double): Double {
    return a * exp(-b * x)
}

/**
 * Computes the normalization constant for direction change distributions.
 *
 * Sums the exponential distribution values over the valid direction change
 * range (0-180 degrees) to obtain the normalization constant.
 *
 * @param a Amplitude parameter of the exponential distribution.
 * @param b Decay rate parameter of the exponential distribution.
 * @return The normalization constant (sum of distribution values).
 */
fun normaliseDirection(a: Double, b: Double): Double {
    val fxSum = (0..180).sumOf { x -> computeExponentialModel(a, b, x.toDouble()) }
    return fxSum
}

/**
 * Computes the normalization constant for speed change distributions.
 *
 * Sums the exponential distribution values over the valid speed change
 * range (0-80 km/h) to obtain the normalization constant.
 *
 * @param a Amplitude parameter of the exponential distribution.
 * @param b Decay rate parameter of the exponential distribution.
 * @return The normalization constant (sum of distribution values).
 */
fun normaliseSpeed(a: Double, b: Double): Double {
    val fxSum = (0..80).sumOf { x -> computeExponentialModel(a, b, x.toDouble()) }
    return fxSum
}
