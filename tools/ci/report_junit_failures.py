#!/usr/bin/env python3
"""Turn Gradle test results into GitHub annotations and a job summary.

Gradle writes one XML file per test class under <module>/build/test-results/<task>/. A test task that
fails to *compile* writes no XML at all, so the Gradle console log can be passed with --gradle-log to
surface Kotlin compiler errors and FAILED tasks as well.

    python3 tools/ci/report_junit_failures.py [ROOT] [--gradle-log FILE] [--highlight TEXT ...]

Always exits 0; the test step itself carries the failure.
"""
import argparse
import os
import re
import sys
import xml.etree.ElementTree as ElementTree
from collections import OrderedDict
from pathlib import Path

# GitHub keeps at most 10 error and 10 notice annotations per step.
MAX_ERRORS = 10

KOTLIN_ERROR = re.compile(r"^e: (?:file://)?(?P<path>/\S+?\.kts?):(?P<line>\d+):(?P<col>\d+) (?P<message>.+)$")
FAILED_TASK = re.compile(r"^> Task (?P<task>:\S+) FAILED$")


def escape(value, property_value=False):
    value = value.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    return value.replace(":", "%3A").replace(",", "%2C") if property_value else value


def collect(root):
    failures = []
    totals = {"tests": 0, "failures": 0, "skipped": 0}
    tasks = OrderedDict()  # "<module>/<task>" -> counts
    suites = OrderedDict()  # suite class name -> counts
    for report in sorted(root.glob("**/build/test-results/**/*.xml")):
        if "node_modules" in report.parts:
            continue
        try:
            document = ElementTree.parse(report).getroot()
        except ElementTree.ParseError:
            continue
        parts = report.relative_to(root).parts
        build = parts.index("build")
        module = "/".join(parts[:build]) or "."
        task_key = f"{module} {parts[build + 2]}" if len(parts) > build + 3 else module
        task = tasks.setdefault(task_key, {"tests": 0, "failures": 0, "skipped": 0})
        for case in document.iter("testcase"):
            suite = suites.setdefault(case.get("classname", "?"), {"tests": 0, "failures": 0, "skipped": 0})
            for bucket in (totals, task, suite):
                bucket["tests"] += 1
            if case.find("skipped") is not None:
                for bucket in (totals, task, suite):
                    bucket["skipped"] += 1
            for kind in ("failure", "error"):
                problem = case.find(kind)
                if problem is None:
                    continue
                for bucket in (totals, task, suite):
                    bucket["failures"] += 1
                message = (problem.get("message") or problem.text or kind).strip()
                failures.append({
                    "module": module,
                    "test": f"{case.get('classname', '?')}.{case.get('name', '?')}",
                    "message": message.splitlines()[0][:500] if message else kind,
                })
    return failures, totals, tasks, suites


def parse_gradle_log(path, root):
    compile_errors, failed_tasks = [], []
    try:
        lines = Path(path).read_text(encoding="utf-8", errors="replace").splitlines()
    except OSError:
        return compile_errors, failed_tasks
    for line in lines:
        line = line.rstrip()
        match = KOTLIN_ERROR.match(line)
        if match:
            file_path = Path(match["path"])
            try:
                file_path = file_path.resolve().relative_to(root)
            except ValueError:
                pass
            compile_errors.append({"file": str(file_path), "line": match["line"], "col": match["col"],
                                   "message": match["message"][:500]})
            continue
        match = FAILED_TASK.match(line)
        if match and match["task"] not in failed_tasks:
            failed_tasks.append(match["task"])
    return compile_errors, failed_tasks


def counts(bucket):
    return f"{bucket['tests']} tests, {bucket['failures']} failed, {bucket['skipped']} skipped"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("root", nargs="?", default=".")
    parser.add_argument("--gradle-log")
    parser.add_argument("--highlight", action="append", default=[],
                        help="also report the result of every test class whose name contains this text")
    args = parser.parse_args()
    root = Path(args.root).resolve()

    failures, totals, tasks, suites = collect(root)
    compile_errors, failed_tasks = parse_gradle_log(args.gradle_log, root) if args.gradle_log else ([], [])

    # Errors, root causes first: compiler errors, then failed tasks, then failing tests.
    errors = [
        f"file={escape(e['file'], True)},line={e['line']},col={e['col']},title=Kotlin compile error::{escape(e['message'])}"
        for e in compile_errors
    ]
    errors += [f"title=Gradle task failed::{escape(task)}" for task in failed_tasks]
    errors += [
        f"title={escape(f['test'], True)}::{escape(f['module'] + ': ' + f['message'])}" for f in failures
    ]
    if len(errors) > MAX_ERRORS:
        hidden = len(errors) - (MAX_ERRORS - 1)
        errors = errors[:MAX_ERRORS - 1] + [f"title=More failures::{hidden} more; see the job summary and test reports"]
    for error in errors:
        print(f"::error {error}")

    overview = [f"JUnit results: {counts(totals)}"]
    overview += [f"{name}: {counts(bucket)}" for name, bucket in tasks.items()]
    print(f"::notice title=Unit test results::{escape(chr(10).join(overview))}")
    for text in args.highlight:
        matching = [f"{name}: {counts(bucket)}" for name, bucket in suites.items() if text in name]
        body = chr(10).join(matching) if matching else "no test results found"
        print(f"::notice title=Tests matching {escape(text, True)}::{escape(body)}")
    print("\n".join(overview))

    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as out:
            out.write(f"### Unit tests: {counts(totals)}\n\n| Module / task | Result |\n|---|---|\n")
            for name, bucket in tasks.items():
                out.write(f"| {name} | {counts(bucket)} |\n")
            if compile_errors:
                out.write(f"\n### Kotlin compile errors ({len(compile_errors)})\n\n")
                for e in compile_errors:
                    out.write(f"- `{e['file']}:{e['line']}:{e['col']}` {e['message']}\n")
            if failed_tasks:
                out.write("\n### Failed Gradle tasks\n\n" + "".join(f"- `{task}`\n" for task in failed_tasks))
            if failures:
                out.write(f"\n### Failed tests ({len(failures)})\n\n| Module | Test | Message |\n|---|---|---|\n")
                for failure in failures:
                    cells = [failure[key].replace("|", "\\|") for key in ("module", "test", "message")]
                    out.write(f"| {cells[0]} | `{cells[1]}` | {cells[2]} |\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
