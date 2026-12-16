"""Source-only checks for the final APK and its matching reports."""
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from assemble import ROOT, publish


class PublicationTest(unittest.TestCase):
    def setUp(self):
        temporary_root = ROOT / '.tooling/maps-embed-host-tests'
        temporary_root.mkdir(parents=True, exist_ok=True)
        work = tempfile.TemporaryDirectory(prefix='publication-', dir=temporary_root)
        self.addCleanup(work.cleanup)
        self.output = Path(work.name) / 'app-release.apk'
        self.staged = self.output.parent / 'stage' / self.output.name
        self.staged.parent.mkdir()
        self.reports = ('.contract.json', '.audit.json', '.provenance.json')
        for suffix in ('.apk', *self.reports):
            self.staged.with_suffix(suffix).write_bytes(b'new')
            self.output.with_suffix(suffix).write_bytes(b'previous')
        self.output.with_suffix('.apk.idsig').write_bytes(b'old-signature')

    def test_failed_apk_replacement_restores_reports_and_signature(self):
        self.output.with_suffix('.audit.json').unlink()
        original = Path.replace

        def locked(path, target):
            if target == self.output:
                raise PermissionError('APK in use')
            return original(path, target)

        with patch.object(Path, 'replace', locked), self.assertRaisesRegex(PermissionError, 'APK in use'):
            publish(self.staged, self.output)
        for suffix in ('.apk', '.contract.json', '.provenance.json'):
            self.assertEqual(b'previous', self.output.with_suffix(suffix).read_bytes())
        self.assertFalse(self.output.with_suffix('.audit.json').exists())
        self.assertEqual(b'old-signature', self.output.with_suffix('.apk.idsig').read_bytes())

    def test_new_build_cannot_inherit_an_old_signature_or_publish_unexpected_files(self):
        (self.staged.parent / 'other.apk').write_bytes(b'other')
        publish(self.staged, self.output)
        for suffix in ('.apk', *self.reports):
            self.assertEqual(b'new', self.output.with_suffix(suffix).read_bytes())
        self.assertFalse(self.output.with_suffix('.apk.idsig').exists())
        self.assertFalse((self.output.parent / 'other.apk').exists())
