"""Prepare an unsigned release payload without shadowing Maps' ART profile assets."""
from pathlib import Path
import argparse
import hashlib
import io
import json
import uuid
import zipfile

from axml import Manifest
from build import LAB, BT, run, sha
from manifest import attrs

PROFILE_ASSETS = frozenset({'assets/dexopt/baseline.prof', 'assets/dexopt/baseline.profm'})


def strip_profiles(data):
    target_bytes = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as source, zipfile.ZipFile(target_bytes, 'w') as target:
        # APK v2/v3 signatures live outside ZIP entries, before the central directory.
        if data[max(0, source.start_dir - 16):source.start_dir] == b'APK Sig Block 42':
            raise ValueError('Preparation requires an unsigned payload')
        names = source.namelist()
        if len(names) != len(set(names)): raise ValueError('Duplicate input ZIP entries')
        if not PROFILE_ASSETS.issubset(names): raise ValueError('Expected both generated ART profile assets')
        signatures = [name for name in names if name.upper().startswith('META-INF/')
                      and name.upper().endswith(('.RSA', '.DSA', '.EC', '.SF', 'MANIFEST.MF'))]
        if signatures: raise ValueError('Preparation requires an unsigned payload')
        for entry in source.infolist():
            if entry.filename not in PROFILE_ASSETS: target.writestr(entry, source.read(entry))
    return target_bytes.getvalue()


def prepare(source_path):
    original_bytes = source_path.read_bytes()
    original_hash = hashlib.sha256(original_bytes).hexdigest()
    with zipfile.ZipFile(io.BytesIO(original_bytes)) as original:
        manifest = Manifest(original.read('AndroidManifest.xml'))
        if attrs(manifest, manifest.elements('application')[0]).get('debuggable', False):
            raise ValueError('Debug payload is unchanged; preparation is only for release profiles')
    work = LAB / 'prepared-payloads' / (original_hash[:20] + '-' + uuid.uuid4().hex[:8])
    work.mkdir(parents=True)
    original_path = work / 'original.apk'
    original_path.write_bytes(original_bytes)
    unsigned = work / 'without-profiles-unaligned.apk'
    unsigned.write_bytes(strip_profiles(original_bytes))
    prepared = work / 'payload.apk'
    run(BT / 'zipalign.exe', '-f', '-P', '16', '4', unsigned, prepared)
    run(BT / 'zipalign.exe', '-c', '-P', '16', '4', prepared, log=work / 'alignment.txt')
    preservation, removed = {}, {}
    with zipfile.ZipFile(original_path) as original, zipfile.ZipFile(prepared) as final:
        if set(original.namelist()) - set(final.namelist()) != PROFILE_ASSETS or set(final.namelist()) - set(original.namelist()):
            raise ValueError('Unexpected prepared payload entry change')
        for name in final.namelist():
            before = original.read(name); after = final.read(name)
            if before != after: raise ValueError('Payload entry bytes changed: ' + name)
            if original.getinfo(name).compress_type != final.getinfo(name).compress_type: raise ValueError('Payload compression changed: ' + name)
            preservation[name] = hashlib.sha256(after).hexdigest()
        for name in sorted(PROFILE_ASSETS):
            removed[name] = {'sha256': hashlib.sha256(original.read(name)).hexdigest(), 'size': original.getinfo(name).file_size}
    report = {'schema': 1, 'operation': 'remove-only-generated-art-profile-assets', 'original_source': str(source_path),
              'frozen_original': str(original_path), 'original_sha256': original_hash,
              'prepared_payload': str(prepared), 'prepared_sha256': sha(prepared), 'removed': removed,
              'preserved_entry_sha256': preservation, 'dex_resources_native_manifest_unchanged': True,
              'feature_change': False, 'signed': False}
    (work / 'preparation.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps({k: v for k, v in report.items() if k != 'preserved_entry_sha256'}, indent=2))
    return prepared


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--payload', type=Path, required=True)
    prepare(parser.parse_args().payload.resolve())
