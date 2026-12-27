// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

package io.github.maxamiri

import kotlin.math.floor

/**
 * Represents a 2D point in the simulation space.
 *
 * @property x The x-coordinate of the point (mutable).
 * @property y The y-coordinate of the point (mutable).
 */
data class Point(var x: Double, var y: Double)

/**
 * Represents a rectangular simulation area.
 *
 * @property width The width of the area in meters.
 * @property height The height of the area in meters.
 */
data class Area(val width: Int, val height: Int) {
    /**
     * The total area in square meters.
     */
    val totalArea: Double
        get() = width * height.toDouble()
}

/**
 * Represents a mobile sink (vehicle, AGV, or drone) in the simulation.
 *
 * A car holds a position and the mobility model that moves it; the model classes are the update
 * rules of the trace generators (`spec/generators/`, the generator chapters §4–§5).
 *
 * @property id Unique identifier for this car.
 * @property position Current position of the car in the simulation area.
 * @property mobilityModel The mobility model governing this car's movement.
 */
class Car(val id: Int, var position: Point, var mobilityModel: MobilityModel) {
    /**
     * Moves the car according to its mobility model.
     *
     * This method delegates movement to the assigned [mobilityModel].
     */
    fun move() {
        mobilityModel.move(this)
    }
}

/**
 * Configuration parameters of one run: a generator line.
 *
 * This is the `simulation_configs.csv` line of `spec/trace-format.md` REQ-T-10 (12 or 13
 * fields, parsed by `KvTraceGen.config`): the trace generators (`TraceGen.kt`) and the experiment
 * driver (`ExperimentDriver.kt`) take their generator input in this form. `radius`, `history` and
 * `logFile` are validated here and are not generator inputs: radius and history are run settings
 * of the engine (`--radius-m`, `--history`, `spec/engine.md` REQ-E-1), and the 12th
 * column, the name of a position log, is not used.
 *
 * @property carCount Number of mobile sinks (cars).
 * @property area The simulation area dimensions.
 * @property duration Duration of the simulation in time steps (seconds).
 * @property radius Communication radius of each mobile sink in meters (an engine setting).
 * @property mobilityModelType Type of mobility model to use: "RandomWaypoint", "RandomDirection",
 *   "Enterprise", or one of the parameterised models "GaussMarkov", "Boundless", "SmoothRandom".
 * @property tripMinSpeed Minimum speed in meters per second.
 * @property tripMaxSpeed Maximum speed in meters per second.
 * @property waitTime Waiting time in seconds. Meaning per model: `RandomWaypoint` = fixed pause at each
 *   waypoint; `RandomDirection` = ignored (the SmartIoT2025 version: a uniform maximum pause 0..waitTime at each
 *   boundary hit); `Enterprise` = ignored; `Boundless` and `GaussMarkov` = ignored; `SmoothRandom` = ignored.
 * @property seed Random seed for reproducible simulations.
 * @property history Coverage metric selector. `K <= 0`: the cumulative union over the whole run,
 *   `100·|⋃_{t=1..T} S_t|/(W·L)` (the metric of Chapter 3). `K >= 1`: the mean over t = K..T of the K-step
 *   window coverage `C_t^K` (requires `K <= duration`). K = 1 is the mean instantaneous coverage, not
 *   "no history".
 * @property logFile Path of the position log (the 12th column; validated, not a generator input).
 * @property modelParams The optional 13th column of a generator line: the `key=value` tokens of
 *   the parameterised models (`generators/gauss-markov.md`, `boundless.md`, `smooth-random.md` §2). Empty
 *   for the three models that take none (`RandomWaypoint`, `RandomDirection`, `Enterprise`).
 *
 * The fields are validated on construction: an invalid configuration throws `IllegalArgumentException`
 * whose message names the first field that failed.
 */
data class SimulationConfig(
    val carCount: Int,
    val area: Area,
    val duration: Int,
    val radius: Double,
    val mobilityModelType: String, // "RandomWaypoint" or "RandomDirection"
    val tripMinSpeed: Double,
    val tripMaxSpeed: Double,
    val waitTime: Int,
    val seed: Long,
    val history: Int,
    val logFile: String,
    val modelParams: Map<String, String> = emptyMap(),
) {
    init {
        require(carCount >= 1) { "carCount must be >= 1, was $carCount" }
        require(area.width >= 1 && area.height >= 1) {
            "area must be at least 1 x 1, was ${area.width} x ${area.height}"
        }
        require(duration >= 1) { "duration must be >= 1, was $duration" }
        require(radius.isFinite() && radius >= 0.0 && radius == floor(radius)) {
            "radius must be a non-negative whole number of metres, was $radius"
        }
        require(
            tripMinSpeed.isFinite() && tripMaxSpeed.isFinite() &&
                tripMinSpeed >= 0.0 && tripMaxSpeed >= tripMinSpeed,
        ) {
            "speed bounds must satisfy 0 <= tripMinSpeed <= tripMaxSpeed, " +
                "were $tripMinSpeed and $tripMaxSpeed"
        }
        require(waitTime >= 0) { "waitTime must be >= 0, was $waitTime" }
        require(history <= 0 || history <= duration) {
            "history ($history) must be <= 0 or <= duration ($duration)"
        }
    }
}
