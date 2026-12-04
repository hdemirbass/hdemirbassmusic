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

PASSING = """<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="com.example.core.updater.UpdatePolicyTest" tests="2">
  <testcase name="a" classname="com.example.core.updater.UpdatePolicyTest"/>
  <testcase name="b" classname="com.example.core.updater.UpdatePolicyTest"/>
</testsuite>
"""


def failing_case(index):
    return (f'<testcase name="t{index}" classname="com.example.ManyTest">'
            f'<failure message="boom {index}"/></testcase>')


class ReportJunitFailuresTest(unittest.TestCase):

    def run_report(self, root, *extra):
        summary = Path(root) / "summary.md"
        env = dict(os.environ, GITHUB_STEP_SUMMARY=str(summary))
        result = subprocess.run([sys.executable, str(SCRIPT), str(root), *extra],
                                capture_output=True, text=True, env=env)
        return result, summary

    def write(self, root, relative, content):
        path = Path(root) / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        return path

    def test_failures_become_annotations_and_summary(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.write(tmp, "feature/lyrics/domain/build/test-results/desktopTest/TEST-com.example.FooTest.xml", RESULT)

            result, summary = self.run_report(tmp)

            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("JUnit results: 4 tests, 2 failed, 1 skipped", result.stdout)
            self.assertIn("::error title=com.example.FooTest.fails::feature/lyrics/domain: "
                          "expected:<1> but was:<2>, at 50%25", result.stdout)
            self.assertIn("::error title=com.example.FooTest.crashes::feature/lyrics/domain: boom", result.stdout)
            self.assertNotIn("second line", result.stdout)
            self.assertIn("feature/lyrics/domain desktopTest: 4 tests, 2 failed, 1 skipped", result.stdout)
            table = summary.read_text(encoding="utf-8")
            self.assertIn("### Failed tests (2)", table)
            self.assertIn("| feature/lyrics/domain | `com.example.FooTest.fails` |", table)

    def test_per_task_totals_are_reported_as_a_notice(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.write(tmp, "app/build/test-results/testUniversalFossDebugUnitTest/TEST-a.xml", PASSING)
            self.write(tmp, "artwork/build/test-results/testDebugUnitTest/TEST-b.xml", RESULT)

            result, _ = self.run_report(tmp, "--highlight", "core.updater", "--highlight", "Missing")

            notices = [line for line in result.stdout.splitlines() if line.startswith("::notice")]
            self.assertEqual(3, len(notices), result.stdout)
            self.assertIn("app testUniversalFossDebugUnitTest%3A 2 tests, 0 failed, 0 skipped".replace("%3A", ":"),
                          notices[0])
            self.assertIn("artwork testDebugUnitTest: 4 tests, 2 failed, 1 skipped", notices[0])
            self.assertIn("title=Tests matching core.updater::com.example.core.updater.UpdatePolicyTest: 2 tests",
                          notices[1])
            self.assertIn("no test results found", notices[2])

    def test_gradle_log_compile_errors_and_failed_tasks_come_first(self):
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "app/src/test/kotlin/Foo.kt"
            self.write(tmp, "app/src/test/kotlin/Foo.kt", "")
            self.write(tmp, "artwork/build/test-results/testDebugUnitTest/TEST-b.xml", RESULT)
            log = self.write(tmp, "gradle.log", "\n".join([
                "> Task :app:compileUniversalFossDebugUnitTestKotlin",
                f"e: file://{source.resolve()}:12:5 Unresolved reference 'foo'.",
                "w: file:///x/Bar.kt:1:1 Some warning",
                "> Task :app:compileUniversalFossDebugUnitTestKotlin FAILED",
                "> Task :artwork:testDebugUnitTest FAILED",
                "> Task :artwork:testDebugUnitTest FAILED",
            ]))

            result, summary = self.run_report(tmp, "--gradle-log", str(log))

            errors = [line for line in result.stdout.splitlines() if line.startswith("::error")]
            self.assertEqual(
                "::error file=app/src/test/kotlin/Foo.kt,line=12,col=5,title=Kotlin compile error::"
                "Unresolved reference 'foo'.", errors[0])
            self.assertEqual("::error title=Gradle task failed:::app:compileUniversalFossDebugUnitTestKotlin", errors[1])
            self.assertEqual("::error title=Gradle task failed:::artwork:testDebugUnitTest", errors[2])
            self.assertEqual(5, len(errors))
            self.assertNotIn("Some warning", result.stdout)
            self.assertIn("### Kotlin compile errors (1)", summary.read_text(encoding="utf-8"))

    def test_error_annotations_are_capped_for_github(self):
        with tempfile.TemporaryDirectory() as tmp:
            cases = "".join(failing_case(i) for i in range(25))
            self.write(tmp, "app/build/test-results/test/TEST-many.xml",
                       f'<testsuite name="com.example.ManyTest">{cases}</testsuite>')

            result, summary = self.run_report(tmp)

            errors = [line for line in result.stdout.splitlines() if line.startswith("::error")]
            self.assertEqual(10, len(errors))
            self.assertIn("16 more", errors[-1])
            self.assertIn("### Failed tests (25)", summary.read_text(encoding="utf-8"))

    def test_no_results_is_not_an_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            result, _ = self.run_report(tmp, "--gradle-log", str(Path(tmp) / "missing.log"))
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("JUnit results: 0 tests, 0 failed, 0 skipped", result.stdout)
            self.assertNotIn("::error", result.stdout)

    def test_unparseable_reports_are_skipped(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.write(tmp, "app/build/test-results/testUniversalFossDebugUnitTest/TEST-broken.xml", "<testsuite")
            result, _ = self.run_report(tmp)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("0 tests", result.stdout)


if __name__ == "__main__":
    unittest.main()
