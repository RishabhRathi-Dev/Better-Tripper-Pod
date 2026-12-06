"""Build the pinned ARM clone baseline from verified equivalent stock APKs."""

import argparse
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from build import BT, J17, LAB, run, sha


STOCK_X86 = '94b7ee50c7902f3a5dbf13fcfb01a3871631d93e560254f32db87223a42e8c90'
STOCK_ARM = '09240e5a1f8cd084e473289906b33ce52f448d49134096be92b7cbf06703e737'
COMPAT_X86 = 'bab5b2bfdd2d6cfe008857b312a3acfdfad2d545a898d9046168d3eeab71dd6d'
GOOGLE_SIGNER = 'f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83'
CHANGED = {'AndroidManifest.xml', 'classes4.dex', 'classes6.dex'}
ADDED = 'classes9.dex'


def signature_entry(name):
    upper = name.upper()
    return name == 'stamp-cert-sha256' or (
        upper.startswith('META-INF/') and upper.endswith(('.RSA', '.DSA', '.EC', '.SF', '/MANIFEST.MF'))
    )


def entries(apk):
    names = apk.namelist()
    if len(names) != len(set(names)):
        raise ValueError('Duplicate ZIP entry')
    return {name: hashlib.sha256(apk.read(name)).hexdigest() for name in names if not signature_entry(name)}


def build(stock_x86, stock_arm, compat_x86, output):
    if output.exists() or output.with_suffix('.provenance.json').exists():
        raise ValueError('Output already exists')
    signer = [J17 / 'java.exe', '-jar', BT / 'lib/apksigner.jar']
    for path, expected in ((stock_x86, STOCK_X86), (stock_arm, STOCK_ARM), (compat_x86, COMPAT_X86)):
        if sha(path) != expected:
            raise ValueError(f'Unexpected APK hash: {path}')
    for path in stock_x86, stock_arm:
        signature = run(*signer, 'verify', '--print-certs', path)
        if f'Signer #1 certificate SHA-256 digest: {GOOGLE_SIGNER}' not in signature:
            raise ValueError(f'Unexpected stock signer: {path}')

    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent, prefix='arm-host-') as temp:
        raw = Path(temp) / 'unaligned.apk'
        final = Path(temp) / 'aligned.apk'
        with ZipFile(stock_x86) as x86, ZipFile(stock_arm) as arm, ZipFile(compat_x86) as compat:
            x86_entries, arm_entries, compat_entries = entries(x86), entries(arm), entries(compat)
            non_native = {name: digest for name, digest in arm_entries.items() if not name.startswith('lib/')}
            if non_native != {name: digest for name, digest in x86_entries.items() if not name.startswith('lib/')}:
                raise ValueError('Stock ARM and x86 non-native contents differ')
            if set(compat_entries) != set(x86_entries) | {ADDED} or {
                name for name in x86_entries if compat_entries[name] != x86_entries[name]
            } != CHANGED:
                raise ValueError('Compatibility baseline has unexpected changes')
            native = {name for name in arm_entries if name.startswith('lib/')}
            if not any(name.startswith('lib/arm64-v8a/') for name in native) or any(
                not name.startswith(('lib/arm64-v8a/', 'lib/armeabi-v7a/')) for name in native
            ):
                raise ValueError('ARM input has unexpected native architectures')
            with ZipFile(raw, 'w') as target:
                for info in arm.infolist():
                    name = info.filename
                    if not signature_entry(name):
                        target.writestr(info, (compat if name in CHANGED else arm).read(name))
                target.writestr(compat.getinfo(ADDED), compat.read(ADDED))

        run(BT / 'zipalign.exe', '-f', '-P', '16', '4', raw, final)
        run(*signer, 'sign', '--ks', LAB / 'keys/rootless-lab.p12', '--ks-type', 'PKCS12',
            '--ks-key-alias', 'rootless-lab', '--ks-pass', 'pass:rootlesslab', '--key-pass', 'pass:rootlesslab', final)
        run(*signer, 'verify', '--print-certs', final)
        run(BT / 'zipalign.exe', '-c', '-P', '16', '4', final)
        with ZipFile(final) as apk:
            expected = arm_entries | {name: compat_entries[name] for name in CHANGED | {ADDED}}
            if entries(apk) != expected:
                raise ValueError('Emitted ARM baseline differs from approved contents')
        final.replace(output)

    report = {'schema': 1, 'variant': 'official-gms-reviewed-arm-baseline', 'package': 'app.bettertripper.android.apps.maps',
              'apk_sha256': sha(output), 'original_sha256': STOCK_ARM, 'stock_x86_sha256': STOCK_X86,
              'compat_x86_sha256': COMPAT_X86, 'corrected_header_writes': 12, 'google_signer_sha256': GOOGLE_SIGNER,
              'non_native_stock_entries_matched': len(non_native), 'preserved_native_entries': sorted(native),
              'transferred_entries': sorted(CHANGED | {ADDED})}
    output.with_suffix('.provenance.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ('stock-x86', 'stock-arm', 'compat-x86', 'output'):
        parser.add_argument(f'--{arg}', type=Path, required=True)
    args = parser.parse_args()
    build(args.stock_x86.resolve(), args.stock_arm.resolve(), args.compat_x86.resolve(), args.output.resolve())
