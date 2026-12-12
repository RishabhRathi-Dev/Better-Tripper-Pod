"""Assemble the isolated Pod payload and compiled publisher into pinned Maps.

No device operations. The payload remains a byte-exact private APK asset; its
classes/resources/native libraries are never merged into Maps' namespaces.
"""
from pathlib import Path
import argparse
import hashlib
import json
import os
import re
import struct
import subprocess
import uuid
import zipfile

from axml import Manifest
from manifest import merge, attrs, FACTORY
from compatibility import require_supported

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
LAB = ROOT / '.tooling/maps-rootless'
SDK = ROOT / '.tooling/android-sdk'
BT = SDK / 'build-tools/35.0.0'
J17 = ROOT / '.tooling/jdk17/jdk-17.0.21.1+2/bin'
J21 = LAB / 'packaging/tools/jdk21/jdk-21.0.13.1+2/bin'
MORPHE = LAB / 'packaging/tools/morphe-desktop-2.6.3-all.jar'
MORPHE_SHA = '21f8c7a3f92a809d1d0f1927e6cd132eb3c0b5cc044341f55a3892ae90254628'
ASSET = 'assets/better-tripper-pod/payload.apk'
DEX = re.compile(r'classes(?:\d+)?\.dex')


def sha(path): return hashlib.sha256(path.read_bytes()).hexdigest()


def run(*args, log=None):
    result = subprocess.run(list(map(str, args)), capture_output=True, text=True, encoding='utf-8', errors='replace')
    output = result.stdout + result.stderr
    if log: log.write_text(output, encoding='utf-8')
    if result.returncode: raise RuntimeError(f'Command failed ({result.returncode}): {args[0]}\n{output[-12000:]}')
    return output


def resource_packages(data):
    if data[:4] != b'\x02\x00\x0c\x00': raise ValueError('Unsupported resource table')
    result, at = [], 12
    while at < len(data):
        if at + 8 > len(data): raise ValueError('Truncated resource chunk')
        kind, header, size = struct.unpack_from('<HHI', data, at)
        if header < 8 or size < header or at + size > len(data): raise ValueError('Invalid resource chunk')
        if kind == 0x200: result.append(struct.unpack_from('<I', data, at + 8)[0])
        at += size
    return result


def java_string(value): return json.dumps(value, ensure_ascii=True)


def config(payload, inventory):
    rows = ['{' + java_string(c['kind']) + ', ' + java_string(c['name']) + '}' for c in inventory['components']]
    return '''package dev.bettertripperpod.host;
final class PayloadConfig {
    static final String SHA256 = %s;
    static final long SIZE = %dL;
    static final String ASSET = %s;
    static final String ORIGINAL_FACTORY = %s;
    private static final String[][] COMPONENTS = {%s};
    static boolean isComponent(String kind, String name) {
        for (String[] component : COMPONENTS) if (kind.equals(component[0]) && name.equals(component[1])) return true;
        return false;
    }
}
''' % (java_string(sha(payload)), payload.stat().st_size, java_string(ASSET), java_string(inventory['original_factory']), ',\n'.join(rows))


