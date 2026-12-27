#!/usr/bin/env python3
"""A deliberately faulty second engine, for the negative checks of the harness.

    faulty_engine.py --fault {series,swap,exit} -- <engine command...>

Runs the given engine — in the tests, the Rattle binary `kcorebin` — and then applies exactly one
fault, so that `run.py --rattle` has something it must detect:

    series   one digit of the first data row's `covered_cells` in `<out>.series.csv` is increased
             by one (`covered_cells' = covered_cells + 1`)
    swap     the bytes of `<out>.series.csv` and `<out>.summary.csv` are exchanged
    exit     the exit code is replaced: 0 becomes 2, any non-zero code becomes 0; stderr and the
             output files are left as the engine wrote them

It is a test fixture only: it is never connected as the real engine and nothing it produces is
used for a thesis number. The real engine's command line is passed after `--` and receives the
same `{name}` placeholders of `run.py` through the template of the test.
"""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

FAULTS = ("series", "swap", "exit")


def out_prefix(args: list):
    """The value of `--out` in an engine command line, or None."""
    for index, arg in enumerate(args):
        if arg == "--out" and index + 1 < len(args):
            return args[index + 1]
    return None


def fault_series(prefix: str) -> None:
    """Increase the `covered_cells` of the first data row of the series file by one."""
    path = Path(prefix + ".series.csv")
    lines = path.read_text(encoding="ascii").splitlines()
    for index, line in enumerate(lines):
        fields = line.split(",")
        if len(fields) == 3 and fields[0].isdigit():
            fields[1] = str(int(fields[1]) + 1)
            lines[index] = ",".join(fields)
            break
    path.write_text("\n".join(lines) + "\n", encoding="ascii")


def fault_swap(prefix: str) -> None:
    """Exchange the bytes of the two output files."""
    series = Path(prefix + ".series.csv")
    summary = Path(prefix + ".summary.csv")
    s, m = series.read_bytes(), summary.read_bytes()
    series.write_bytes(m)
    summary.write_bytes(s)


def main(argv: list) -> int:
    if "--fault" not in argv or "--" not in argv:
        sys.stderr.write(__doc__)
        return 64
    fault = argv[argv.index("--fault") + 1]
    if fault not in FAULTS:
        sys.stderr.write("faulty_engine: unknown fault %s\n" % fault)
        return 64
    command = argv[argv.index("--") + 1:]
    proc = subprocess.run(command, capture_output=True, text=True)
    prefix = out_prefix(command)
    if prefix is not None and proc.returncode == 0 and fault == "series":
        fault_series(prefix)
    if prefix is not None and proc.returncode == 0 and fault == "swap":
        fault_swap(prefix)
    code = proc.returncode
    if fault == "exit":
        code = 2 if code == 0 else 0
    sys.stderr.write(proc.stderr)
    return code


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
