"""Turn Gradle's private Pod archive into the one installable Maps application."""
import argparse
from contextlib import ExitStack
import json
from pathlib import Path
import sys
import tempfile

from build import ASSET, BT, J17, J21, LAB, MORPHE, ROOT, SDK, build, sha
from manifest import FACTORY
from prepare_payload import prepare

sys.path.insert(0, str(ROOT / 'tools'))
from maps_embedding_inventory import validate_embedding


# Pin the complete reviewed APK, in addition to the adapter fingerprints checked
# by build(). The emulator and phone baselines share one package and version.
BASELINES = {
    'debug': ('official-maps-identity-lab-baseline-r2.apk',
              '545a1009c697bceba1acd25a7727f1041ee309c14eb30b66b6d34f5ff477008a'),
    'release': ('official-maps-identity-arm64-baseline.apk',
                '6acb0147612f66a2b22b406d1e72bf7b49e2cd1a22b67bbd070abedde8c1531a'),
}


def publish(staged, output):
    """Publish the verified APK last, restoring its prior sidecars if replacement fails."""
    # A file open in another Windows app can block the final APK rename.
    # Backups live in the same temporary directory so all moves stay local.
    backup = staged.parent / 'previous'
    backup.mkdir()
    with ExitStack() as undo:
        for suffix in ('.contract.json', '.audit.json', '.provenance.json', '.apk.idsig'):
            source = staged.with_suffix(suffix)
            target = output.with_suffix(suffix)
            had_previous = target.is_file()
            if had_previous:
                saved = target.replace(backup / target.name)
                undo.callback(saved.replace, target)
            # v4 signatures are optional. Never retain one from a previous APK.
            if suffix != '.apk.idsig' or source.is_file():
                source.replace(target)
                if not had_previous:
                    undo.callback(target.unlink, missing_ok=True)
        staged.replace(output)
        undo.pop_all()


def assemble(variant, payload, output):
    name, digest = BASELINES[variant]
    baseline = LAB / 'packaging/output' / name
    required = (baseline, MORPHE, LAB / 'keys/rootless-lab.p12', J17 / 'javac.exe', J21 / 'javac.exe',
                BT / 'zipalign.exe', BT / 'aapt2.exe', BT / 'lib/d8.jar', BT / 'lib/apksigner.jar',
                SDK / 'platforms/android-36/android.jar')
    missing = [str(path.relative_to(ROOT)) for path in required if not path.is_file()]
    if missing:
        raise ValueError('Missing local Maps build inputs (see tools/maps_embed/README.md):\n' + '\n'.join(missing))
    if output.suffix != '.apk' or output in (payload, baseline):
        raise ValueError('Output must be an .apk distinct from the Maps and Pod inputs')
    donor = prepare(payload) if variant == 'release' else payload
    # Keep incomplete or unaudited APKs out of the install path.
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as work:
        staged = Path(work) / output.name
        report = build(baseline, digest, donor, staged)
        if report['payload_debuggable'] != (variant == 'debug'):
            raise ValueError('Pod archive does not match the requested variant')
        contract = {
            'schema': 1, 'mode': 'isolated-payload', 'host_sha256': digest,
            'payload_sha256': sha(donor), 'payload_entry': ASSET,
            'allowed_host_changes': ['AndroidManifest.xml', 'classes2.dex', 'classes6.dex'],
            'application_factory': FACTORY, 'helper_dex': report['helper_dex'],
            'bootstrap_class_prefixes': ['Ldev/bettertripperpod/host/', 'Ldev/bettertripperpod/bridge/'],
        }
        audit = validate_embedding(baseline, Path(report['frozen_payload']), staged, contract)
        for suffix, data in (('.contract.json', contract), ('.audit.json', audit)):
            staged.with_suffix(suffix).write_text(json.dumps(data, indent=2) + '\n', encoding='utf-8')
        publish(staged, output)
    print(f"Verified Maps + Pod: {output} ({audit['launchers'][0]})")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('variant', choices=BASELINES)
    parser.add_argument('payload', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    try:
        assemble(args.variant, args.payload.resolve(), args.output.resolve())
    except (OSError, RuntimeError, ValueError) as error:
        parser.exit(1, f'Maps assembly failed: {error}\n')
