#!/usr/bin/env python3
"""Shared helpers of the differential harness (spec/conformance.md §4).

Paths, the Kotlin classpath of the built core, the command templates, sha256 helpers and the
placeholder expansion of a template. Python 3 standard library only.

The harness compares the outputs of two engine implementations on immutable trace bytes; it
never edits a trace and never touches `src/main`.
"""

from __future__ import annotations

import glob
import hashlib
import os
import shlex
import subprocess
import sys
from pathlib import Path

HARNESS = Path(__file__).resolve().parent
ROOT = HARNESS.parent
CORPUS_DIR = HARNESS / "corpus"
GOLDEN_DIR = HARNESS / "golden"
EXPECTED_DIR = HARNESS / "expected"
TOOLS_DIR = ROOT / "tools"
CORPUS_JSON = HARNESS / "corpus.json"
KOTLIN_MAIN = "io.github.maxamiri.CoreKt"

# The placeholders a command template may use. `{radius_opt}` is `--radius-m <r>` for the disk
# model and empty for the reach model (`kvtrace 2`); `{max_cells_opt}` is empty unless the case
# sets `max_cells`.
PLACEHOLDERS = (
    "java", "classpath", "root", "trace", "area", "range", "radius_m", "radius_opt",
    "history", "max_cells", "max_cells_opt", "out",
)


def sha256_bytes(data: bytes) -> str:
    """Lower-case hex SHA-256 of [data]."""
    return hashlib.sha256(data).hexdigest()


def sha256_file(path) -> str:
    """Lower-case hex SHA-256 of the file [path], or '' when it does not exist."""
    try:
        with open(path, "rb") as handle:
            return sha256_bytes(handle.read())
    except FileNotFoundError:
        return ""


def java_bin() -> str:
    """The `java` executable: $JAVA_HOME/bin/java when set, else `java` on PATH."""
    home = os.environ.get("JAVA_HOME")
    if home:
        candidate = Path(home) / "bin" / "java"
        if candidate.is_file():
            return str(candidate)
    return "java"


def _gradle_homes():
    homes = []
    for candidate in (os.environ.get("GRADLE_USER_HOME"), os.environ.get("HOME", "") + "/.gradle", "/gradle"):
        if candidate and candidate not in homes and Path(candidate).is_dir():
            homes.append(candidate)
    return homes


def find_jar(pattern: str) -> str:
    """The first jar matching [pattern] under the Gradle cache of this image, or ''."""
    for home in _gradle_homes():
        matches = sorted(glob.glob(os.path.join(home, "caches", "modules-2", "files-2.1", "**", pattern),
                                   recursive=True))
        if matches:
            return matches[0]
    return ""


def kotlin_classpath() -> str:
    """The classpath of the built Kotlin core: the main classes, the resources and kotlin-stdlib.

    The build output is `build/classes/kotlin/main` (Gradle 8.10.2, `./gradlew build`); the
    standard library is the `kotlin-stdlib-2.1.20.jar` of the Gradle cache (the project's Kotlin
    version, `build.gradle.kts`). `$KOVERAGE_KOTLIN_STDLIB` overrides the stdlib jar.
    """
    classes = ROOT / "kotlin" / "build" / "classes" / "kotlin" / "main"
    if not (classes / "io" / "github" / "maxamiri" / "CoreKt.class").is_file():
        raise SystemExit("diffharness: %s is not built; run `./gradlew build` first" % classes)
    parts = [str(classes)]
    resources = ROOT / "kotlin" / "build" / "resources" / "main"
    if resources.is_dir():
        parts.append(str(resources))
    stdlib = os.environ.get("KOVERAGE_KOTLIN_STDLIB") or find_jar("kotlin-stdlib-2.1.20.jar")
    if not stdlib:
        raise SystemExit("diffharness: kotlin-stdlib-2.1.20.jar not found; set KOVERAGE_KOTLIN_STDLIB")
    parts.append(stdlib)
    return ":".join(parts)


def default_core_template() -> str:
    """The command template of the Kotlin core (`Core.kt`, REQ-E-1)."""
    return ("{java} -cp {classpath} " + KOTLIN_MAIN +
            " --trace {trace} --area {area} --range {range} {radius_opt}"
            " --history {history}{max_cells_opt} --out {out}")


def substitute(template: str, values: dict) -> list:
    """Expands [template] with [values] and splits it into an argument list.

    Only the placeholders of [PLACEHOLDERS] are substituted (`str.format`); a template with
    other braces is an error, so a typo cannot silently produce a wrong command.
    """
    class _Strict(dict):
        def __missing__(self, key):
            raise SystemExit("diffharness: unknown placeholder {%s} in the command template" % key)

    text = template.format_map(_Strict(values))
    return shlex.split(text)


def case_values(case: dict, trace_abs: str, out_prefix: str, classpath: str = None) -> dict:
    """The placeholder values of one corpus [case]."""
    settings = case["settings"]
    radius = settings.get("radius_m")
    max_cells = settings.get("max_cells")
    return {
        "java": java_bin(),
        "classpath": classpath if classpath is not None else kotlin_classpath(),
        "root": str(ROOT),
        "trace": trace_abs,
        "area": settings["area"],
        "range": settings.get("range", "disk"),
        "radius_m": "" if radius is None else str(radius),
        "radius_opt": "" if radius is None else "--radius-m %d" % radius,
        "history": str(settings["history"]),
        "max_cells": "" if max_cells is None else str(max_cells),
        "max_cells_opt": "" if max_cells is None else " --max-cells %d" % max_cells,
        "out": out_prefix,
    }


def run_command(argv: list, timeout: float = None, cwd=None) -> subprocess.CompletedProcess:
    """Runs [argv] and captures its text output; no shell is involved."""
    return subprocess.run(argv, capture_output=True, text=True, timeout=timeout, cwd=cwd or str(ROOT))


def first_line(text: str) -> str:
    """The first non-empty line of [text], stripped."""
    for line in text.splitlines():
        if line.strip():
            return line.strip()
    return ""


__all__ = [
    "HARNESS", "ROOT", "CORPUS_DIR", "GOLDEN_DIR", "EXPECTED_DIR", "TOOLS_DIR", "CORPUS_JSON",
    "KOTLIN_MAIN", "PLACEHOLDERS", "sha256_bytes", "sha256_file", "java_bin", "find_jar",
    "kotlin_classpath", "default_core_template", "substitute", "case_values", "run_command",
    "first_line",
]
