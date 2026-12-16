"""Check Maps and Pod navigation and simulation on the dedicated, unlocked lab emulator.

Uses only the installed integrated debug app and English labels. The optional
developer instrumentation harness is not required for this check.
"""

import argparse
import re
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET

from driving_test import APP, LAUNCH_INTENT, SERIAL, DrivingFailure, Emulator, find_adb, log, wait_for


# DebugRoutePlayback starts with Route preview (4s), then Attach to trip 1 (6s).
# Checkpoint 3 therefore cannot be reached with less than 10s of visible-only playback.
INITIAL_CHECKPOINT = (1, 23)
CATCH_UP_CHECKPOINT = 3
CATCH_UP_SECONDS = 4 + 6
SCREEN_LOCK_SECONDS = 12


class ControlsUi:
    """Only the label lookup and scrolling needed by these two regressions."""

    def __init__(self, emulator):
        self.emulator = emulator
        self.path = f"/data/local/tmp/controls-ui-{uuid.uuid4().hex}.xml"

    def layout(self):
        self.emulator.shell("rm", "-f", self.path)
        # While Maps hands focus to Compose, Android can return success with
        # a null accessibility root and no XML. Never reuse the prior screen.
        for _ in range(3):
            result = self.emulator.shell("uiautomator", "dump", self.path)
            if self.path in result:
                break
            time.sleep(0.5)
        else:
            raise DrivingFailure("Could not inspect the current Maps screen.")
        tree = ET.fromstring(self.emulator.shell("cat", self.path))
        root = tree.find("node")
        if root is None or root.get("package") != APP:
            raise DrivingFailure("The integrated Maps app is not in the foreground.")
        return tree

    @staticmethod
    def node(tree, label):
        parents = {node: parent for parent in tree.iter() for node in parent}
        for node in tree.iter("node"):
            if node.get("package") == APP and label in (node.get("text"), node.get("content-desc")):
                target = node
                while target.get("clickable") != "true" and target in parents:
                    target = parents[target]
                return target if target.get("clickable") == "true" else node
        return None

    def find(self, label):
        for _ in range(5):
            node = self.node(self.layout(), label)
            if node is not None:
                return node
            time.sleep(0.3)
        raise DrivingFailure(f"Could not see {label!r}; use an English, unlocked emulator UI.")

    def reveal(self, label):
        for _ in range(10):
            tree = self.layout()
            if self.node(tree, label) is not None:
                return
            bounds = tree.find("node").get("bounds", "")
            _, _, width, height = map(int, re.findall(r"-?\d+", bounds))
            self.emulator.shell("input", "swipe", str(width // 2), str(int(height * 0.8)),
                                str(width // 2), str(int(height * 0.3)), "300")
        raise DrivingFailure(f"Could not scroll to {label!r}.")

    def tap(self, label, tree=None):
        node = self.find(label) if tree is None else self.node(tree, label)
        if node is None:
            raise DrivingFailure(f"Missing control: {label}.")
        if node.get("enabled") != "true" or node.get("clickable") != "true":
            raise DrivingFailure(f"Control is disabled: {label}.")
        left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds", "")))
        self.emulator.shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))
        time.sleep(0.3)

    def back(self):
        self.emulator.key("KEYCODE_BACK")
        time.sleep(0.3)

    def checkpoint(self, tree=None):
        if tree is None:
            tree = self.layout()
        for node in tree.iter("node"):
            match = re.match(r"(\d+) of (\d+)\b", node.get("text", ""))
            if match:
                return int(match[1]), int(match[2])
        raise DrivingFailure("The simulation checkpoint is not visible.")


def open_driving_test(emulator, ui):
    emulator.shell("am", "start", "-W", *LAUNCH_INTENT)
    ui.tap("Pod")
    ui.find("Tests and diagnostics")
    ui.tap("Attach the next Maps trip")
    ui.back()
    ui.tap("Pod")
    ui.tap("Cancel next-trip attachment")
    ui.find("Attach the next Maps trip")
    log("PASS next-trip preview survives returning to Maps and can be cancelled")
    ui.reveal("Open Pod controls")
    ui.tap("Open Pod controls")  # Pod home → hardware controls
    ui.find("Tripper Pod controls")
    ui.reveal("Ride diagnostics")
    ui.tap("Ride diagnostics")
    ui.find("Record ride diagnostics")
    ui.back()
    ui.find("Tripper Pod controls")
    ui.back()
    ui.tap("Tests and diagnostics")
    ui.reveal("Driving test")
    ui.tap("Driving test")


def check_manual_simulation(ui):
    for number in range(1, INITIAL_CHECKPOINT[1] + 1):
        # Validate the number and locate Next on the same screen snapshot.
        tree = ui.layout()
        if ui.checkpoint(tree) != (number, INITIAL_CHECKPOINT[1]):
            raise DrivingFailure(f"Unexpected simulation checkpoint instead of {number}.")
        ui.tap("Next check", tree)
    ui.find("Simulation complete")
    ui.tap("Reset")
    log("PASS all 23 in-app simulation checkpoints")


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
    emulator.require_no_service()
    log(f"PASS first resumed snapshot included screen-lock time: checkpoint {before[0]} -> {after[0]}")


def run(args):
    emulator = Emulator(args.adb, args.serial, args.verbose)
    emulator.check_target()
    ui = ControlsUi(emulator)
    try:
        open_driving_test(emulator, ui)
        check_manual_simulation(ui)
        screen_lock_simulation(emulator, ui)
        ui.back()
        ui.find("Tests and diagnostics")
        ui.back()
        ui.find("Pod")
        log("PASS Maps launcher, Pod controls, diagnostics and Back to Maps")
    finally:
        emulator.shell("rm", "-f", ui.path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, choices=[SERIAL])
    parser.add_argument("--adb", default=find_adb())
    parser.add_argument("--verbose", action="store_true")
    args = parser.parse_args()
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
