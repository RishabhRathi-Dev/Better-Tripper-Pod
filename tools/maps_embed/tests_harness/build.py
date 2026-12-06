"""Build a separate, lab-signed instrumentation APK. Never talks to a device."""
from pathlib import Path
import argparse
import hashlib
import json
import subprocess
import uuid
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
LAB = ROOT / '.tooling/maps-rootless'
SDK = ROOT / '.tooling/android-sdk'
BT = SDK / 'build-tools/35.0.0'
JDK = ROOT / '.tooling/jdk17/jdk-17.0.21.1+2/bin'


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(*args):
    result = subprocess.run(list(map(str, args)), capture_output=True, text=True, encoding='utf-8', errors='replace')
    if result.returncode:
        raise RuntimeError(result.stdout + result.stderr)
    return result.stdout + result.stderr


def build(output):
    if output.exists():
        raise ValueError('Preserve existing test artifacts; choose a new output name')
    work = LAB / 'instrumentation-build' / uuid.uuid4().hex
    for child in ('classes', 'dex'):
        (work / child).mkdir(parents=True)
    android = SDK / 'platforms/android-36/android.jar'
    source = HERE / 'EmbeddedAcceptance.java'
    (work / 'javac.txt').write_text(run(JDK / 'javac.exe', '-J-Xmx256m', '-source', '8', '-target', '8', '-Xlint:-options',
        '-encoding', 'UTF-8', '-cp', android, '-d', work / 'classes', source), encoding='utf-8')
    (work / 'd8.txt').write_text(run(JDK / 'java.exe', '-Xmx256m', '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8',
        '--min-api', '31', '--lib', android, '--output', work / 'dex', *sorted((work / 'classes').rglob('*.class'))), encoding='utf-8')
    unsigned = work / 'unsigned.apk'
    run(BT / 'aapt2.exe', 'link', '-I', android, '--manifest', HERE / 'AndroidManifest.xml', '-o', unsigned)
    with zipfile.ZipFile(unsigned, 'a') as apk:
        apk.write(work / 'dex/classes.dex', 'classes.dex', compress_type=zipfile.ZIP_DEFLATED)
    output.parent.mkdir(parents=True, exist_ok=True)
    run(BT / 'zipalign.exe', '-f', '4', unsigned, output)
    signer = [JDK / 'java.exe', '-Xmx128m', '-jar', BT / 'lib/apksigner.jar']
    run(*signer, 'sign', '--ks', LAB / 'keys/rootless-lab.p12', '--ks-type', 'PKCS12',
        '--ks-key-alias', 'rootless-lab', '--ks-pass', 'pass:rootlesslab', '--key-pass', 'pass:rootlesslab', output)
    (work / 'signature.txt').write_text(run(*signer, 'verify', '--verbose', '--print-certs', output), encoding='utf-8')
    (work / 'manifest.txt').write_text(run(BT / 'aapt2.exe', 'dump', 'xmltree', output, '--file', 'AndroidManifest.xml'), encoding='utf-8')
    provenance = {'schema': 1, 'kind': 'synthetic-in-process-acceptance-instrumentation',
        'target': 'app.bettertripper.android.apps.maps', 'apk': str(output), 'sha256': sha(output),
        'sources': {str(path.relative_to(ROOT)): sha(path) for path in sorted(HERE.iterdir()) if path.suffix in ('.py', '.java', '.xml', '.md')},
        'work': str(work), 'device_operations': False}
    output.with_suffix('.json').write_text(json.dumps(provenance, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(provenance, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    build(parser.parse_args().output.resolve())
