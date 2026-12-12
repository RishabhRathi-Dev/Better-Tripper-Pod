"""Production source regressions, discoverable without proprietary APKs or Android tools."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]


def java_tools():
    suffix = '.exe' if os.name == 'nt' else ''
    candidates = [ROOT / '.tooling/jdk17/jdk-17.0.21.1+2/bin']
    if os.environ.get('JAVA_HOME'):
        candidates.append(Path(os.environ['JAVA_HOME']) / 'bin')
    for directory in candidates:
        javac, java = directory / ('javac' + suffix), directory / ('java' + suffix)
        if javac.is_file() and java.is_file():
            return str(javac), str(java)
    javac, java = shutil.which('javac'), shutil.which('java')
    return (javac, java) if javac and java else None


class NativeIdleBootstrapTests(unittest.TestCase):
    def run_java_boundary(self, class_name, sources, expected):
        executables = java_tools()
        if executables is None:
            self.skipTest('A JDK with javac and java is required')
        javac, java = executables
        # Keep compiler output in the checkout: desktop sandboxes can expose a
        # Python temp directory that the separate Java process cannot write.
        temporary_root = ROOT / '.tooling/maps-embed-host-tests'
        temporary_root.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix='native-idle-', dir=temporary_root) as directory:
            commands = [
                [javac, '-source', '8', '-target', '8', '-Xlint:-options', '-d', directory, *map(str, sources)],
                [java, '-cp', directory, 'dev.bettertripperpod.bridge.' + class_name],
            ]
            for command in commands:
                result = subprocess.run(command, capture_output=True, text=True, encoding='utf-8', errors='replace')
                self.assertEqual(0, result.returncode, result.stdout + result.stderr)
            self.assertIn(expected, result.stdout)

    def test_existing_manager_reads_and_callback_races(self):
        self.run_java_boundary('NativeIdleBootstrapTest', [
            HERE / 'runtime/dev/bettertripperpod/bridge/NativeIdleBootstrap.java',
            HERE / 'tests/NativeIdleBootstrapTest.java', HERE / 'tests/NativeIdleFixtures.java',
        ], 'NativeIdleBootstrap: 41 assertions passed')

    def test_atomic_enqueue_order_age_and_rejection(self):
        self.run_java_boundary('NativePublisherDispatchTest', [
            HERE / 'runtime/dev/bettertripperpod/bridge/NativePublisherDispatch.java',
            HERE / 'tests/NativePublisherDispatchTest.java',
        ], 'NativePublisherDispatch: 22 assertions passed')

    def test_following_extraction_failure_preserves_current(self):
        self.run_java_boundary('NativeStepPairTest', [
            HERE / 'runtime/dev/bettertripperpod/bridge/NativeStepPair.java',
            HERE / 'tests/NativeStepPairTest.java',
        ], 'NativeStepPair: 15 assertions passed')


if __name__ == '__main__':
    unittest.main()
