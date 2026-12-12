"""Check resumed Pod controls and screen-lock simulation on a dedicated, unlocked emulator.

Uses existing debug/test APKs and English UI labels. No Pod is connected or started.
The emulator must have no remembered Pod, active app service, or running instrumentation.
"""

import argparse
from contextlib import ExitStack
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET

from driving_test import APP, ROOT, DrivingFailure, Emulator, cleanup, find_adb, log, start_probe, wait_for


MAIN = f"{APP}/dev.bettertripperpod.MainActivity"
GPS = "Bag / pocket (GPS)"
MAGNETIC = "Mounted phone (magnetic)"
COMPASS = "Show Compass when Maps is idle"
CONSENT = "I’m parked, the phone is secured, and its top edge points forward."
SENSORS = {"acceleration": "0:0:9.81", "gyroscope": "0:0:0", "magnetic-field": "0:35:-40"}
# DebugRoutePlayback starts with Route preview (4s), then Attach to trip 1 (6s).
# Checkpoint 3 therefore cannot be reached with less than 10s of visible-only playback.
INITIAL_CHECKPOINT = (1, 23)
CATCH_UP_CHECKPOINT = 3
CATCH_UP_SECONDS = 4 + 6
SCREEN_LOCK_SECONDS = 12


def private_file_kind(emulator, path):
    quoted = shlex.quote(path)
    return emulator.shell("run-as", APP, "sh", "-c",
                          f"if [ -f {quoted} ]; then echo file; elif [ -e {quoted} ]; then echo other; else echo missing; fi")


def private_bytes(emulator, path):
    # Text-mode ADB helpers strip whitespace; byte-for-byte preference verification must not.
    return subprocess.run(emulator.command_prefix + ["exec-out", "run-as", APP, "cat", path],
                          check=True, capture_output=True, timeout=20).stdout


class DisplayPreferencesBackup:
    """Keep both Android preference files, including their original absence, until verified restore."""

    names = ("pod-display.xml", "pod-display.xml.bak")

    def __init__(self, emulator):
        self.emulator = emulator
        self.directory = f"files/controls-ui-{uuid.uuid4().hex}"
        self.original = {}
        self.complete = False

    def capture(self):
        self.emulator.shell("run-as", APP, "mkdir", "-p", self.directory)
        for name in self.names:
            source = f"shared_prefs/{name}"
            kind = private_file_kind(self.emulator, source)
            if kind not in {"file", "missing"}:
                raise DrivingFailure(f"Unexpected preference path type: {source} ({kind}).")
            self.original[name] = private_bytes(self.emulator, source) if kind == "file" else None
            if kind == "file":
                backup = f"{self.directory}/{name}"
                self.emulator.shell("run-as", APP, "cp", source, backup)
                if private_bytes(self.emulator, backup) != self.original[name]:
                    raise DrivingFailure(f"Could not verify preference backup {backup}.")
        self.complete = True

    def clear_for_test(self):
        if not self.complete:
            raise DrivingFailure("Cannot clear preferences before their complete backup.")
        self.emulator.shell("run-as", APP, "rm", "-f", *(f"shared_prefs/{name}" for name in self.names))

    def restore(self):
        if not self.complete:
            return  # No original file is changed until capture succeeds for both files.
        failures = []
        for name, original in self.original.items():
            try:
                target = f"shared_prefs/{name}"
                if original is None:
                    self.emulator.shell("run-as", APP, "rm", "-f", target)
                    if private_file_kind(self.emulator, target) != "missing":
                        raise DrivingFailure(f"Preference absence was not restored: {target}.")
                else:
                    self.emulator.shell("run-as", APP, "mkdir", "-p", "shared_prefs")
                    self.emulator.shell("run-as", APP, "cp", f"{self.directory}/{name}", target)
                    if private_bytes(self.emulator, target) != original:
                        raise DrivingFailure(f"Preference bytes were not restored: {target}.")
            except (DrivingFailure, OSError, subprocess.SubprocessError) as error:
                failures.append(str(error))
        if failures:
            raise DrivingFailure(f"Preference restore failed; backups retained at {APP}:{self.directory}: " + "; ".join(failures))
        self.emulator.shell("run-as", APP, "rm", "-f", *(f"{self.directory}/{name}" for name in self.names))
        self.emulator.shell("run-as", APP, "rmdir", self.directory)


def sensor(emulator, name, value=None):
    if value is not None:
        emulator.console("sensor", "set", name, value)
        return None
    response = emulator.command("emu", "sensor", "get", name)
    match = re.search(r"=\s*([^\r\n]+)", response)
    if not match or not response.splitlines() or response.splitlines()[-1] != "OK":
        raise DrivingFailure(f"Could not read emulator sensor {name}: {response}")
    return match[1].strip()


