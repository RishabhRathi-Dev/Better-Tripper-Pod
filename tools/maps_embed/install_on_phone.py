"""Transfer and install a signed Better Tripper Maps APK over ADB."""

import argparse
import hashlib
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import sys
from uuid import uuid4


PACKAGE = 'app.bettertripper.android.apps.maps'
LOCAL_ADB = (Path(__file__).resolve().parents[2] / '.tooling/android-sdk/platform-tools' /
             ('adb.exe' if os.name == 'nt' else 'adb'))


def run_adb(adb, *args, timeout=20):
    try:
        result = subprocess.run([adb, *args], capture_output=True, text=True,
                                encoding='utf-8', errors='replace', timeout=timeout)
    except subprocess.TimeoutExpired as exc:
        raise RuntimeError(f'ADB timed out after {timeout} seconds: {shlex.join(args)}') from exc
    if result.returncode:
        detail = '\n'.join(part.strip() for part in (result.stdout, result.stderr) if part.strip())
        raise RuntimeError(f'ADB failed (exit {result.returncode}): {shlex.join(args)}'
                           + (f'\n{detail}' if detail else ''))
    return result.stdout.strip()


def verify_device_file(adb, serial, path, expected_hash):
    checksum = run_adb(adb, '-s', serial, 'shell', 'sha256sum', shlex.quote(path)).split(maxsplit=1)
    actual_hash = checksum[0].lower() if checksum else ''
    if actual_hash != expected_hash:
        raise RuntimeError(f'Checksum mismatch for {path}\nExpected {expected_hash}\n'
                           f'Got {actual_hash or "no checksum"}')


def install(adb, selector, apk, expected_hash=None):
    if apk.suffix.lower() != '.apk' or not apk.is_file():
        raise ValueError(f'Expected an existing APK file: {apk}')
    with apk.open('rb') as source:
        apk_hash = hashlib.file_digest(source, 'sha256').hexdigest()
    if expected_hash is not None and apk_hash != expected_hash.lower():
        raise ValueError(f'Local APK checksum mismatch\nExpected {expected_hash}\nGot {apk_hash}')

    # Pin the selected device for all subsequent commands, including cleanup.
    serial = run_adb(adb, *selector, 'get-serialno')
    if not serial or serial == 'unknown' or len(serial.split()) != 1:
        raise RuntimeError('Could not identify the target device. Run adb devices -l and retry.')
    staged = f'/data/local/tmp/better-tripper-{uuid4().hex}.apk'
    try:
        print(f'Transferring {apk.name} to {serial} without compression.', flush=True)
        run_adb(adb, '-s', serial, 'push', '-Z', str(apk), staged, timeout=180)
        verify_device_file(adb, serial, staged, apk_hash)

        print(f'Installing {PACKAGE} in place on {serial}.', flush=True)
        result = run_adb(adb, '-s', serial, 'shell', 'pm', 'install', '-r', '--pkg', PACKAGE,
                         staged, timeout=120)
        if result != 'Success':
            raise RuntimeError(f'Package Manager did not report success: {result or "no output"}')

        package_paths = run_adb(adb, '-s', serial, 'shell', 'pm', 'path', PACKAGE).splitlines()
        base_apks = [line.removeprefix('package:') for line in package_paths
                     if line.startswith('package:/') and line.endswith('/base.apk')]
        if len(base_apks) != 1:
            raise RuntimeError(f'Could not identify the installed base APK for {PACKAGE}')
        verify_device_file(adb, serial, base_apks[0], apk_hash)
    finally:
        try:
            run_adb(adb, '-s', serial, 'shell', 'rm', '-f', staged, timeout=10)
        except (OSError, RuntimeError) as exc:
            print(f'Could not delete temporary APK {staged} from {serial}. {exc}', file=sys.stderr)

    print(f'Installed and verified {PACKAGE}\nSHA-256 {apk_hash}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path, help='signed, integrated Better Tripper Maps APK')
    parser.add_argument('-s', '--serial', help='target ADB serial (default: the sole USB device)')
    parser.add_argument('--adb', help='explicit path to adb (default: local SDK or PATH)')
    parser.add_argument('--sha256', help='expected SHA-256 of the APK')
    args = parser.parse_args()
    adb = args.adb or (str(LOCAL_ADB) if LOCAL_ADB.is_file() else shutil.which('adb'))
    if not adb:
        parser.error('adb was not found. Pass --adb or add Android platform-tools to PATH.')
    selector = ('-s', args.serial) if args.serial else ('-d',)
    try:
        install(adb, selector, args.apk.resolve(), args.sha256)
    except (OSError, RuntimeError, ValueError) as exc:
        print(f'Install failed: {exc}', file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print('Install interrupted.', file=sys.stderr)
        return 130
    return 0


if __name__ == '__main__':
    sys.exit(main())
