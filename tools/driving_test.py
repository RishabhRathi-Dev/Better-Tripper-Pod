"""Check the integrated debug build on the dedicated rootless Maps emulator.

The native run reuses the developer-only tests_harness instrumentation already
on the lab AVD. This tool never installs an APK or grants app permissions.
For the in-app simulation alone use controls_ui_test.py.
"""

import argparse
from contextlib import ExitStack
import json
import math
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import time

from driving_routes import ROOT, load_route, scheduled_fixes
from driving_profile import battery_deltas, parse_battery_snapshot
from maps_embed.tests_harness.summarize_stream import summarize


APP = "app.bettertripper.android.apps.maps"
LAUNCHER = f"{APP}/com.google.android.maps.MapsActivity"
LAUNCH_INTENT = ("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", APP)
SERIAL = "emulator-5560"
HARNESS = "dev.bettertripperpod.embeddedtest/.EmbeddedAcceptance"
KNOTS_PER_MPS = 3600 / 1852


class DrivingFailure(RuntimeError):
    pass


def log(message):
    print(message, flush=True)


def wait_for(description, test, timeout=20):
    limit = time.monotonic() + timeout
    while True:
        outcome = test()
        if outcome:
            return outcome
        if time.monotonic() >= limit:
            raise DrivingFailure(f"Timed out waiting for {description}.")
        time.sleep(0.8)


class Emulator:
    def __init__(self, adb, serial, verbose):
        self.command_prefix = [adb, "-s", serial]
        self.verbose = verbose

    def command(self, *args, timeout=20):
        command = self.command_prefix + list(args)
        if self.verbose:
            log(subprocess.list2cmdline(command))
        return subprocess.run(
            command, check=True, capture_output=True, encoding="utf-8", errors="replace", timeout=timeout,
        ).stdout.strip()

    def shell(self, *args, timeout=20):
        return self.command("shell", shlex.join(args), timeout=timeout)

    def console(self, *args):
        reply = self.command("emu", *args)
        if not reply.splitlines() or reply.splitlines()[-1] != "OK":
            raise DrivingFailure(f"Emulator console rejected {' '.join(args[:2])}.")

    def fix(self, position, speed=0, altitude=0):
        longitude, latitude = position
        self.console(
            "geo", "fix", f"{longitude:.8f}", f"{latitude:.8f}", str(altitude), "8", f"{speed * KNOTS_PER_MPS:.3f}",
        )

    def key(self, key):
        self.shell("input", "keyevent", key)

    def check_target(self):
        if (self.command_prefix[-1] != SERIAL or self.shell("getprop", "ro.boot.qemu") != "1"
                or self.command("emu", "avd", "name").split() != ["BetterTripperRootlessLab", "OK"]
                or self.shell("getprop", "ro.build.type") != "user"
                or not self.shell("id").startswith("uid=2000(shell)")
                or self.shell("am", "get-current-user") != "0"):
            raise DrivingFailure("Use the dedicated rootless Maps test emulator and its primary user.")
        if "mWakefulness=Awake" not in self.shell("dumpsys", "power"):
            raise DrivingFailure("Wake and unlock the emulator before running the test.")
        launchers = self.shell("cmd", "package", "query-activities", "--components", *LAUNCH_INTENT)
        if launchers.splitlines() != [LAUNCHER]:
            raise DrivingFailure("Expected exactly one Maps launcher in the integrated app.")
        package = self.shell("dumpsys", "package", APP)
        if "versionName=11.129.0103" not in package or "DEBUGGABLE" not in package:
            raise DrivingFailure("Install the supported integrated Maps debug build on the test emulator.")
        for permission in ("BLUETOOTH_CONNECT", "BLUETOOTH_SCAN"):
            if f"android.permission.{permission}: granted=false" not in package:
                raise DrivingFailure("The emulator must have Bluetooth scan and connect denied.")
        if APP in self.shell("dumpsys", "activity", "instrumentation"):
            raise DrivingFailure("Wait for the current instrumentation run to finish.")
        self.require_no_service()
        for name in ("pod-hardware-evidence", "bench-pod"):
            path = f"no_backup/better-tripper-pod.{name}"
            check = f"if [ -e {path} ] || [ -e {path}.bak ]; then echo present; else echo absent; fi"
            if self.shell("run-as", APP, "sh", "-c", check) != "absent":
                raise DrivingFailure("The test emulator must not have remembered Pod records.")

    def require_no_service(self):
        services = self.shell("dumpsys", "activity", "services", APP)
        if "PodHardwareService" in services or "MockRouteReplayService" in services:
            raise DrivingFailure("Stop all Pod and GPS replay sessions before testing.")

    def baseline(self, configured):
        dump = self.shell("dumpsys", "location")
        if "last mock location=Location[" in dump:
            raise DrivingFailure("Stop the app’s mock GPS replay before testing emulator GPS.")
        if configured is not None:
            latitude, longitude, altitude = configured
            if not (-90 <= latitude <= 90 and -180 <= longitude <= 180 and math.isfinite(altitude)):
                raise DrivingFailure("Invalid restore position.")
            return (longitude, latitude), altitude
        fix = re.search(r"last location=Location\[gps (-?[\d.]+),(-?[\d.]+)[^\n]*", dump)
        if fix is None:
            raise DrivingFailure(
                "No original emulator GPS fix was available. Seed one in Extended controls or pass "
                "--restore-position LATITUDE LONGITUDE ALTITUDE."
            )
        altitude = re.search(r"\balt=(-?[\d.]+)", fix[0])
        return (float(fix[2]), float(fix[1])), float(altitude[1]) if altitude else 0

    def drive(self, route, start, end, hold=5):
        if end is None:
            end = route.length_m
        log(f"Emulator GPS {start:.0f} to {end:.0f} m, hold {hold:g} s")
        begin = time.monotonic()
        for elapsed, offset, speed in scheduled_fixes(start, end, speed=10, hold=hold):
            time.sleep(max(0, begin + elapsed - time.monotonic()))
            self.fix(route.position_at(offset), speed)


