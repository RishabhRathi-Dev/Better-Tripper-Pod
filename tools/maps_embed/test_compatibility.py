"""Update preflight rejects unreviewed host code before applying private hooks."""
import copy
from pathlib import Path
import unittest

from compatibility import DEX, assess, inspect_baseline, load_profiles


class CompatibilityTests(unittest.TestCase):
    def setUp(self):
        self.profiles = load_profiles()
        self.profile = self.profiles[0]
        self.observed = {key: self.profile[key] for key in
                         ('package', 'version_name', 'version_code', 'application', 'component_factory')}
        self.observed['native_abis'] = ['arm64-v8a']
        self.fingerprints = copy.deepcopy(self.profile['variants']['official-gms-identity-corrected'])

    def check(self, **kwargs):
        return assess(self.observed, self.fingerprints, self.profiles, **kwargs)

    def test_reviewed_code_accepts_both_native_architectures_without_claiming_runtime_acceptance(self):
        for abi in ('arm64-v8a', 'x86_64'):
            self.observed['native_abis'] = [abi]
            report = self.check()
            self.assertTrue(report['supported_for_assembly'])
            self.assertEqual('official-gms-identity-corrected', report['compatibility_variant'])
            self.assertFalse(report['runtime_validated'])
            self.assertFalse(report['play_store_update_supported'])

    def test_new_maps_version_cannot_reuse_old_hook_even_with_identical_fingerprints(self):
        for key, value in (('version_name', '12.0'), ('version_code', 1067529191)):
            previous = self.observed[key]
            self.observed[key] = value
            report = self.check()
            self.assertFalse(report['supported_for_assembly'])
            self.assertIn('reviewed adapter', report['blockers'][0])
            self.observed[key] = previous

    def test_unchanged_version_with_changed_non_hook_dex_requires_review(self):
        self.fingerprints['classes8.dex'] = 'changed'
        report = self.check()
        self.assertFalse(report['supported_for_assembly'])
        difference = next(d for d in report['fingerprint_differences']
                          if d['variant'] == 'official-gms-identity-corrected')
        self.assertEqual(['classes8.dex'], difference['changed'])

    def test_added_removed_and_changed_resource_entries_are_reported(self):
        del self.fingerprints['classes9.dex']
        self.fingerprints['classes10.dex'] = 'unexpected'
        self.fingerprints['resources.arsc'] = 'new resource identities'
        report = self.check()
        self.assertFalse(report['supported_for_assembly'])
        difference = next(d for d in report['fingerprint_differences']
                          if d['variant'] == 'official-gms-identity-corrected')
        self.assertEqual(['classes9.dex'], difference['missing'])
        self.assertEqual(['classes10.dex'], difference['added'])
        self.assertEqual(['resources.arsc'], difference['changed'])

    def test_stock_package_or_replaced_application_factory_requires_compatible_baseline(self):
        for key, value in (('package', 'com.google.android.apps.maps'),
                           ('application', 'unknown.Application'),
                           ('component_factory', 'unknown.Factory')):
            previous = self.observed[key]
            self.observed[key] = value
            report = self.check()
            self.assertFalse(report['supported_for_assembly'])
            self.assertIn(key, report['blockers'][0])
            self.observed[key] = previous

    def test_existing_embedded_apk_cannot_be_used_as_clean_baseline(self):
        self.assertFalse(self.check(embedded=True)['supported_for_assembly'])

    def test_inventory_includes_all_root_classes_dex_names_used_by_assembler(self):
        for name in ('classes.dex', 'classes1.dex', 'classes2.dex', 'classes10.dex', 'classes100.dex'):
            self.assertIsNotNone(DEX.fullmatch(name))
        self.assertIsNone(DEX.fullmatch('assets/classes.dex'))


HOST = Path(__file__).resolve().parents[2] / '.tooling/maps-rootless/packaging/output/official-maps-identity-arm64-baseline.apk'


@unittest.skipUnless(HOST.is_file(), 'Local reviewed ARM baseline is required')
class RetainedBaselineTests(unittest.TestCase):
    def test_real_arm_apk_matches_profile(self):
        report = inspect_baseline(HOST)
        self.assertTrue(report['supported_for_assembly'], report['blockers'])
        self.assertEqual('11.129.0103', report['profile'])
        self.assertEqual(['arm64-v8a', 'armeabi-v7a'], report['observed']['native_abis'])


if __name__ == '__main__':
    unittest.main()
