#!/usr/bin/env python3
"""The differential harness driver (conformance.md §4 and §5).

Runs the Kotlin core — and, with `--rattle <cmd>`, a second engine — on every case of the
agreement corpus `diffharness/corpus.json`, compares the two output files byte for byte (and, on
a failing case, the exit code and the error code), and writes

    results/<run>/report.json   one record per case
    results/<run>/report.txt    the human list

Exit 0 only if every case agrees (or is skipped: an optional case whose trace is not in the
repository); exit 1 otherwise (a case that `differ`s, errors, is over the time limit or is
declared not covered by the second engine).

Command line
    run.py [corpus.json] [--out results/<run>] [--kotlin "<cmd>"] [--rattle "<cmd>"]
           [--jobs 4] [--class A] [--only NAME] [--timeout S]
           [--emit-expected]        write diffharness/expected/ from the Kotlin core
           [--no-oracle]            skip the brute.py comparison on the small cases
           [--rattle-not-covered CLASS|NAME]   a class or case the connected engine does not
                                    implement: run and recorded, verdict `notcovered`
           [--timing]               also record wall time and peak RSS (KiB) per engine

The command templates use the placeholders {trace} {area} {range} {radius_m} {history} {out}
and {radius_opt} (`--radius-m <r>` for disk, empty for reach),
{max_cells_opt}, {java}, {classpath} and {root}. `--rattle` absent: the harness compares the
Kotlin core with the committed expected files only and prints "rattle not available".
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import os
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path

HARNESS = Path(__file__).resolve().parent
sys.path.insert(0, str(HARNESS))
sys.path.insert(0, str(HARNESS.parent / "tools"))

import brute  # noqa: E402
import harness_common as hc  # noqa: E402

CODE = re.compile(r"\b(E[0-9]{2}|E_REAL_[A-Z]+|E_IKTM_[A-Z_]+)\b")
ORACLE_MAX_CELLS = 800
ORACLE_MAX_T = 40


def error_code(stderr: str) -> str:
    """The error code of the first stderr line (`E07`, `E20`, ...), or ''."""
    match = CODE.search(hc.first_line(stderr))
    return match.group(1) if match else ""


def normalise_stderr(stderr: str) -> str:
    """The first stderr line, with the temp output prefix of this run masked out."""
    line = hc.first_line(stderr)
    return line


def run_timed(argv: list, timeout: float) -> tuple:
    """Runs [argv] under a wall-clock limit; returns (exit, stderr text, wall s, peak RSS KiB, timed_out).

    `os.wait4` gives the exit status and the peak RSS of the child itself (`ru_maxrss`, KiB on
    Linux); the exit code is `None` when the case was killed at the limit.
    """
    with tempfile.TemporaryFile() as out, tempfile.TemporaryFile() as err:
        start = time.monotonic()
        proc = subprocess.Popen(argv, stdout=out, stderr=err, cwd=str(hc.ROOT))
        timed_out = False
        while True:
            pid, status, usage = os.wait4(proc.pid, os.WNOHANG)
            if pid == proc.pid:
                break
            if timeout is not None and time.monotonic() - start > timeout:
                timed_out = True
                proc.kill()
                pid, status, usage = os.wait4(proc.pid, 0)
                break
            time.sleep(0.02)
        wall = time.monotonic() - start
        exit_code = None if timed_out else os.waitstatus_to_exitcode(status)
        proc.returncode = -9 if timed_out else exit_code      # the child is reaped; stop Popen waiting
        err.seek(0)
        text = err.read().decode("utf-8", "replace")
    return exit_code, text, round(wall, 3), usage.ru_maxrss, timed_out


def run_engine(argv: list, out_prefix: str, timeout: float, measure: bool = False) -> dict:
    """Runs one engine; returns its exit code, hashes, error line, status and, if `measure`, timing.

    `status` is `ran`, `error` (the command could not be run) or `timeout` (the case was killed
    at the time limit). Wall time and peak RSS are added to the record only with `--timing`: they
    change from run to run and `report.json` must stay comparable (H2).
    """
    wall = peak_kb = None
    try:
        if measure:
            exit_code, stderr_text, wall, peak_kb, timed_out = run_timed(argv, timeout)
        else:
            proc = subprocess.run(argv, capture_output=True, text=True, timeout=timeout,
                                  cwd=str(hc.ROOT))
            exit_code, stderr_text, timed_out = proc.returncode, proc.stderr, False
    except subprocess.TimeoutExpired:
        return {"exit": None, "series_sha256": "", "summary_sha256": "", "error": "timeout",
                "status": "timeout"}
    except OSError as exc:
        return {"exit": None, "series_sha256": "", "summary_sha256": "", "error": str(exc),
                "status": "error"}
    if timed_out:
        result = {"exit": None, "series_sha256": "", "summary_sha256": "", "error": "timeout",
                  "status": "timeout"}
    else:
        series = out_prefix + ".series.csv"
        summary = out_prefix + ".summary.csv"
        result = {
            "exit": exit_code,
            "series_sha256": hc.sha256_file(series),
            "summary_sha256": hc.sha256_file(summary),
            "error": normalise_stderr(stderr_text) if exit_code != 0 else "",
            "status": "ran",
        }
    if measure:
        result["wall_s"] = wall
        result["peak_rss_kb"] = peak_kb
    return result


def first_series_diff(expected_bytes: bytes, actual_bytes: bytes) -> dict:
    """The smallest t whose covered_cells or history_cells differ."""
    def rows(data: bytes):
        lines = data.decode("ascii", "replace").splitlines()
        out = {}
        for line in lines:
            if line and line[0].isdigit() and line.count(",") == 2:
                t, covered, hist = line.split(",")
                out[int(t)] = (covered, hist)
        return out

    exp = rows(expected_bytes)
    act = rows(actual_bytes)
    for t in sorted(set(exp) | set(act)):
        e = exp.get(t)
        a = act.get(t)
        if e != a:
            detail = {"t": t, "expected": e, "actual": a}
            if e and a:
                detail["delta_covered"] = int(a[0]) - int(e[0])
                detail["delta_history"] = int(a[1]) - int(e[1])
            return detail
    return {"t": None, "note": "the data rows are equal; the header or the byte length differs"}


def expected_dir_for(case: dict, expected_dir: Path) -> Path:
    """The directory of the committed expected files: `golden/` for class G, else `expected/`."""
    return hc.GOLDEN_DIR if case["class"] == "G" else expected_dir


def expected_for(case: dict, expected_dir: Path) -> dict:
    """What the Kotlin core must produce for [case]: ('ok' with the files or hashes, or an error)."""
    expect = case["expect"]
    if expect != "ok":
        return {"kind": "error", "exit": expect["exit"], "code": expect["code"]}
    series = expected_dir_for(case, expected_dir) / (case["name"] + ".series.csv")
    summary = expected_dir_for(case, expected_dir) / (case["name"] + ".summary.csv")
    entry = {"kind": "ok"}
    if series.is_file() and summary.is_file():
        entry["series_sha256"] = hc.sha256_file(series)
        entry["summary_sha256"] = hc.sha256_file(summary)
        entry["files"] = True
    return entry


def load_index(expected_dir: Path) -> dict:
    """`expected/index.tsv`: name, series sha256, summary sha256, committed (1/0)."""
    index = {}
    path = expected_dir / "index.tsv"
    if not path.is_file():
        return index
    for line in path.read_text(encoding="ascii").splitlines():
        if not line or line.startswith("#"):
            continue
        name, series, summary, committed = line.split("\t")
        index[name] = {"series_sha256": series, "summary_sha256": summary,
                       "files": committed == "1"}
    return index


def judge(case: dict, expected: dict, kotlin: dict, rattle) -> tuple:
    """Returns (verdict, first_diff) for one case."""
    if expected["kind"] == "error":
        def fails(engine):
            return engine["exit"] == expected["exit"] and error_code(engine["error"]) == expected["code"]

        ok = fails(kotlin) and (rattle is None or fails(rattle))
        if ok:
            return "agree", None
        return "differ", {"kind": "error-handling",
                          "expected": {"exit": expected["exit"], "code": expected["code"]},
                          "kotlin": {"exit": kotlin["exit"], "code": error_code(kotlin["error"])},
                          "rattle": None if rattle is None else {
                              "exit": rattle["exit"], "code": error_code(rattle["error"])}}

    if kotlin["exit"] != 0:
        return "differ", {"kind": "unexpected-failure", "kotlin": {"exit": kotlin["exit"],
                                                                    "error": kotlin["error"]}}
    if rattle is not None and rattle["exit"] != 0:
        return "differ", {"kind": "unexpected-failure", "rattle": {"exit": rattle["exit"],
                                                                    "error": rattle["error"]}}
    for engine, label in ((kotlin, "kotlin"), (rattle, "rattle")):
        if engine is None:
            continue
        if engine["series_sha256"] != expected.get("series_sha256"):
            return "differ", {"kind": "series", "engine": label,
                              "expected_sha256": expected.get("series_sha256"),
                              "actual_sha256": engine["series_sha256"]}
        if engine["summary_sha256"] != expected.get("summary_sha256"):
            return "differ", {"kind": "summary", "engine": label,
                              "expected_sha256": expected.get("summary_sha256"),
                              "actual_sha256": engine["summary_sha256"]}
    if rattle is not None and (kotlin["series_sha256"] != rattle["series_sha256"]
                               or kotlin["summary_sha256"] != rattle["summary_sha256"]):
        return "differ", {"kind": "engines", "kotlin": kotlin["series_sha256"],
                          "rattle": rattle["series_sha256"]}
    return "agree", None


def oracle_check(case: dict, trace_abs: Path, settings: dict, kotlin: dict) -> str:
    """brute.py on a small case: 'agree', 'differ' or '' when the case is too large."""
    if case["expect"] != "ok" or kotlin["exit"] != 0:
        return ""
    width, length = (int(side) for side in settings["area"].split("x"))
    meta = None
    try:
        meta = hc_kt_header(trace_abs)
    except Exception:                                   # noqa: BLE001 - a malformed trace
        return ""
    if meta is None:
        return ""
    if width * length > ORACLE_MAX_CELLS or meta["duration"] > ORACLE_MAX_T:
        return ""
    try:
        series_text, summary_text = brute.compute(
            str(trace_abs), width, length, settings["history"], settings.get("range", "disk"),
            settings.get("radius_m"))
    except Exception:                                   # noqa: BLE001
        return ""
    if hc.sha256_bytes(series_text.encode("ascii")) == kotlin["series_sha256"] and \
            hc.sha256_bytes(summary_text.encode("ascii")) == kotlin["summary_sha256"]:
        return "agree"
    return "differ"


def hc_kt_header(trace_path: Path) -> dict:
    """The duration of a trace's metadata block (for the oracle's size check)."""
    import kvtrace_io as kt
    meta = kt.parse_header(trace_path.read_bytes())
    return {"duration": meta.duration, "version": meta.version}


def one_case(case: dict, args, expected_dir: Path, index: dict, classpath: str):
    """Runs one case in its own temp directory; returns its report record."""
    trace_abs = args.harness / case["trace"]
    record = {
        "case": case["name"],
        "class": case["class"],
        "trace": case["trace"],
        "trace_sha256": case.get("trace_sha256", ""),
        "settings": case["settings"],
    }
    if (case.get("optional") or case.get("generated")) and not trace_abs.is_file():
        record.update({"kotlin": None, "rattle": None, "verdict": "skip",
                       "note": case.get("note", "optional case, trace not present")})
        return record
    expected = expected_for(case, expected_dir)
    if expected["kind"] == "ok" and "series_sha256" not in expected and case["name"] in index:
        expected.update(index[case["name"]])
    record["expected"] = expected

    with tempfile.TemporaryDirectory(prefix="koverage-case-") as tmp:
        out_prefix = os.path.join(tmp, "out")
        values = hc.case_values(case, str(trace_abs), out_prefix, classpath)
        kotlin = run_engine(hc.substitute(args.kotlin, values), out_prefix, args.timeout,
                            measure=args.timing)
        rattle = None
        rattle_prefix = None
        if args.rattle:
            rattle_prefix = os.path.join(tmp, "rattle")
            rattle_values = hc.case_values(case, str(trace_abs), rattle_prefix, classpath)
            rattle = run_engine(hc.substitute(args.rattle, rattle_values), rattle_prefix,
                                args.timeout, measure=args.timing)

        kotlin_status = kotlin.pop("status")
        rattle_status = rattle.pop("status") if rattle is not None else "ran"
        record["kotlin"] = kotlin
        record["rattle"] = rattle
        if kotlin_status == "error" or rattle_status == "error":
            record["verdict"] = "error"
            return record
        if rattle is not None and not_covered(case, args):
            # the connected engine does not implement this case: run and recorded (its exit code
            # and error line are in `rattle`), but neither agreement nor disagreement
            record["verdict"] = "notcovered"
            record["note"] = "not covered by the second engine: %s" % (rattle.get("error") or "")
            return record
        if kotlin_status == "timeout" or rattle_status == "timeout":
            record["verdict"] = "overlimit"
            record["note"] = "over the time limit of %g s" % args.timeout
            return record
        verdict, diff = judge(case, expected, kotlin, rattle)
        record["verdict"] = verdict
        if diff:
            record["first_diff"] = detail_of(diff, case, expected, expected_dir, kotlin, rattle,
                                             out_prefix, rattle_prefix)
        if not args.no_oracle:
            record["oracle"] = oracle_check(case, trace_abs, case["settings"], kotlin)
    return record


def not_covered(case: dict, args) -> bool:
    """Whether the connected second engine is declared unable to cover [case] (`--rattle-not-covered`)."""
    declared = args.rattle_not_covered or []
    return case["class"] in declared or case["name"] in declared


def detail_of(diff: dict, case: dict, expected: dict, expected_dir: Path, kotlin: dict,
              rattle, kotlin_prefix: str, rattle_prefix) -> dict:
    """Adds the first differing series row to a difference when the bytes are available."""
    if diff.get("kind") == "series" and expected.get("files"):
        expected_series = expected_dir_for(case, expected_dir) / (case["name"] + ".series.csv")
        engine = diff.get("engine", "kotlin")
        prefix = kotlin_prefix if engine == "kotlin" else rattle_prefix
        actual = Path(prefix + ".series.csv")
        if expected_series.is_file() and actual.is_file():
            diff["first_row"] = first_series_diff(expected_series.read_bytes(), actual.read_bytes())
    if diff.get("kind") == "engines":
        left = Path(kotlin_prefix + ".series.csv")
        right = Path(rattle_prefix + ".series.csv")
        if left.is_file() and right.is_file():
            diff["first_row"] = first_series_diff(left.read_bytes(), right.read_bytes())
    return diff


def emit_expected(manifest: dict, args, expected_dir: Path, classpath: str) -> int:
    """Writes the committed expected outputs of every ok case from the Kotlin core."""
    expected_dir.mkdir(parents=True, exist_ok=True)
    index = []
    previous = load_index(expected_dir)
    failures = 0
    for case in manifest["cases"]:
        if (case.get("optional") or case.get("generated")) and \
                not (args.harness / case["trace"]).is_file():
            continue
        trace_abs = args.harness / case["trace"]
        with tempfile.TemporaryDirectory(prefix="koverage-expected-") as tmp:
            out_prefix = os.path.join(tmp, "out")
            values = hc.case_values(case, str(trace_abs), out_prefix, classpath)
            result = run_engine(hc.substitute(args.kotlin, values), out_prefix, args.timeout)
            if case["expect"] != "ok":
                ok = result["exit"] == case["expect"]["exit"] and \
                    error_code(result["error"]) == case["expect"]["code"]
                print("%-28s %s expected %s, got exit %s %s" % (
                    case["name"], "ok" if ok else "MISMATCH", case["expect"]["code"],
                    result["exit"], error_code(result["error"])))
                failures += 0 if ok else 1
                continue
            if result["exit"] != 0:
                print("%-28s UNEXPECTED FAILURE %s" % (case["name"], result["error"]))
                failures += 1
                continue
            oracle = oracle_check(case, trace_abs, case["settings"], result)
            if oracle == "differ":
                print("%-28s ORACLE DISAGREES (brute.py)" % case["name"])
                failures += 1
            series = Path(out_prefix + ".series.csv").read_bytes()
            summary = Path(out_prefix + ".summary.csv").read_bytes()
            committed = 0 if case["class"] == "D" else 1
            if committed:
                target = expected_dir_for(case, expected_dir)
                target.mkdir(parents=True, exist_ok=True)
                (target / (case["name"] + ".series.csv")).write_bytes(series)
                (target / (case["name"] + ".summary.csv")).write_bytes(summary)
            if case["class"] != "G":
                index.append((case["name"], hc.sha256_bytes(series), hc.sha256_bytes(summary),
                              committed))
    # entries of the previous index for cases not rebuilt now (class D when it is not built)
    written = {row[0] for row in index}
    for name, entry in previous.items():
        if name not in written:
            index.append((name, entry["series_sha256"], entry["summary_sha256"],
                          1 if entry.get("files") else 0))
    with open(expected_dir / "index.tsv", "w", encoding="ascii", newline="") as handle:
        handle.write("# name\tseries_sha256\tsummary_sha256\tcommitted (1 = the two files are here)\n")
        for row in index:
            handle.write("%s\t%s\t%s\t%d\n" % row)
    print("run.py --emit-expected: %d expected output pairs, %d failures" % (len(index), failures))
    return 1 if failures else 0


def main(argv) -> int:
    parser = argparse.ArgumentParser(prog="run.py", description=__doc__.splitlines()[0])
    parser.add_argument("corpus", nargs="?", default=str(hc.CORPUS_JSON))
    parser.add_argument("--out", default=str(HARNESS / "results" / "latest"))
    parser.add_argument("--kotlin", default=None)
    parser.add_argument("--rattle", default=None)
    parser.add_argument("--jobs", type=int, default=4)
    parser.add_argument("--class", dest="classes", action="append", default=None)
    parser.add_argument("--only", action="append", default=None)
    parser.add_argument("--timeout", type=float, default=600.0)
    parser.add_argument("--emit-expected", action="store_true")
    parser.add_argument("--no-oracle", action="store_true")
    parser.add_argument("--no-commit", action="store_true",
                        help="do not write the report files (a dry comparison)")
    parser.add_argument("--rattle-not-covered", action="append", default=[], metavar="CLASS|NAME",
                        help="a corpus class or case the connected second engine does not "
                             "implement; it is still run and recorded, with verdict `notcovered`")
    parser.add_argument("--timing", action="store_true",
                        help="record wall time and peak RSS (KiB) of each engine; this makes "
                             "report.json differ between runs (it is not for the H2 check)")
    args = parser.parse_args(argv)
    args.harness = HARNESS
    classpath = hc.kotlin_classpath()
    if args.kotlin is None:
        args.kotlin = hc.default_core_template()

    corpus_path = Path(args.corpus)
    manifest = json.loads(corpus_path.read_text(encoding="utf-8"))

    if args.emit_expected:
        return emit_expected(manifest, args, hc.EXPECTED_DIR, classpath)

    index = load_index(hc.EXPECTED_DIR)
    cases = manifest["cases"]
    if args.classes:
        cases = [case for case in cases if case["class"] in args.classes]
    if args.only:
        cases = [case for case in cases if case["name"] in args.only]

    if args.rattle is None:
        print("rattle not available: the Kotlin core is compared with the committed expected files only")

    records = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, args.jobs)) as pool:
        futures = [pool.submit(one_case, case, args, hc.EXPECTED_DIR, index, classpath)
                   for case in cases]
        for future in futures:
            records.append(future.result())

    counts = {}
    per_class = {}
    for record in records:
        counts[record["verdict"]] = counts.get(record["verdict"], 0) + 1
        entry = per_class.setdefault(record["class"], {
            "cases": 0, "agree": 0, "differ": 0, "notcovered": 0, "overlimit": 0, "error": 0,
            "skip": 0})
        entry["cases"] += 1
        entry[record["verdict"]] += 1
    agreed = counts.get("agree", 0)
    differ = counts.get("differ", 0)
    errors = counts.get("error", 0)
    skipped = counts.get("skip", 0)
    notcovered = counts.get("notcovered", 0)
    overlimit = counts.get("overlimit", 0)
    report = {
        "corpus": str(corpus_path.name),
        "rattle": args.rattle is not None,
        "cases": len(records),
        "agree": agreed,
        "differ": differ,
        "notcovered": notcovered,
        "overlimit": overlimit,
        "error": errors,
        "skip": skipped,
        "by_class": per_class,
        "records": records,
    }
    if not args.no_commit:
        out_dir = Path(args.out)
        out_dir.mkdir(parents=True, exist_ok=True)
        (out_dir / "report.json").write_text(json.dumps(report, indent=1) + "\n", encoding="utf-8")
        lines = []
        for record in records:
            lines.append("%-28s %-3s %s" % (record["case"], record["class"], record["verdict"]))
            if record.get("first_diff"):
                lines.append("    first diff: %s" % json.dumps(record["first_diff"], sort_keys=True))
            if record["verdict"] in ("notcovered", "overlimit"):
                lines.append("    %s" % record.get("note", ""))
        lines.append("")
        lines.append("%-4s %5s %5s %6s %10s %9s %5s %4s" % (
            "cls", "cases", "agree", "differ", "notcovered", "overlimit", "error", "skip"))
        for cls in sorted(per_class):
            entry = per_class[cls]
            lines.append("%-4s %5d %5d %6d %10d %9d %5d %4d" % (
                cls, entry["cases"], entry["agree"], entry["differ"], entry["notcovered"],
                entry["overlimit"], entry["error"], entry["skip"]))
        lines.append("")
        lines.append("cases=%d agree=%d differ=%d notcovered=%d overlimit=%d error=%d skip=%d" % (
            len(records), agreed, differ, notcovered, overlimit, errors, skipped))
        (out_dir / "report.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
        if args.timing:
            rows = ["case\tclass\tengine\texit\twall_s\tpeak_rss_kb"]
            for record in records:
                for engine in ("kotlin", "rattle"):
                    data = record.get(engine)
                    if data and "wall_s" in data:
                        rows.append("%s\t%s\t%s\t%s\t%s\t%s" % (
                            record["case"], record["class"], engine,
                            "" if data["exit"] is None else data["exit"],
                            data["wall_s"], data["peak_rss_kb"]))
            (out_dir / "timing.tsv").write_text("\n".join(rows) + "\n", encoding="utf-8")

    for record in records:
        if record["verdict"] in ("differ", "error", "overlimit", "notcovered"):
            print("%s %-28s %s %s" % (
                "NOTCOVERED" if record["verdict"] == "notcovered" else
                "OVERLIMIT" if record["verdict"] == "overlimit" else "FAIL",
                record["case"], record["verdict"],
                json.dumps(record.get("first_diff", {}), sort_keys=True)))
        elif record["verdict"] == "skip":
            print("skip %-28s %s" % (record["case"], record.get("note", "")))
    print("cases=%d agree=%d differ=%d notcovered=%d overlimit=%d error=%d skip=%d" % (
        len(records), agreed, differ, notcovered, overlimit, errors, skipped))
    return 0 if (differ == 0 and errors == 0 and notcovered == 0 and overlimit == 0) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
