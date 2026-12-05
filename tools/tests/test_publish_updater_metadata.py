"""Tests for tools/publish_updater_metadata.py.

Run from the repository root (stdlib only, no Gradle needed):
    python3 -m unittest discover -s tools/tests -v
"""
import hashlib
import importlib.util
import json
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "tools" / "publish_updater_metadata.py"
APP_GRADLE = ROOT / "app" / "build.gradle.kts"
UPDATE_MODELS = ROOT / "app/src/main/kotlin/com/hdemirbass/music/core/updater/UpdateModels.kt"
WORKFLOWS = ROOT / ".github" / "workflows"

_spec = importlib.util.spec_from_file_location("publish_updater_metadata", SCRIPT)
publisher = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(publisher)

SAMPLES = [("2.0.5", 0), ("2.0.7", 0), ("2.0.7", 1), ("2.0.7", 42), ("3.12.15", 9_998), ("10.0.0", 0)]


def kotlin_expression(source, pattern):
    """Return the Kotlin expression captured by `pattern`, translated to Python."""
    match = re.search(pattern, source)
    if not match:
        raise AssertionError(f"pattern not found (did the formula move?): {pattern}")
    expression = re.sub(r"(?<=\d)_(?=\d)", "", match.group(1).strip())
    # Kotlin `if (cond) a else b` -> Python `(a if cond else b)`
    return re.sub(r"if \((.+?)\) (\S+) else (\S+)", r"(\2 if \1 else \3)", expression)


class VersionCodeContractTest(unittest.TestCase):
    """The versionCode in updater.json must equal the one Gradle stamps into the APK."""

    def test_formula_matches_app_build_gradle(self):
        gradle = APP_GRADLE.read_text(encoding="utf-8")
        base = kotlin_expression(gradle, r"val appVersionCode = (.+)")
        final = kotlin_expression(gradle, r"\n\s*versionCode = (appVersionCode .+)")
        for version, run in SAMPLES:
            major, minor, patch = (int(v) for v in version.split("."))
            app_version_code = eval(base, {}, {
                "appVersionMajor": major, "appVersionMinor": minor, "appVersionPatch": patch})
            gradle_code = eval(final, {}, {"appVersionCode": app_version_code, "nightlyRunForVersion": run})
            with self.subTest(version=version, nightly_run=run):
                self.assertEqual(gradle_code, publisher.gradle_version_code(version, run))

    def test_formula_matches_kotlin_update_policy(self):
        kotlin = UPDATE_MODELS.read_text(encoding="utf-8")
        expression = kotlin_expression(kotlin, r"return (\(parts\[0\].+)")
        for version, run in SAMPLES:
            parts = [int(v) for v in version.split(".")]
            with self.subTest(version=version, nightly_run=run):
                self.assertEqual(eval(expression, {}, {"parts": parts, "nightlyRun": run}),
                                 publisher.gradle_version_code(version, run))

    def _workflow_version_code(self, workflow, version):
        text = (WORKFLOWS / workflow).read_text(encoding="utf-8")
        snippet = re.search(r"VERSION_CODE=\$\(python3 -c '([^']+)' \"\$VERSION\"\)", text)
        self.assertIsNotNone(snippet, f"VERSION_CODE computation not found in {workflow}")
        result = subprocess.run([sys.executable, "-c", snippet.group(1), version],
                                capture_output=True, text=True, check=True)
        return int(result.stdout)

    def test_release_workflow_matches_gradle(self):
        for version, _ in SAMPLES:
            with self.subTest(version=version):
                self.assertEqual(self._workflow_version_code("release.yml", version),
                                 publisher.gradle_version_code(version, 0))

    def test_nightly_workflow_matches_gradle(self):
        # nightly.yml passes the base code and --nightly-run; the script adds them.
        for version, run in SAMPLES:
            if run == 0:
                continue
            with self.subTest(version=version, nightly_run=run):
                self.assertEqual(self._workflow_version_code("nightly.yml", version) + run,
                                 publisher.gradle_version_code(version, run))

    def test_stable_ranks_above_every_nightly_of_the_same_version(self):
        self.assertGreater(publisher.gradle_version_code("2.0.7"), publisher.gradle_version_code("2.0.7", 9_998))
        self.assertGreater(publisher.gradle_version_code("2.0.8", 1), publisher.gradle_version_code("2.0.7"))

    def test_abi_filters_match_gradle_flavors(self):
        gradle = APP_GRADLE.read_text(encoding="utf-8")
        flavors = {}
        creates = list(re.finditer(r'create\("([\w]+)"\)', gradle))
        for index, match in enumerate(creates):
            end = creates[index + 1].start() if index + 1 < len(creates) else len(gradle)
            block = gradle[match.end():end]
            filters = re.search(r"abiFilters\.(?:add|addAll)\((.+)\)", block)
            if filters:
                flavors[match.group(1)] = re.findall(r'"([^"]+)"', filters.group(1))
        self.assertEqual(publisher.ABI_FILTERS, flavors)


