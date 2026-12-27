#!/usr/bin/env python3
"""Expected output files of small cases from `brute.py`, the definition-level oracle.

The expected files of the agreement corpus are the Kotlin core's output (`run.py --emit-expected`),
with `brute.py` as the independent check on every small case. For the cases of
the case `B-radius-gt-min-wl` and the 50 uniform random traces of class R
the expected files are **taken from `brute.py` itself**, not from the core under test: the oracle
walks every cell of the grid and every device and computes the covered sets and the summary
integers by set operations (engine.md DEF-4…DEF-8), so the expected value does not come from the
implementation it is used to check.

Use
    python3 diffharness/emit_expected.py --class R --name B-radius-gt-min-wl
    python3 diffharness/emit_expected.py --class R --dry-run          # compare only

An existing expected file is never changed: if the oracle's bytes differ from the file on disk
the command fails (exit 1) and says which case. `expected/index.tsv` is rewritten in manifest
order with the new pairs; the entries of the other cases are kept as they are.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

HARNESS = Path(__file__).resolve().parent
sys.path.insert(0, str(HARNESS))
sys.path.insert(0, str(HARNESS.parent / "tools"))

import brute  # noqa: E402
import harness_common as hc  # noqa: E402
import kvtrace_io as kt  # noqa: E402

ORACLE_MAX_CELLS = 800      # brute.py is used for W·L <= 800 and T <= 40
ORACLE_MAX_T = 40


def index_rows(path: Path):
    """The rows of `expected/index.tsv`: name -> (series sha, summary sha, committed)."""
    rows = {}
    for line in path.read_text(encoding="ascii").splitlines():
        if not line or line.startswith("#"):
            continue
        name, series, summary, committed = line.split("\t")
        rows[name] = (series, summary, committed)
    return rows


def write_index(path: Path, manifest: dict, rows: dict) -> None:
    """Rewrites `expected/index.tsv` in manifest order (the order `run.py` writes it)."""
    ordered = []
    seen = set()
    for case in manifest["cases"]:
        name = case["name"]
        if name in rows and name not in seen:
            ordered.append((name,) + rows[name])
            seen.add(name)
    for name in sorted(set(rows) - seen):        # an entry whose case left the manifest
        ordered.append((name,) + rows[name])
    with open(path, "w", encoding="ascii", newline="") as handle:
        handle.write("# name\tseries_sha256\tsummary_sha256\tcommitted (1 = the two files are here)\n")
        for row in ordered:
            handle.write("%s\t%s\t%s\t%s\n" % row)


def main(argv) -> int:
    parser = argparse.ArgumentParser(prog="emit_expected.py", description=__doc__.splitlines()[0])
    parser.add_argument("--class", dest="classes", action="append", default=[],
                        help="a corpus class whose ok cases get expected files from brute.py")
    parser.add_argument("--name", dest="names", action="append", default=[],
                        help="a corpus case that gets expected files from brute.py")
    parser.add_argument("--dry-run", action="store_true", help="compare only, write nothing")
    args = parser.parse_args(argv)
    if not args.classes and not args.names:
        parser.error("give --class and/or --name")

    manifest = json.loads(hc.CORPUS_JSON.read_text(encoding="utf-8"))
    selected = [case for case in manifest["cases"]
                if case["class"] in args.classes or case["name"] in args.names]
    if not selected:
        print("emit_expected: no case selected")
        return 1

    rows = index_rows(hc.EXPECTED_DIR / "index.tsv")
    failures = 0
    changed = 0
    for case in selected:
        if case["expect"] != "ok":
            print("%-28s SKIP (a refusal case: no expected files)" % case["name"])
            continue
        settings = case["settings"]
        width, length = (int(side) for side in settings["area"].split("x"))
        trace = HARNESS / case["trace"]
        duration = kt.parse_header(trace.read_bytes()).duration
        if width * length > ORACLE_MAX_CELLS or duration > ORACLE_MAX_T:
            print("%-28s SKIP (larger than the oracle's limits: W·L=%d T=%d)" % (
                case["name"], width * length, duration))
            failures += 1
            continue
        series, summary = brute.compute(str(trace), width, length, settings["history"],
                                        settings.get("range", "disk"), settings.get("radius_m"))
        series_bytes = series.encode("ascii")
        summary_bytes = summary.encode("ascii")
        target_series = hc.EXPECTED_DIR / (case["name"] + ".series.csv")
        target_summary = hc.EXPECTED_DIR / (case["name"] + ".summary.csv")
        conflict = False
        for target, data in ((target_series, series_bytes), (target_summary, summary_bytes)):
            if target.is_file() and target.read_bytes() != data:
                print("%-28s FAIL: %s exists with other bytes (never overwritten)" % (
                    case["name"], target.name))
                failures += 1
                conflict = True
        if conflict:
            continue
        entry = (hc.sha256_bytes(series_bytes), hc.sha256_bytes(summary_bytes), "1")
        if rows.get(case["name"]) != entry:
            changed += 1
        if args.dry_run:
            state = "same" if rows.get(case["name"]) == entry else "would change"
            print("%-28s %s %s / %s" % (case["name"], state, entry[0][:16], entry[1][:16]))
            continue
        hc.EXPECTED_DIR.mkdir(parents=True, exist_ok=True)
        target_series.write_bytes(series_bytes)
        target_summary.write_bytes(summary_bytes)
        rows[case["name"]] = entry
        print("%-28s written %s / %s" % (case["name"], entry[0][:16], entry[1][:16]))
    if failures:
        print("emit_expected: %d failure(s); index.tsv not written" % failures)
        return 1
    if not args.dry_run:
        write_index(hc.EXPECTED_DIR / "index.tsv", manifest, rows)
        print("emit_expected: %d case(s) selected, %d index entry(ies) changed" % (
            len(selected), changed))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
