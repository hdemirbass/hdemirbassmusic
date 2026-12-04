"""Tests for tools/ci/report_junit_failures.py (python3 -m unittest discover -s tools/tests)."""
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[2] / "tools" / "ci" / "report_junit_failures.py"

RESULT = """<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="com.example.FooTest" tests="3" failures="1" errors="1" skipped="1">
  <testcase name="passes" classname="com.example.FooTest" time="0.01"/>
  <testcase name="fails" classname="com.example.FooTest" time="0.01">
    <failure message="expected:&lt;1&gt; but was:&lt;2&gt;, at 50%">java.lang.AssertionError: expected
    at com.example.FooTest.fails(FooTest.kt:10)</failure>
  </testcase>
  <testcase name="crashes" classname="com.example.FooTest" time="0.01">
    <error type="java.lang.IllegalStateException">boom
second line</error>
  </testcase>
  <testcase name="skipped" classname="com.example.FooTest"><skipped/></testcase>
</testsuite>
"""


class ReportJunitFailuresTest(unittest.TestCase):

    def run_report(self, root):
        summary = Path(root) / "summary.md"
        env = dict(os.environ, GITHUB_STEP_SUMMARY=str(summary))
        result = subprocess.run([sys.executable, str(SCRIPT), str(root)], capture_output=True, text=True, env=env)
        return result, summary

    def test_failures_become_annotations_and_summary(self):
        with tempfile.TemporaryDirectory() as tmp:
            reports = Path(tmp) / "feature/lyrics/domain/build/test-results/desktopTest"
            reports.mkdir(parents=True)
            (reports / "TEST-com.example.FooTest.xml").write_text(RESULT, encoding="utf-8")

            result, summary = self.run_report(tmp)

            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("JUnit results: 4 tests, 2 failed, 1 skipped", result.stdout)
            self.assertIn("::error title=com.example.FooTest.fails::feature/lyrics/domain: "
                          "expected:<1> but was:<2>, at 50%25", result.stdout)
            self.assertIn("::error title=com.example.FooTest.crashes::feature/lyrics/domain: boom", result.stdout)
            self.assertNotIn("second line", result.stdout)
            table = summary.read_text(encoding="utf-8")
            self.assertIn("### Failed tests (2)", table)
            self.assertIn("| feature/lyrics/domain | `com.example.FooTest.fails` |", table)

    def test_no_results_is_not_an_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            result, summary = self.run_report(tmp)
            self.assertEqual(result.returncode, 0)
            self.assertIn("JUnit results: 0 tests, 0 failed, 0 skipped", result.stdout)
            self.assertNotIn("::error", result.stdout)
            self.assertFalse(summary.exists())

    def test_unparseable_reports_are_skipped(self):
        with tempfile.TemporaryDirectory() as tmp:
            reports = Path(tmp) / "app/build/test-results/testUniversalFossDebugUnitTest"
            reports.mkdir(parents=True)
            (reports / "TEST-broken.xml").write_text("<testsuite", encoding="utf-8")
            result, _ = self.run_report(tmp)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("0 tests", result.stdout)


if __name__ == "__main__":
    unittest.main()
