#!/usr/bin/env python3
"""Turn failed JUnit XML results into GitHub annotations and a job summary.

Gradle writes one XML file per test class under <module>/build/test-results/<task>/.
Run from the repository root after a failed test step:
    python3 tools/ci/report_junit_failures.py [ROOT]
Always exits 0; the test step itself carries the failure.
"""
import os
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path

MAX_ANNOTATIONS = 50  # GitHub shows at most 50 annotations per job


def escape(value, property_value=False):
    value = value.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    return value.replace(":", "%3A").replace(",", "%2C") if property_value else value


def collect(root):
    failures = []
    totals = {"tests": 0, "failures": 0, "skipped": 0}
    for report in sorted(root.glob("**/build/test-results/**/*.xml")):
        if "node_modules" in report.parts:
            continue
        try:
            suites = ElementTree.parse(report).getroot()
        except ElementTree.ParseError:
            continue
        for case in suites.iter("testcase"):
            totals["tests"] += 1
            if case.find("skipped") is not None:
                totals["skipped"] += 1
            for kind in ("failure", "error"):
                problem = case.find(kind)
                if problem is None:
                    continue
                totals["failures"] += 1
                message = (problem.get("message") or problem.text or kind).strip()
                parts = report.relative_to(root).parts
                failures.append({
                    "module": "/".join(parts[:parts.index("build")]) or ".",
                    "test": f"{case.get('classname', '?')}.{case.get('name', '?')}",
                    "message": message.splitlines()[0][:500] if message else kind,
                })
    return failures, totals


def main():
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".").resolve()
    failures, totals = collect(root)
    print(f"JUnit results: {totals['tests']} tests, {totals['failures']} failed, {totals['skipped']} skipped")
    for failure in failures[:MAX_ANNOTATIONS]:
        print(f"::error title={escape(failure['test'], True)}::{escape(failure['module'] + ': ' + failure['message'])}")
    if len(failures) > MAX_ANNOTATIONS:
        print(f"::warning::{len(failures) - MAX_ANNOTATIONS} more failed tests; see the uploaded test reports")
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary and failures:
        with open(summary, "a", encoding="utf-8") as out:
            out.write(f"### Failed tests ({len(failures)})\n\n| Module | Test | Message |\n|---|---|---|\n")
            for failure in failures:
                cells = [failure[key].replace("|", "\\|") for key in ("module", "test", "message")]
                out.write(f"| {cells[0]} | `{cells[1]}` | {cells[2]} |\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
