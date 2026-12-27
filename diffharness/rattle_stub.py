#!/usr/bin/env python3
"""A stand-in for the Rattle core, for testing `run.py --rattle` before the twin exists.

This stub accepts the core's command
line (`engine.md` §2.1: `--trace --area --range --radius-m --history --max-cells --out`) and
**forwards it to the Kotlin core** (`io.github.maxamiri.CoreKt`), returning its exit code and
its stderr. It is a plumbing stub: it proves that the `--rattle` path of the harness runs, that
the second set of output files is produced independently, and that the comparison of two engines
works — it is NOT a second implementation and makes no claim of its own. It is never used for
the thesis.

    rattle_stub.py [core options...]      same flags as `core`
    rattle_stub.py --stub-flip            add one to every covered_cells (to show that a
                                          difference is detected); requires the run to succeed
"""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

HARNESS = Path(__file__).resolve().parent
sys.path.insert(0, str(HARNESS))
import harness_common as hc  # noqa: E402


def main(argv) -> int:
    flip = "--stub-flip" in argv
    args = [arg for arg in argv if arg != "--stub-flip"]
    java = [hc.java_bin(), "-cp", hc.kotlin_classpath(), hc.KOTLIN_MAIN] + args
    proc = subprocess.run(java, capture_output=True, text=True)
    if proc.returncode != 0:
        sys.stderr.write(proc.stderr)
        return proc.returncode
    if flip:
        out = None
        for index, arg in enumerate(args):
            if arg == "--out":
                out = args[index + 1]
        if out:
            series = Path(out + ".series.csv")
            lines = series.read_text(encoding="ascii").splitlines()
            flipped = []
            for line in lines:
                fields = line.split(",")
                if len(fields) == 3 and fields[0].isdigit():
                    flipped.append("%s,%d,%s" % (fields[0], int(fields[1]) + 1, fields[2]))
                else:
                    flipped.append(line)
            series.write_text("\n".join(flipped) + "\n", encoding="ascii")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
