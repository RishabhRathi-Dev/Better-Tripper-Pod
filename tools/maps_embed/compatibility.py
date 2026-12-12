"""Report whether a Maps baseline has a reviewed embedded-adapter profile.

This is a local, read-only compatibility check, not an APK authenticity check.
New Maps versions need a reviewed bridge before their fingerprints are added.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys
import zipfile

from axml import Manifest
from manifest import attrs


PROFILES = Path(__file__).with_name('profiles')
DEX = re.compile(r'classes(?:\d+)?\.dex')
PAYLOAD = 'assets/better-tripper-pod/payload.apk'


def load_profiles():
    return [json.loads(path.read_text(encoding='utf-8')) for path in sorted(PROFILES.glob('*.json'))]


def assess(observed, fingerprints, profiles, embedded=False):
    """Compare a complete code/resource inventory; never infer obfuscated fields."""
    blockers = []
    if embedded:
        blockers.append('This APK already contains Pod. Start from a clean compatibility baseline.')
    candidates = [p for p in profiles if p['version_name'] == observed['version_name']
                  and p['version_code'] == observed['version_code']]
    matched = None
    variant_name = None
    differences = []
    if not candidates:
        blockers.append('This Maps version needs a reviewed adapter; changing the version label or APK hash is insufficient.')
    else:
        for profile in candidates:
            for variant, expected in profile['variants'].items():
                if fingerprints == expected:
                    matched, variant_name = profile, variant
                    break
            if matched:
                break
        profile = matched or candidates[0]
        if not matched:
            blockers.append('Maps code or resources differ from the reviewed adapter profile.')
            for variant, expected in profile['variants'].items():
                differences.append({'variant': variant,
                    'changed': sorted(n for n in expected.keys() & fingerprints.keys() if expected[n] != fingerprints[n]),
                    'missing': sorted(expected.keys() - fingerprints.keys()),
                    'added': sorted(fingerprints.keys() - expected.keys())})
        for key in ('package', 'application', 'component_factory'):
            if observed[key] != profile[key]:
                blockers.append(f"Expected {key} {profile[key]!r}; found {observed[key]!r}.")
    return {'schema': 1, 'scope': 'embedded-adapter-compatibility',
            'supported_for_assembly': not blockers, 'observed': observed,
            'profile': matched['id'] if matched else None, 'compatibility_variant': variant_name,
            'reviewed_versions': sorted({p['version_name'] for p in profiles}),
            'blockers': blockers, 'fingerprint_differences': differences,
            'runtime_validated': False, 'play_store_update_supported': False}


def inspect_baseline(path):
    with zipfile.ZipFile(path) as apk:
        names = apk.namelist()
        if len(names) != len(set(names)):
            raise ValueError('Duplicate APK ZIP entries')
        manifest = Manifest(apk.read('AndroidManifest.xml'))
        roots, apps = manifest.elements('manifest'), manifest.elements('application')
        if len(roots) != 1 or len(apps) != 1:
            raise ValueError('Expected one manifest and application')
        root, app = attrs(manifest, roots[0]), attrs(manifest, apps[0])
        observed = {'package': root.get('package'), 'version_name': root.get('versionName'),
                    'version_code': int(root.get('versionCode', 0)) | (int(root.get('versionCodeMajor', 0)) << 32),
                    'application': app.get('name'), 'component_factory': app.get('appComponentFactory'),
                    'native_abis': sorted({n.split('/')[1] for n in names if n.startswith('lib/') and n.endswith('.so')})}
        fingerprints = {name: hashlib.sha256(apk.read(name)).hexdigest() for name in names
                        if DEX.fullmatch(name) or name == 'resources.arsc'}
        result = assess(observed, fingerprints, load_profiles(), embedded=PAYLOAD in names)
    result['baseline_sha256'] = hashlib.sha256(Path(path).read_bytes()).hexdigest()
    return result


def require_supported(path):
    report = inspect_baseline(path)
    if not report['supported_for_assembly']:
        raise ValueError('Maps compatibility preflight failed: ' + ' '.join(report['blockers'])
                         + ' Run tools/maps_embed/compatibility.py --baseline <apk> for details.')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', type=Path, required=True)
    parser.add_argument('--output', type=Path, help='Write the same JSON report to this file')
    args = parser.parse_args()
    try:
        report = inspect_baseline(args.baseline)
    except (ValueError, KeyError, OSError, zipfile.BadZipFile) as error:
        parser.exit(2, f'Cannot inspect Maps APK: {error}\n')
    data = json.dumps(report, indent=2) + '\n'
    if args.output:
        if args.output.resolve() == args.baseline.resolve():
            parser.exit(2, 'Report output must not overwrite the input APK.\n')
        args.output.write_text(data, encoding='utf-8')
    print(data, end='')
    return 0 if report['supported_for_assembly'] else 2


if __name__ == '__main__':
    sys.exit(main())
