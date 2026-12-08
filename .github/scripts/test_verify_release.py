import unittest
import os
from pathlib import Path
import subprocess
from unittest.mock import patch
import verify_release as release


class ReleaseTest(unittest.TestCase):
    def test_required_identity_and_version(self):
        cert = 'Signer #1 certificate SHA-256 digest: ' + release.SIGNER
        metadata = "package: name='com.aura.music' versionCode='2' versionName='1.2'"
        release.check(cert, metadata, 'v1.2')
        for certs, info, tag in [('', metadata, 'v1.2'), (cert.replace(release.SIGNER, '0'*64), metadata, 'v1.2'),
                                 (cert+'\nSigner #2 certificate SHA-256 digest: 00', metadata, 'v1.2'),
                                 (cert, metadata.replace("'2'", "'1'"), 'v1.2'),
                                 (cert, metadata.replace('com.aura.music', 'other'), 'v1.2'),
                                 (cert, metadata, 'v2.0'), (cert, metadata, 'main')]:
            with self.subTest(tag=tag, info=info), self.assertRaises(ValueError):
                release.check(certs, info, tag)
        with patch.object(release, 'SIGNER', ''), self.assertRaises(ValueError):
            release.check(cert, metadata, 'v1.2')

    def test_previous_release_tag_cannot_be_replaced(self):
        with self.assertRaisesRegex(ValueError, 'advance'):
            release.check('Signer #1 certificate SHA-256 digest: ' + release.SIGNER,
                          "package: name='com.aura.music' versionCode='2' versionName='1.0.1'", 'v1.0.1')

    def test_workflow_rejects_each_missing_input_and_wrong_ref(self):
        workflow = (Path(__file__).resolve().parents[1] / 'workflows/release.yml').read_text()
        guard, = [line.strip() for line in workflow.splitlines() if line.lstrip().startswith(': "${KEYSTORE_BASE64')]
        ref_guard = '\n'.join(line.strip() for line in workflow.splitlines() if line.lstrip().startswith('[['))
        # Run just the workflow's preconditions with synthetic inputs; no checkout or signing step.
        def passed(command, values):
            return subprocess.run([os.environ.get('TEST_BASH', 'bash'), '-ec', command],
                                  env={'PATH': os.environ['PATH'], **values}, capture_output=True).returncode == 0
        names = ('KEYSTORE_BASE64', 'KEYSTORE_PASSWORD', 'KEY_ALIAS', 'KEY_PASSWORD')
        inputs = dict.fromkeys(names, 'fixture')
        self.assertTrue(passed(guard, inputs))
        for key in names:
            self.assertFalse(passed(guard, {**inputs, key: ''}), key)
        self.assertTrue(passed(ref_guard, {'RELEASE_TAG': 'v1.2', 'GITHUB_REF': 'refs/tags/v1.2'}))
        for ref in ('refs/heads/main', 'refs/tags/v1.3'):
            self.assertFalse(passed(ref_guard, {'RELEASE_TAG': 'v1.2', 'GITHUB_REF': ref}))
