"""Host-side manifest/resource guard regressions using retained local APK inputs."""
from pathlib import Path
import struct
import io
import unittest
import zipfile

from axml import Manifest
from assemble import BASELINES
from build import ROOT, resource_packages
from manifest import attrs, merge
from prepare_payload import strip_profiles, PROFILE_ASSETS

HOST = ROOT / '.tooling/maps-rootless/packaging/output' / BASELINES['debug'][0]
PAYLOAD = ROOT / 'app/build/intermediates/apk/debug/packageDebug/app-debug-unsigned.apk'


@unittest.skipUnless(HOST.is_file() and PAYLOAD.is_file(), 'Local pinned APKs are required')
class ManifestMergeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with zipfile.ZipFile(HOST) as apk: cls.host = apk.read('AndroidManifest.xml')
        with zipfile.ZipFile(PAYLOAD) as apk:
            cls.payload = apk.read('AndroidManifest.xml'); cls.resources = apk.read('resources.arsc')

    def test_existing_sdk23_ble_permissions_are_not_duplicated_or_changed(self):
        original = Manifest(self.host)
        merged = Manifest(merge(self.host, self.payload)[0])
        for permission in ('android.permission.BLUETOOTH_SCAN', 'android.permission.BLUETOOTH_CONNECT'):
            before = [(tag, attrs(original, c)) for tag in ('uses-permission', 'uses-permission-sdk-23')
                      for c in original.elements(tag) if attrs(original, c).get('name') == permission]
            after = [(tag, attrs(merged, c)) for tag in ('uses-permission', 'uses-permission-sdk-23')
                     for c in merged.elements(tag) if attrs(merged, c).get('name') == permission]
            self.assertEqual(before, after)
            self.assertEqual(1, len(after))

    def test_same_app_entrypoints_have_system_protection_and_no_extra_launcher(self):
        final, report = merge(self.host, self.payload)
        manifest = Manifest(final)
        self.assertEqual('Better Tripper Pod', attrs(manifest, manifest.elements('application')[0])['label'])
        names = {c['name'] for c in report['components']}
        self.assertNotIn('dev.bettertripperpod.maps.MapsNotificationListener', names)
        self.assertEqual(10, sum(c['kind'] == 'activity' for c in report['components']))
        self.assertEqual(3, sum(c['kind'] == 'service' for c in report['components']))
        presence = next(c for c in report['components'] if c['name'].endswith('PodHardwarePresenceService'))
        self.assertTrue(presence['exported'])
        self.assertEqual('android.permission.BIND_COMPANION_DEVICE_SERVICE', presence['permission'])
        launchers = [attrs(manifest, c) for c in manifest.elements('category')
                     if attrs(manifest, c).get('name') == 'android.intent.category.LAUNCHER']
        original = Manifest(self.host)
        previous = [attrs(original, c) for c in original.elements('category')
                    if attrs(original, c).get('name') == 'android.intent.category.LAUNCHER']
        self.assertEqual(previous, launchers)
        self.assertFalse(any(attrs(manifest, c).get('name', '').startswith('dev.bettertripperpod') for c in manifest.elements('provider')))

    def test_unknown_host_factory_fails_closed(self):
        manifest = Manifest(self.host)
        manifest.set_attribute('application', 'appComponentFactory', 'unexpected.Factory')
        with self.assertRaisesRegex(ValueError, 'factory'): merge(manifest.to_bytes(), self.payload)

    def test_resource_package_is_separate_and_bad_chunks_are_rejected(self):
        self.assertEqual([0x80], resource_packages(self.resources))
        with self.assertRaises(ValueError): resource_packages(self.resources[:16])
        with self.assertRaises(ValueError): resource_packages(struct.pack('<HHII', 2, 12, 20, 1) + b'\0' * 8)


class PayloadPreparationTests(unittest.TestCase):
    def fixture(self, omit=None, signature=False):
        value = io.BytesIO()
        with zipfile.ZipFile(value, 'w') as apk:
            for name in PROFILE_ASSETS | {'classes.dex', 'resources.arsc', 'AndroidManifest.xml', 'lib/x86_64/libandroidx.graphics.path.so', 'assets/gps-replay/route.json'}:
                if name != omit: apk.writestr(name, ('fixture:' + name).encode())
            if signature: apk.writestr('META-INF/SIGNER.SF', b'signed')
        return value.getvalue()

    def test_only_two_profiles_removed_all_other_bytes_and_compression_preserved(self):
        data = self.fixture()
        with zipfile.ZipFile(io.BytesIO(data)) as original, zipfile.ZipFile(io.BytesIO(strip_profiles(data))) as prepared:
            self.assertEqual(PROFILE_ASSETS, set(original.namelist()) - set(prepared.namelist()))
            for name in prepared.namelist():
                self.assertEqual(original.read(name), prepared.read(name))
                self.assertEqual(original.getinfo(name).compress_type, prepared.getinfo(name).compress_type)

    def test_incomplete_profiles_and_signed_payload_are_rejected(self):
        with self.assertRaises(ValueError): strip_profiles(self.fixture(omit='assets/dexopt/baseline.profm'))
        with self.assertRaises(ValueError): strip_profiles(self.fixture(signature=True))
        # A v2/v3 APK signing block has no META-INF signature entries.
        unsigned = self.fixture()
        eocd = unsigned.rfind(b'PK\x05\x06')
        central = struct.unpack_from('<I', unsigned, eocd + 16)[0]
        block = struct.pack('<Q', 24) + struct.pack('<Q', 24) + b'APK Sig Block 42'
        signed = bytearray(unsigned[:central] + block + unsigned[central:])
        struct.pack_into('<I', signed, eocd + len(block) + 16, central + len(block))
        with self.assertRaises(ValueError): strip_profiles(bytes(signed))


if __name__ == '__main__': unittest.main()