class PublishCliTest(unittest.TestCase):

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)
        self.output = self.tmp / "updater.json"

    def tearDown(self):
        self._tmp.cleanup()

    def apk(self, name, content=b"apk-bytes"):
        path = self.tmp / name
        path.write_bytes(content)
        return path

    def run_script(self, *args):
        return subprocess.run([sys.executable, str(SCRIPT), "--output", str(self.output), *map(str, args)],
                              capture_output=True, text=True, cwd=self.tmp)

    def publish(self, *args):
        result = self.run_script(*args)
        self.assertEqual(result.returncode, 0, result.stderr)
        return json.loads(self.output.read_text(encoding="utf-8"))

    def assert_rejected(self, *args, message):
        result = self.run_script(*args)
        self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
        self.assertIn(message, result.stderr)
        self.assertFalse(self.output.exists(), "no metadata may be written for invalid input")

    def test_standard_release_names(self):
        universal = self.apk("hdemirbassmusic-universal-foss.apk", b"universal-foss")
        arm32 = self.apk("hdemirbassmusic-arm32-gms.apk", b"arm32-gms!")
        code = publisher.gradle_version_code("2.0.7")

        data = self.publish("--version", "2.0.7", "--version-code", code, arm32, universal)

        self.assertEqual(data["schemaVersion"], 1)
        self.assertEqual(data["packageName"], "com.hdemirbass.musicc")
        self.assertEqual(data["version"], "2.0.7")
        self.assertEqual(data["channel"], "stable")
        self.assertEqual(data["versionCode"], 200_079_999)
        self.assertEqual([a["name"] for a in data["assets"]],
                         ["hdemirbassmusic-universal-foss.apk", "hdemirbassmusic-arm32-gms.apk"])
        foss, gms = data["assets"]
        self.assertEqual((foss["variant"], foss["abis"]), ("foss", ["arm64-v8a", "x86_64"]))
        self.assertEqual((gms["variant"], gms["abis"]), ("gms", ["armeabi-v7a"]))
        self.assertEqual(foss["sha256"], hashlib.sha256(b"universal-foss").hexdigest())
        self.assertEqual(foss["size"], len(b"universal-foss"))
        self.assertTrue(all(a["versionCode"] == 200_079_999 and a["minSdk"] == 26 for a in data["assets"]))

    def test_shaly_release_with_custom_asset_names(self):
        foss = self.apk("hdemirbassv2.0.7musicshalyfossrelease.apk", b"foss")
        gms = self.apk("hdemirbassv2.0.7musicshalygmsrelease.apk", b"gms")

        data = self.publish("--version", "2.0.7", "--display-version", "2.0.7-Shaly", "--channel", "shaly",
                            "--version-code", publisher.gradle_version_code("2.0.7"),
                            f"{foss}=universal:foss", f"{gms}=arm64:gms")

        self.assertEqual(data["version"], "2.0.7-Shaly")
        self.assertEqual(data["channel"], "shaly")
        self.assertEqual(data["packageName"], "com.hdemirbass.musicc")
        self.assertEqual({a["name"]: (a["variant"], a["abis"]) for a in data["assets"]}, {
            "hdemirbassv2.0.7musicshalyfossrelease.apk": ("foss", ["arm64-v8a", "x86_64"]),
            "hdemirbassv2.0.7musicshalygmsrelease.apk": ("gms", ["arm64-v8a"]),
        })

    def test_nightly_version_code_and_default_channel(self):
        apk = self.apk("hdemirbassmusic-universal-gms.apk")
        base = publisher.gradle_version_code("2.0.7") - 9_999

        data = self.publish("--version", "2.0.7", "--version-code", base, "--nightly-run", 42, apk)

        self.assertEqual(data["channel"], "nightly")
        self.assertEqual(data["versionCode"], publisher.gradle_version_code("2.0.7", 42))
        self.assertEqual(data["assets"][0]["versionCode"], 200_070_042)

    def test_release_notes_become_changelog_and_summary(self):
        notes = self.tmp / "notes.md"
        notes.write_text("Faster **startup** and [fixes](https://example.com).\n\n"
                         "## Fixes\n- Crash on resume\n2. Lyrics sync\n\n## Other\n* Translations\n",
                         encoding="utf-8")
        data = self.publish("--version", "2.0.7", "--version-code", publisher.gradle_version_code("2.0.7"),
                            "--release-notes", notes, "--image", "https://github.com/x.png",
                            self.apk("hdemirbassmusic-universal-foss.apk"))
        self.assertEqual(data["description"], "Faster startup and fixes.")
        self.assertEqual(data["changelog"], [
            {"title": "What’s new", "items": ["Faster **startup** and [fixes](https://example.com)."]},
            {"title": "Fixes", "items": ["Crash on resume", "Lyrics sync"]},
            {"title": "Other", "items": ["Translations"]},
        ])
        self.assertEqual(data["image"], "https://github.com/x.png")

    def test_output_is_deterministic(self):
        apk = self.apk("hdemirbassmusic-universal-foss.apk")
        args = ("--version", "2.0.7", "--version-code", publisher.gradle_version_code("2.0.7"), apk)
        first = self.publish(*args)
        self.output.unlink()
        self.assertEqual(first, self.publish(*args))

    def test_rejects_non_standard_name_without_mapping(self):
        shaly = self.apk("hdemirbassv2.0.7musicshalyfossrelease.apk")
        self.assert_rejected("--version", "2.0.7", "--version-code", 200_079_999, shaly,
                             message="use NAME.apk=<abi>:<variant>")

    def test_rejects_unknown_abi_or_variant(self):
        apk = self.apk("custom.apk")
        for mapping in ("universal:play", "armv7:foss", "universal", "universal:FOSS"):
            with self.subTest(mapping=mapping):
                self.assert_rejected("--version", "2.0.7", "--version-code", 200_079_999, f"{apk}={mapping}",
                                     message="unexpected or empty APK")
        self.assert_rejected("--version", "2.0.7", "--version-code", 200_079_999,
                             self.apk("hdemirbassmusic-mips-foss.apk"), message="unexpected or empty APK")

    def test_rejects_empty_or_missing_apk(self):
        empty = self.apk("hdemirbassmusic-universal-foss.apk", b"")
        self.assert_rejected("--version", "2.0.7", "--version-code", 200_079_999, empty,
                             message="unexpected or empty APK")
        self.assert_rejected("--version", "2.0.7", "--version-code", 200_079_999,
                             self.tmp / "hdemirbassmusic-arm32-foss.apk", message="unexpected or empty APK")

    def test_rejects_invalid_package_and_channel(self):
        apk = self.apk("hdemirbassmusic-universal-foss.apk")
        for package in ("musicc", "com..musicc", "com.hdemirbass.musicc-debug", "1com.x"):
            with self.subTest(package=package):
                self.assert_rejected("--version", "2.0.7", "--version-code", 200_079_999,
                                     "--package-name", package, apk, message="invalid package name")
        for channel in ("Shaly", "shaly channel", "-shaly", "x" * 33):
            with self.subTest(channel=channel):
                self.assert_rejected("--version", "2.0.7", "--version-code", 200_079_999,
                                     f"--channel={channel}", apk, message="invalid channel")

    def test_rejects_bad_versions_and_codes(self):
        apk = self.apk("hdemirbassmusic-universal-foss.apk")
        self.assert_rejected("--version", "2.0.7", "--version-code", 0, apk, message="version code must be positive")
        self.assert_rejected("--version", "2.0.7", "--version-code", 200_070_000, "--nightly-run", 9_999, apk,
                             message="between 0 and 9998")
        self.assert_rejected("--version", "2.0.7-Shaly", "--version-code", 200_079_999, apk,
                             message="--version must be MAJOR.MINOR.PATCH")
        self.assert_rejected("--version", "2.0", "--version-code", 200_079_999, apk,
                             message="--version must be MAJOR.MINOR.PATCH")
        # Forgetting the +9999 stable suffix (or passing a stable code to a nightly) would publish an
        # update that ApkVerifier rejects on every device.
        self.assert_rejected("--version", "2.0.7", "--version-code", 200_070_000, apk,
                             message="does not match app/build.gradle.kts")
        self.assert_rejected("--version", "2.0.7", "--version-code", 200_079_999, "--nightly-run", 3, apk,
                             message="does not match app/build.gradle.kts")

    def test_rejects_insecure_image(self):
        self.assert_rejected("--version", "2.0.7", "--version-code", 200_079_999, "--image", "http://x/y.png",
                             self.apk("hdemirbassmusic-universal-foss.apk"), message="image must be an HTTPS URL")


if __name__ == "__main__":
    unittest.main()