def default_network_absent(emulator):
    dump = emulator.shell("dumpsys", "connectivity", timeout=6)
    return any(line.strip() == "Active default network: none" for line in dump.splitlines())


def global_setting(emulator, key):
    return emulator.shell("settings", "get", "global", key, timeout=6)


def restore_network_switch(emulator, service, key, value):
    emulator.shell("svc", service, "enable" if value == "1" else "disable", timeout=6)
    wait_for(f"the original {key} setting", lambda: global_setting(emulator, key) == value, timeout=10)


def prepare_offline_network(emulator, stack, errors):
    airplane = global_setting(emulator, "airplane_mode_on")
    modem = emulator.shell("getprop", "persist.radio.multisim.config", timeout=6)
    if airplane not in {"0", "null"} or modem not in {"", "ssss"}:
        raise DrivingFailure("Offline-start verification needs the dedicated single-SIM emulator with airplane mode off.")
    switches = [("data", "mobile_data"), ("wifi", "wifi_on")]
    original = {key: global_setting(emulator, key) for _, key in switches}
    if any(value not in {"0", "1"} for value in original.values()):
        raise DrivingFailure("Could not record restorable Wi-Fi and mobile data switch settings.")

    for service, key in switches:
        if original[key] == "1":
            stack.callback(cleanup, restore_network_switch, errors, emulator, service, key, original[key])
            emulator.shell("svc", service, "disable", timeout=6)
    wait_for(
        "Wi-Fi and mobile data to be off with no default network",
        lambda: all(global_setting(emulator, key) == "0" for _, key in switches) and default_network_absent(emulator),
        timeout=16,
    )


def check_guidance(path):
    """Require a single attachment to follow the first two real Sunset turns."""
    report = summarize(path)
    if (not report["complete"] or not report["instrumentation_success"] or report["invariant_failures"]
            or report["max_capture_errors"] or report["max_dropped_publications"]):
        raise DrivingFailure(f"Native Maps stream check failed: {report}")
    expected = ["RIGHT", "LEFT"]
    generation = None
    for line in path.read_text(encoding="utf-8").splitlines():
        if "native_stream_sample=" not in line:
            continue
        sample = json.loads(line.split("native_stream_sample=", 1)[1])
        source, consumer = sample["wire"], sample["consumer"]
        if consumer["sourceSequence"] != source["sequence"] or consumer["phase"] != "GUIDING":
            continue
        step = source.get("current") or {}
        if step.get("drawable") != "ic_turn_right":
            continue
        turn = "LEFT" if step["mirrored"] else "RIGHT"
        if consumer["current"] != turn or consumer["meters"] != math.floor(source["metersToCurrent"] + 0.5):
            raise DrivingFailure("Pod turn or step distance differs from the native Maps observation.")
        if consumer["generation"] is None or generation is not None and generation != consumer["generation"]:
            raise DrivingFailure("Attachment changed between turns.")
        generation = consumer["generation"]
        if expected and turn == expected[0]:
            expected.pop(0)
    if expected:
        raise DrivingFailure(f"No matching native {expected[0]} turn was sampled on the public route.")
    return report