def build(baseline, expected_sha, payload, output):
    if sha(baseline) != expected_sha: raise ValueError('Baseline hash mismatch')
    compatibility = require_supported(baseline)
    if sha(MORPHE) != MORPHE_SHA: raise ValueError('DEX tool hash mismatch')
    baseline_evidence = None
    baseline_report_path = baseline.with_suffix('.provenance.json')
    if baseline_report_path.is_file():
        baseline_report = json.loads(baseline_report_path.read_text(encoding='utf-8'))
        if baseline_report.get('apk_sha256') != expected_sha:
            raise ValueError('Baseline provenance does not match APK')
        baseline_evidence = {'report': str(baseline_report_path), 'report_sha256': sha(baseline_report_path),
            'variant': baseline_report.get('variant'), 'parent_provenance': baseline_report.get('parent_provenance'),
            'original_sha256': baseline_report.get('original_sha256'),
            'corrected_header_writes': baseline_report.get('corrected_header_writes')}
    payload_source = payload
    payload_bytes = payload.read_bytes()
    payload_hash = hashlib.sha256(payload_bytes).hexdigest()
    preparation = None
    preparation_path = payload.parent / 'preparation.json'
    if preparation_path.is_file():
        preparation = json.loads(preparation_path.read_text(encoding='utf-8'))
        if preparation.get('prepared_sha256') != payload_hash or set(preparation.get('removed', {})) != {'assets/dexopt/baseline.prof', 'assets/dexopt/baseline.profm'}:
            raise ValueError('Payload preparation report does not match donor')
    # Keep every build's evidence and prevent removed helper classes leaking in
    # from a previous javac/D8 directory for the same payload.
    key = payload_hash[:16] + '-' + expected_sha[:12] + '-' + uuid.uuid4().hex[:8]
    work = LAB / 'integration-build' / key
    for name in ('classes', 'dex', 'tool', 'patched-dex'): (work / name).mkdir(parents=True, exist_ok=True)
    # Gradle may rebuild the source path while helpers compile. Freeze exactly
    # one input before parsing, hashing, generating constants or embedding it.
    payload = work / 'payload.apk'
    payload.write_bytes(payload_bytes)
    with zipfile.ZipFile(baseline) as host, zipfile.ZipFile(payload) as pod:
        if resource_packages(pod.read('resources.arsc')) != [0x80]: raise ValueError('Payload must use only resource package 0x80')
        payload_manifest = Manifest(pod.read('AndroidManifest.xml'))
        payload_app = attrs(payload_manifest, payload_manifest.elements('application')[0])
        debug = bool(payload_app.get('debuggable', False))
        if ASSET in host.namelist(): raise ValueError('Already embedded baseline')
        overlaps = set(n for n in pod.namelist() if n.startswith('assets/')) & set(host.namelist())
        if overlaps: raise ValueError('Payload assets would shadow Maps assets: ' + repr(sorted(overlaps)))
        native = [entry for entry in pod.infolist() if entry.filename.startswith('lib/') and entry.filename.endswith('.so')]
        if not native or any(entry.compress_type != zipfile.ZIP_STORED for entry in native):
            raise ValueError('Payload native libraries must be directly loadable, uncompressed APK entries')
        manifest_bytes, inventory = merge(host.read('AndroidManifest.xml'), pod.read('AndroidManifest.xml'))
        manifest = Manifest(manifest_bytes)
        manifest.set_attribute('application', 'debuggable', debug, kind='bool')
        manifest_bytes = manifest.to_bytes()
    generated = work / 'PayloadConfig.java'
    generated.write_text(config(payload, inventory), encoding='utf-8')
    run(J21 / 'javac.exe', '-cp', MORPHE, '-d', work / 'tool', HERE / 'tool/InspectPayload.java')
    run(J21 / 'java.exe', '-Xmx768m', '-XX:+UseSerialGC', '-cp', os.pathsep.join(map(str, [work / 'tool', MORPHE])), 'InspectPayload', payload,
        *[c['name'] for c in inventory['components']], log=work / 'payload-validation.log')
    sources = sorted((HERE / 'runtime').rglob('*.java')) + [generated]
    run(J17 / 'javac.exe', '-source', '8', '-target', '8', '-Xlint:-options', '-encoding', 'UTF-8',
        '-cp', SDK / 'platforms/android-36/android.jar', '-d', work / 'classes', *sources, log=work / 'compile.log')
    run(J17 / 'java.exe', '-Xmx512m', '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8', '--min-api', '31',
        '--lib', SDK / 'platforms/android-36/android.jar', '--output', work / 'dex',
        *sorted((work / 'classes').rglob('*.class')), log=work / 'd8.log')
    run(J21 / 'javac.exe', '-cp', MORPHE, '-d', work / 'tool', HERE / 'tool/InjectBridge.java')
    injection = run(J21 / 'java.exe', '-Xmx768m', '-XX:+UseSerialGC', '-cp', os.pathsep.join(map(str, [work / 'tool', MORPHE])),
        'InjectBridge', baseline, work / 'patched-dex', work / 'dex/classes.dex', log=work / 'injection.log')
    unsigned = work / 'unsigned.apk'
    with zipfile.ZipFile(baseline) as host, zipfile.ZipFile(unsigned, 'w') as target:
        dex_names = [n for n in host.namelist() if DEX.fullmatch(n)]
        helper_number = max(int(re.search(r'\d+', n)[0]) if re.search(r'\d+', n) else 1 for n in dex_names) + 1
        changed = []
        for entry in host.infolist():
            name = entry.filename
            if name.upper().startswith('META-INF/') and name.upper().endswith(('.RSA', '.DSA', '.EC', '.SF', 'MANIFEST.MF')): continue
            replacement = work / 'patched-dex' / name
            if name == 'AndroidManifest.xml': target.writestr(entry, manifest_bytes)
            elif DEX.fullmatch(name) and replacement.is_file():
                target.writestr(entry, replacement.read_bytes()); changed.append(name)
            else: target.writestr(entry, host.read(entry))
        helper = f'classes{helper_number}.dex'
        target.write(work / 'dex/classes.dex', helper, compress_type=zipfile.ZIP_DEFLATED)
        target.write(payload, ASSET, compress_type=zipfile.ZIP_STORED)
    if set(changed) != {'classes2.dex', 'classes6.dex'}: raise ValueError('Unexpected Maps DEX change set')
    output.parent.mkdir(parents=True, exist_ok=True)
    run(BT / 'zipalign.exe', '-f', '-P', '16', '4', unsigned, output)
    signer = [J17 / 'java.exe', '-jar', BT / 'lib/apksigner.jar']
    run(*signer, 'sign', '--ks', LAB / 'keys/rootless-lab.p12', '--ks-type', 'PKCS12', '--ks-key-alias', 'rootless-lab',
        '--ks-pass', 'pass:rootlesslab', '--key-pass', 'pass:rootlesslab', output)
    run(*signer, 'verify', '--verbose', '--print-certs', output, log=work / 'signature.log')
    run(BT / 'zipalign.exe', '-c', '-P', '16', '4', output, log=work / 'alignment.log')
    run(BT / 'aapt2.exe', 'dump', 'xmltree', output, '--file', 'AndroidManifest.xml', log=work / 'manifest.txt')
    preserved = 0
    if sha(baseline) != expected_sha: raise ValueError('Baseline changed during assembly')
    with zipfile.ZipFile(baseline) as host, zipfile.ZipFile(output) as final:
        if final.read(ASSET) != payload.read_bytes(): raise ValueError('Nested payload changed')
        for name in host.namelist():
            if name in changed or name == 'AndroidManifest.xml' or name.startswith('META-INF/'): continue
            if host.read(name) != final.read(name): raise ValueError('Unexpected host mutation: ' + name)
            preserved += 1
    report = {'schema': 1, 'architecture': 'isolated-in-process-apk-payload', 'package': 'app.bettertripper.android.apps.maps',
        'profile': compatibility['profile'], 'baseline_sha256': expected_sha, 'payload_sha256': sha(payload), 'apk_sha256': sha(output),
        'baseline_compatibility': compatibility,
        'baseline_provenance': baseline_evidence,
        'payload_asset': ASSET, 'payload_size': payload.stat().st_size, 'payload_resource_package': '0x80',
        'frozen_payload': str(payload), 'payload_source': str(payload_source),
        'payload_preparation': None if preparation is None else {'report': str(preparation_path), 'report_sha256': sha(preparation_path),
            'original_sha256': preparation['original_sha256'], 'prepared_sha256': payload_hash, 'removed': preparation['removed']},
        'payload_debuggable': debug, 'factory': FACTORY, 'modified_maps_dex': changed, 'helper_dex': helper,
        'preserved_host_entries': preserved, 'manifest': inventory,
        'sources': {str(p.relative_to(ROOT)): sha(p) for p in sorted(HERE.rglob('*')) if p.is_file() and p.suffix in ('.py', '.java')},
        'compatibility_profiles': {str(p.relative_to(ROOT)): sha(p) for p in sorted((HERE / 'profiles').glob('*.json'))},
        'official_gms_routes_preserved': True, 'no_frida': True, 'root_required': False,
        'same_package': True, 'same_process': True, 'runtime_validated': False, 'phone_ready': False}
    output.with_suffix('.provenance.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(injection.strip())
    print(json.dumps({k: v for k, v in report.items() if k not in ('sources', 'manifest')}, indent=2))
    return report


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', type=Path, required=True)
    parser.add_argument('--baseline-sha256', required=True)
    parser.add_argument('--payload', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    build(args.baseline.resolve(), args.baseline_sha256, args.payload.resolve(), args.output.resolve())
