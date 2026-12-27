// Copyright (c) 2025 Max Amiri
// Licensed under the MIT License. See LICENSE file in the project root for full license information.

// The file is named Version.kt, not KoverageVersion.kt as ktlint's `filename` rule wants.
@file:Suppress("ktlint:standard:filename")

package io.github.maxamiri

/**
 * Version constants of the Koverage code and of the results files it writes.
 *
 * `CODE_VERSION` is the simulator version. `RESULTS_FORMAT` is the layout version of the results
 * files (a header comment, named columns and a separate per-run file).
 */
object KoverageVersion {
    const val CODE_VERSION = "1.0.0"
    const val RESULTS_FORMAT = "v2"
}