def battery_snapshot(emulator):
    try:
        result = emulator.shell("cmd", "package", "list", "packages", "-U", APP, timeout=6)
        uid = re.search(rf"^package:{re.escape(APP)} uid:(\d+)$", result, re.MULTILINE)
        if uid:
            return parse_battery_snapshot(emulator.shell("dumpsys", "batterystats", "-c", APP, timeout=6), uid[1])
    except (OSError, subprocess.SubprocessError):
        return None


def run(args):
    emulator = Emulator(args.adb, args.serial, args.verbose)
    emulator.check_target()
    instruments = emulator.shell("pm", "list", "instrumentation").splitlines()
    if f"instrumentation:{HARNESS} (target={APP})" not in instruments:
        raise DrivingFailure("The lab's native stream harness is required. See tools/maps_embed/tests_harness.")
    position, altitude = emulator.baseline(args.restore_position)
    route = load_route("direct")
    errors = []
    with ExitStack() as stack:
        if args.offline_start:
            prepare_offline_network(emulator, stack, errors)
        stack.callback(cleanup, emulator.fix, errors, position, 0, altitude)
        stack.callback(cleanup, emulator.shell, errors, "am", "force-stop", APP)
        emulator.fix(route.position_at(0))
        if args.profile:
            before = battery_snapshot(emulator)
        directory = stack.enter_context(tempfile.TemporaryDirectory())
        path = Path(directory) / "native-stream.txt"
        command = emulator.command_prefix + [
            "shell", "am", "instrument", "-w", "-e", "mode", "native-stream-audit",
            "-e", "seconds", "65", "-e", "attach", "next" if args.next_trip else "true", HARNESS,
        ]
        with path.open("wb") as output, subprocess.Popen(command, stdout=output, stderr=subprocess.STDOUT) as process:
            try:
                # The next-trip path opens Maps, waits for idle and goes via Pod controls.
                emulator.drive(route, 0, 0, hold=17 if args.next_trip else 12)
                if process.poll() is not None:
                    for line in path.read_text(encoding="utf-8").splitlines():
                        if line.startswith("FAIL"):
                            log(line[:250])
                    raise DrivingFailure("The native harness ended before departure. Check the lab setup.")
                emulator.drive(route, 0, 350, hold=5)
                if process.wait(timeout=55):
                    raise DrivingFailure("Native stream instrumentation failed.")
            finally:
                if process.poll() is None:
                    process.terminate()
        if args.offline_start and not default_network_absent(emulator):
            raise DrivingFailure("The emulator network returned during the offline drive.")
        report = check_guidance(path)
        emulator.require_no_service()
        mode = "next-trip preview" if args.next_trip else "current trip"
        log(f"PASS native Maps right and left turns ({mode}) with {report['consumer_sequence_matched']} matched samples")
        if args.profile:
            log("PROFILE " + json.dumps({
                "package": APP, "samples": report["samples"], "sampled_duration_ms": report["sampled_duration_ms"],
                "battery": battery_deltas(before, battery_snapshot(emulator)),
            }, sort_keys=True))
    if errors:
        raise DrivingFailure("Emulator cleanup failed: " + "; ".join(errors))


def cleanup(action, errors, *args):
    try:
        action(*args)
    except (DrivingFailure, OSError, subprocess.SubprocessError, ValueError) as error:
        errors.append(str(error))
        print(f"Cleanup failed: {error}", file=sys.stderr)


def find_adb():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    executable = "adb.exe" if os.name == "nt" else "adb"
    for directory in (Path(sdk) if sdk else None, ROOT / ".tooling/android-sdk"):
        if directory is not None and (candidate := directory / "platform-tools" / executable).is_file():
            return str(candidate)
    return shutil.which("adb")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, choices=[SERIAL])
    parser.add_argument("--adb", default=find_adb())
    parser.add_argument("--profile", action="store_true", help="Report sampled duration and integrated app battery deltas.")
    parser.add_argument("--next-trip", action="store_true", help="Request a preview while idle, then start directions from Pod controls.")
    parser.add_argument("--offline-start", action="store_true", help="Use a downloaded area with Wi-Fi and data off.")
    parser.add_argument("--restore-position", nargs=3, type=float, metavar=("LATITUDE", "LONGITUDE", "ALTITUDE"))
    parser.add_argument("--verbose", action="store_true", help="Show every emulator command.")
    args = parser.parse_args()
    if not args.adb:
        parser.error("Set ANDROID_HOME or pass --adb to locate Android platform-tools.")
    try:
        run(args)
    except (DrivingFailure, OSError, subprocess.SubprocessError, KeyError, ValueError) as error:
        print(f"FAIL {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
