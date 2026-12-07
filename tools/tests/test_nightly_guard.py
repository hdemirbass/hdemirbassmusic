import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = ROOT / '.github/workflows/nightly.yml'
ASSETS = [
    'hdemirbassmusic-universal-gms.apk', 'hdemirbassmusic-arm64-gms.apk', 'hdemirbassmusic-arm32-gms.apk',
    'hdemirbassmusic-universal-foss.apk', 'hdemirbassmusic-arm64-foss.apk', 'hdemirbassmusic-arm32-foss.apk',
    'updater.json',
]


class NightlyGuardTest(unittest.TestCase):
    def run_guard(self, refs, assets=ASSETS, git_status=0, release_status=0):
        text = WORKFLOW.read_text()
        block = text.split('      - name: Compare the rolling nightly tag\n', 1)[1]
        block = block.split('        run: |\n', 1)[1].split('\n\n  build_nightly:', 1)[0]
        script = '\n'.join(line[10:] for line in block.splitlines())
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            (directory / 'git').write_text('#!/bin/sh\nprintf "%s\\n" "$MOCK_REFS"\nexit "$MOCK_GIT_STATUS"\n')
            (directory / 'gh').write_text('#!/bin/sh\nprintf "%s\\n" "$MOCK_RELEASE"\nexit "$MOCK_RELEASE_STATUS"\n')
            for name in ('git', 'gh'):
                (directory / name).chmod(0o755)
            output = directory / 'output'
            env = dict(os.environ, PATH=f'{directory}:{os.environ["PATH"]}', GITHUB_SHA='a' * 40,
                       GITHUB_REPOSITORY='example/example', GITHUB_OUTPUT=str(output),
                       MOCK_REFS=refs, MOCK_GIT_STATUS=str(git_status),
                       MOCK_RELEASE=json.dumps({'assets': [{'name': name} for name in assets]}),
                       MOCK_RELEASE_STATUS=str(release_status))
            result = subprocess.run(['bash', '-c', script], cwd=ROOT, env=env, capture_output=True, text=True)
            return result, output.read_text() if output.exists() else ''

    def test_missing_tag_or_changed_commit_builds(self):
        version = dict(line.split('=', 1) for line in (ROOT / 'version.properties').read_text().splitlines() if '=' in line)
        tag = '.'.join(version['VERSION_' + part] for part in ('MAJOR', 'MINOR', 'PATCH')) + '-nightly'
        for refs in ('', 'b' * 40 + '\trefs/tags/' + tag):
            result, output = self.run_guard(refs)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn('should_build=true', output)

    def test_matching_lightweight_and_annotated_tags_skip_complete_release(self):
        version = dict(line.split('=', 1) for line in (ROOT / 'version.properties').read_text().splitlines() if '=' in line)
        tag = '.'.join(version['VERSION_' + part] for part in ('MAJOR', 'MINOR', 'PATCH')) + '-nightly'
        for refs in ('a' * 40 + '\trefs/tags/' + tag,
                     'b' * 40 + '\trefs/tags/' + tag + '\n' + 'a' * 40 + '\trefs/tags/' + tag + '^{}'):
            result, output = self.run_guard(refs)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn('should_build=false', output)

    def test_matching_tag_with_incomplete_or_missing_release_retries(self):
        version = dict(line.split('=', 1) for line in (ROOT / 'version.properties').read_text().splitlines() if '=' in line)
        tag = '.'.join(version['VERSION_' + part] for part in ('MAJOR', 'MINOR', 'PATCH')) + '-nightly'
        refs = 'a' * 40 + '\trefs/tags/' + tag
        for assets, status in ((ASSETS[:-1], 0), (ASSETS, 1)):
            result, output = self.run_guard(refs, assets, release_status=status)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn('should_build=true', output)

    def test_remote_failure_does_not_silently_skip(self):
        result, output = self.run_guard('', git_status=1)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(output, '')