class ControlsUi:
    """Only the label lookup and scrolling needed by these two regressions."""

    def __init__(self, emulator):
        self.emulator = emulator
        self.path = f"/data/local/tmp/controls-ui-{uuid.uuid4().hex}.xml"

    def layout(self):
        self.emulator.shell("rm", "-f", self.path)
        self.emulator.shell("uiautomator", "dump", self.path)
        return ET.fromstring(self.emulator.shell("cat", self.path))

    @staticmethod
    def node(tree, label):
        parents = {node: parent for parent in tree.iter() for node in parent}
        for node in tree.iter("node"):
            if label in (node.get("text"), node.get("content-desc")):
                target = node
                while target.get("clickable") != "true" and target in parents:
                    target = parents[target]
                return target if target.get("clickable") == "true" else node
        return None

    def find(self, label):
        for _ in range(3):
            node = self.node(self.layout(), label)
            if node is not None:
                return node
            time.sleep(0.3)
        raise DrivingFailure(f"Could not see {label!r}; use an English, unlocked emulator UI.")

    def reveal(self, label, upward=False):
        for _ in range(10):
            tree = self.layout()
            if self.node(tree, label) is not None:
                return
            bounds = tree.find("node").get("bounds", "")
            _, _, width, height = map(int, re.findall(r"-?\d+", bounds))
            start, end = (0.3, 0.8) if upward else (0.8, 0.3)
            self.emulator.shell("input", "swipe", str(width // 2), str(int(height * start)),
                                str(width // 2), str(int(height * end)), "300")
        raise DrivingFailure(f"Could not scroll to {label!r}.")

    def tap(self, label):
        node = self.find(label)
        if node.get("enabled") != "true":
            raise DrivingFailure(f"Control is disabled: {label}.")
        left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds", "")))
        self.emulator.shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))
        time.sleep(0.3)

    def checked(self, label):
        return self.find(label).get("checked") == "true"

    def back(self):
        self.emulator.key("KEYCODE_BACK")
        time.sleep(0.3)

    def checkpoint(self):
        for node in self.layout().iter("node"):
            match = re.match(r"(\d+) of (\d+)\b", node.get("text", ""))
            if match:
                return int(match[1]), int(match[2])
        raise DrivingFailure("The simulation checkpoint is not visible.")


def require_no_service(emulator):
    services = emulator.shell("dumpsys", "activity", "services", APP)
    if "PodHardwareService" in services or "MockRouteReplayService" in services:
        raise DrivingFailure("Stop the emulator's Pod/replay session before testing; this check must not start either service.")


def require_no_pod_evidence(emulator):
    for name in ("pod-hardware-evidence", "pod-hardware-evidence.bak"):
        if private_file_kind(emulator, f"no_backup/{name}") != "missing":
            raise DrivingFailure("Use a dedicated emulator without remembered Pod evidence or auto-connect opt-ins.")


def restore_preferences(emulator, preferences):
    try:
        emulator.shell("am", "force-stop", APP)
    except (OSError, subprocess.SubprocessError) as error:
        raise DrivingFailure(f"App could not be stopped; preference backups retained at {APP}:{preferences.directory}.") from error
    preferences.restore()


def resumed_controls(emulator, probe, ui):
    emulator.shell("am", "start", "-W", "-f", "0x10008000", "-n", MAIN)
    probe.call("openPodControls")  # Existing controls A must survive below log and B.
    ui.reveal(COMPASS)
    ui.tap(COMPASS)
    ui.reveal(GPS)
    ui.tap(GPS)
    ui.reveal("Ride diagnostics", upward=True)
    ui.tap("Ride diagnostics")
    probe.call("openPodControls")
    ui.reveal("Night")
    ui.tap("Night")
    ui.reveal(MAGNETIC)
    ui.tap(MAGNETIC)
    ui.reveal("Calibrate mount")
    ui.tap("Calibrate mount")
    ui.tap(CONSENT)
    wait_for("stable assisted calibration", lambda: ui.find("Save alignment").get("enabled") == "true", timeout=20)
    ui.tap("Save alignment")
    ui.reveal(COMPASS, upward=True)
    ui.tap(COMPASS)
    ui.back()
    ui.back()
    ui.reveal("Night")
    if not ui.checked("Night"):
        raise DrivingFailure("Older controls retained the previous appearance.")
    ui.reveal(COMPASS)
    if ui.checked(COMPASS):
        raise DrivingFailure("Older controls retained the previous Compass enabled flag.")
    ui.tap(COMPASS)
    ui.reveal(MAGNETIC)
    if not ui.checked(MAGNETIC):
        raise DrivingFailure("Older controls retained the previous Compass source.")
    ui.reveal("Recalibrate mount")
    ui.find("Confirm phone is secured in the calibrated mount")
    require_no_service(emulator)
    log("PASS existing controls A reloaded source, toggle, appearance and saved calibration changed in B")


def verify_simulation_catch_up(before, after, visible_seconds, asleep_seconds):
    if before != INITIAL_CHECKPOINT:
        raise DrivingFailure("Start the lock check at simulation checkpoint 1 of 23; retry on an idle emulator.")
    if not 0 <= visible_seconds < CATCH_UP_SECONDS:
        raise DrivingFailure("Resumed inspection was too slow to prove hidden-time catch-up; retry on an idle emulator.")
    if not asleep_seconds >= SCREEN_LOCK_SECONDS:
        raise DrivingFailure("The confirmed screen-lock interval was too short.")
    if after[1] != INITIAL_CHECKPOINT[1] or not CATCH_UP_CHECKPOINT <= after[0] <= after[1]:
        raise DrivingFailure(f"First resumed snapshot did not include the hidden interval: checkpoint {after[0]} of {after[1]}.")


def screen_lock_simulation(emulator, ui):
    ui.back()
    ui.tap("Tests and diagnostics")
    ui.tap("Driving test")
    started_at = time.monotonic()  # Includes lookup/tap overhead, giving a conservative visible-time upper bound.
    ui.tap("Run simulation")
    before = ui.checkpoint()
    if before != INITIAL_CHECKPOINT:
        raise DrivingFailure("Simulation left checkpoint 1 before locking; retry on an idle emulator.")
    try:
        emulator.key("KEYCODE_SLEEP")
        wait_for("the emulator to sleep", lambda: "mWakefulness=Asleep" in emulator.shell("dumpsys", "power"), timeout=5)
        asleep_at = time.monotonic()
        time.sleep(SCREEN_LOCK_SECONDS)
        if "mWakefulness=Asleep" not in emulator.shell("dumpsys", "power"):
            raise DrivingFailure("Emulator did not remain asleep during the simulation check.")
    finally:
        waking_at = time.monotonic()  # Count all wake/unlock/inspection overhead as visible time.
        emulator.key("KEYCODE_WAKEUP")
        emulator.shell("wm", "dismiss-keyguard")
    after = ui.checkpoint()  # Inspect once: waiting for progress could hide a paused-clock regression.
    inspected_at = time.monotonic()
    verify_simulation_catch_up(before, after, (asleep_at - started_at) + (inspected_at - waking_at), waking_at - asleep_at)
    ui.tap("Pause")
    require_no_service(emulator)
    log(f"PASS first resumed snapshot included screen-lock time: checkpoint {before[0]} -> {after[0]}")


def run(args):
    for apk in (args.apk, args.test_apk):
        if not apk.is_file():
            raise DrivingFailure(f"Missing APK {apk}; build debug and debugAndroidTest APKs first.")
    emulator = Emulator(args.adb, args.serial, args.verbose)
    emulator.check_target()
    if emulator.shell("am", "get-current-user") != "0":
        raise DrivingFailure("Use a dedicated emulator's primary Android user (0).")
    if APP in emulator.shell("dumpsys", "activity", "instrumentation"):
        raise DrivingFailure("Another instrumentation run is active; wait for it to finish.")
    require_no_service(emulator)
    if f"package:{APP}" in emulator.shell("pm", "list", "packages", APP).splitlines():
        require_no_pod_evidence(emulator)
    emulator.install(args.apk)
    emulator.install(args.test_apk)
    require_no_pod_evidence(emulator)
    emulator.shell("am", "force-stop", APP)
    original_sensors = {name: sensor(emulator, name) for name in SENSORS}
    preferences = DisplayPreferencesBackup(emulator)
    ui = ControlsUi(emulator)
    errors = []
    try:
        preferences.capture()
        preferences.clear_for_test()
        for name, value in SENSORS.items():
            sensor(emulator, name, value)
        with ExitStack() as stack:
            probe, _ = start_probe(emulator, stack, errors, notification_access=False)
            resumed_controls(emulator, probe, ui)
            screen_lock_simulation(emulator, ui)
    finally:
        # Probe.close runs first; terminate the app before replacing SharedPreferences files.
        cleanup(restore_preferences, errors, emulator, preferences)
        for name, value in original_sensors.items():
            cleanup(sensor, errors, emulator, name, value)
        cleanup(emulator.shell, errors, "rm", "-f", ui.path)
    if errors:
        raise DrivingFailure("Test cleanup failed: " + "; ".join(errors))
    log("Controls UI checks passed; original preference files and emulator sensors restored.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Dedicated Android emulator serial, e.g. emulator-5556.")
    parser.add_argument("--adb", default=find_adb())
    parser.add_argument("--apk", type=Path, default=ROOT / "app/build/outputs/apk/debug/app-debug.apk")
    parser.add_argument("--test-apk", type=Path, default=ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
    parser.add_argument("--verbose", action="store_true")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("Only an explicitly selected Android emulator is supported.")
    if not args.adb:
        parser.error("Set ANDROID_HOME or pass --adb to locate Android platform-tools.")
    try:
        run(args)
    except (DrivingFailure, OSError, subprocess.SubprocessError, ValueError, ET.ParseError) as error:
        print(f"FAIL {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
