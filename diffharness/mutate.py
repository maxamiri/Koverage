#!/usr/bin/env python3
"""The mutation check of the harness (H3, TC-62; conformance.md §5).

A deliberately mutated copy of the Kotlin core is built **in a temporary directory and never
committed**: a copy of `RangeModel.kt` with `<` for `≤` in `DiskRange.covers` (the predicate
`(i−ax)² + (j−ay)² ≤ r²` of DEF-3). The file is compiled with the Kotlin compiler of the
Gradle cache against the built main classes, and the mutant's classes are put **first** on the
classpath, so `io.github.maxamiri.CoreKt` runs the mutated `DiskRange` and the unchanged rest.

The script then

1. runs `run.py` over the corpus class B with the mutant as `--kotlin` and the real Kotlin core
   as `--rattle`: the harness must report differences and exit 1;
2. takes the first failing case in corpus order, reports the first differing row (t, both
   values, the difference) and runs `shrink.py` on it;
3. writes the reduced trace, its settings and the diff into `diffharness/repro/<slug>/`.

The classification of the disagreement is written by hand into the README of
that directory: the mutant is case (b) — one implementation differs from the definition, and
the unmutated core and `brute.py` are the witnesses.

    mutate.py [--class B] [--slug mutant-disk-covers-lt] [--out diffharness/results/mutation]
"""

from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

HARNESS = Path(__file__).resolve().parent
ROOT = HARNESS.parent
sys.path.insert(0, str(HARNESS))
import harness_common as hc  # noqa: E402

MUTATION = ("dx * dx + dy * dy <= r * r", "dx * dx + dy * dy < r * r")


def compiler_classpath() -> str:
    """The jars the embeddable Kotlin compiler needs (Gradle cache of this image)."""
    parts = [
        hc.find_jar("kotlin-compiler-embeddable-2.1.20.jar"),
        hc.find_jar("kotlin-stdlib-2.1.20.jar"),
        hc.find_jar("kotlinx-coroutines-core-jvm-1.9.0.jar"),
        hc.find_jar("kotlin-script-runtime-2.1.20.jar"),
        hc.find_jar("trove4j-1.0.20200330.jar"),
        hc.find_jar("annotations-13.0.jar"),
    ]
    missing = [part for part in parts if not part]
    if missing:
        raise SystemExit("mutate.py: jars of the Kotlin compiler not found in the Gradle cache")
    return ":".join(parts)


def build_mutant(directory: Path) -> Path:
    """Compiles the mutated `RangeModel.kt` into [directory]/classes; returns that directory."""
    source = ROOT / "kotlin" / "src" / "main" / "kotlin" / "io" / "github" / "maxamiri" / "RangeModel.kt"
    text = source.read_text(encoding="utf-8")
    if text.count(MUTATION[0]) != 1:
        raise SystemExit("mutate.py: the mutation site is not unique in RangeModel.kt")
    mutated = directory / "RangeModel.kt"
    mutated.write_text(text.replace(MUTATION[0], MUTATION[1]), encoding="utf-8")
    classes = directory / "classes"
    classes.mkdir()
    stdlib = hc.find_jar("kotlin-stdlib-2.1.20.jar")
    classes_main = str(ROOT / "kotlin" / "build" / "classes" / "kotlin" / "main")
    argv = [hc.java_bin(), "-cp", compiler_classpath(),
            "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect",
            "-classpath", classes_main + ":" + stdlib, "-d", str(classes), str(mutated)]
    proc = subprocess.run(argv, capture_output=True, text=True)
    if proc.returncode != 0 or not (classes / "io" / "github" / "maxamiri" / "DiskRange.class").is_file():
        raise SystemExit("mutate.py: compiling the mutant failed:\n" + proc.stdout + proc.stderr)
    return classes


def main(argv) -> int:
    parser = argparse.ArgumentParser(prog="mutate.py", description=__doc__.splitlines()[0])
    parser.add_argument("--class", dest="classes", action="append", default=None)
    parser.add_argument("--slug", default="mutant-disk-covers-lt")
    parser.add_argument("--out", default=str(HARNESS / "results" / "mutation"))
    parser.add_argument("--runs", type=int, default=400)
    args = parser.parse_args(argv)
    classes = args.classes or ["B"]
    classpath = hc.kotlin_classpath()

    with tempfile.TemporaryDirectory(prefix="koverage-mutant-") as tmp:
        mutant_classes = build_mutant(Path(tmp))
        mutant_cp = str(mutant_classes) + ":" + classpath
        core_args = ("--trace {trace} --area {area} --range {range} {radius_opt}"
                     " --history {history}{max_cells_opt} --out {out}")
        mutant_template = "{java} -cp " + mutant_cp + " " + hc.KOTLIN_MAIN + " " + core_args
        real_template = ("{java} -cp " + classpath + " " + hc.KOTLIN_MAIN + " " + core_args)

        run_argv = [sys.executable, str(HARNESS / "run.py"), "--kotlin", mutant_template,
                    "--rattle", real_template, "--out", args.out, "--jobs", "4", "--no-oracle"]
        for cls_name in classes:
            run_argv += ["--class", cls_name]
        print("mutate.py: mutant built in %s" % mutant_classes)
        proc = subprocess.run(run_argv, capture_output=True, text=True)
        sys.stdout.write(proc.stdout[-4000:])
        if proc.returncode != 1:
            raise SystemExit("mutate.py: the harness did not exit 1 on the mutant (exit %d)"
                             % proc.returncode)
        report = json.loads((Path(args.out) / "report.json").read_text(encoding="utf-8"))
        failing = [record for record in report["records"] if record["verdict"] == "differ"]
        if not failing:
            raise SystemExit("mutate.py: the harness reported no difference on the mutant")
        first = failing[0]
        print("mutate.py: %d of %d cases differ; first failing case %s"
              % (len(failing), len(report["records"]), first["case"]))
        print("mutate.py: first diff %s" % json.dumps(first.get("first_diff", {}), sort_keys=True))

        repro = HARNESS / "repro" / args.slug
        if repro.exists():
            shutil.rmtree(repro)
        shrink_argv = [sys.executable, str(HARNESS / "shrink.py"), "--trace",
                       str(HARNESS / first["trace"]), "--settings",
                       json.dumps(first["settings"]), "--kotlin", mutant_template,
                       "--rattle", real_template, "--out", str(repro), "--runs", str(args.runs)]
        shrink = subprocess.run(shrink_argv, capture_output=True, text=True)
        sys.stdout.write(shrink.stdout)
        sys.stderr.write(shrink.stderr)
        if shrink.returncode != 0:
            raise SystemExit("mutate.py: shrink.py failed")
        # The mutant is kept for the operator: the mutation applied, in the repro dir.
        (repro / "mutation.txt").write_text(
            "RangeModel.kt: DiskRange.covers: `%s` replaced by `%s`\n" % MUTATION, encoding="ascii")
        print("mutate.py: repro written to %s" % repro)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
