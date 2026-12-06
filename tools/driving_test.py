"""Run the driving checks on an explicitly selected Android emulator."""

import argparse
import base64
from binascii import crc_hqx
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

from driving_routes import load_route, scheduled_fixes
from driving_profile import battery_deltas, parse_battery_snapshot, summarize_callbacks


ROOT = Path(__file__).resolve().parent.parent
APP = "dev.bettertripperpod.debug"
MAPS = "com.google.android.apps.maps"
LISTENER = f"{APP}/dev.bettertripperpod.maps.MapsNotificationListener"
INSTRUMENTATION = f"{APP}.test/dev.bettertripperpod.testing.DrivingTestInstrumentation"
ACTION = f"{APP}.test.DRIVING"
MAPS_VERSION = "11.129.0103"
OFFLINE_DESTINATION = (-122.506371, 37.751165)
ARROWS = {
    "right": "039e11988b45ebb8b9bbb605997fedf4ceaa455d0c91a086d51623e6df8e4e4b",
    "left": "c8df6b7b1c832b58abb6e18409614b1937cd147d7c509c76208803311db59eb2",
}
POD_ICONS = {"left": 0x14, "right": 0x15}
TITLE = re.compile(r"^Title · text present · (\d+) m \(whole field\)$")
SUBTEXT = re.compile(r"^Subtext · .*? · (\d+) m \(embedded\)$")
TIMELINE = re.compile(r"^(?:Latest sample · )?(\d+(?:\.\d+)?) s · (screen [a-z]+) · navigation", re.MULTILINE)
COUNTS = re.compile(r"(\d+) Maps posts · (\d+) removals")
MAPS_TASK = re.compile(rf"^\s*taskId=(\d+): {re.escape(MAPS)}/.*\bvisible=true\b", re.MULTILINE)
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

    def maps_task(self):
        tasks = MAPS_TASK.findall(self.shell("am", "stack", "list"))
        if len(tasks) != 1:
            raise DrivingFailure("Expected one visible Maps task before switching to the companion.")
        return tasks[0]

    def maps_pip_mode(self):
        output = self.shell("cmd", "appops", "get", MAPS, "PICTURE_IN_PICTURE")
        if output.startswith("No operations."):
            return "default"
        match = re.search(r"^PICTURE_IN_PICTURE: (allow|ignore|deny|default|foreground)\b", output, re.MULTILINE)
        if not match:
            raise DrivingFailure("Could not determine the emulator's Maps picture-in-picture setting.")
        return match[1]

    def set_maps_pip_mode(self, mode):
        self.shell("cmd", "appops", "set", MAPS, "PICTURE_IN_PICTURE", mode)

    def check_target(self):
        if self.shell("getprop", "ro.boot.qemu") != "1" and self.shell("getprop", "ro.kernel.qemu") != "1":
            raise DrivingFailure("The selected device does not identify itself as an emulator.")
        self.console("avd", "name")
        if "mWakefulness=Awake" not in self.shell("dumpsys", "power"):
            raise DrivingFailure("Wake and unlock the emulator before running the test.")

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

    def install(self, apk):
        if not apk.is_file():
            raise DrivingFailure(f"Missing APK {apk}. Build debug and debugAndroidTest APKs first.")
        # -t accepts the test-only instrumentation APK.
        self.command("install", "-r", "-t", str(apk), timeout=90)

    def drive(self, route, start, end, hold=5):
        if end is None:
            end = route.length_m
        log(f"Emulator GPS {start:.0f} to {end:.0f} m, hold {hold:g} s")
        begin = time.monotonic()
        for elapsed, offset, speed in scheduled_fixes(start, end, speed=10, hold=hold):
            time.sleep(max(0, begin + elapsed - time.monotonic()))
            self.fix(route.position_at(offset), speed)


class Probe:
    def __init__(self, emulator, transcript):
        self.emulator = emulator
        command = emulator.command_prefix + ["shell", "am instrument -w " + INSTRUMENTATION]
        if emulator.verbose:
            log(subprocess.list2cmdline(command))
        self.process = subprocess.Popen(command, stdout=transcript, stderr=subprocess.STDOUT)
        self.transcript = transcript

    def call(self, command, ready=False):
        if self.process.poll() is not None:
            self.transcript.seek(0)
            reason = self.transcript.read().decode("utf-8", errors="replace")[-1200:]
            raise DrivingFailure(f"Instrumentation exited early.\n{reason.strip()}")
        output = self.emulator.shell(
            "am", "broadcast", "--receiver-foreground", "-a", ACTION, "-p", APP, "--es", "command", command,
        )
        data = re.search(r'Broadcast completed: result=-?\d+, data="([A-Za-z0-9+/=]+)"', output)
        if not data and ready:
            return None
        if not data:
            raise DrivingFailure(f"No instrumentation response for {command}.")
        result = json.loads(base64.b64decode(data[1], validate=True))
        if not result.get("ok"):
            raise DrivingFailure(result.get("error", f"Instrumentation rejected {command}."))
        return result

    def close(self):
        if self.process.poll() is None:
            try:
                self.call("finish")
                self.process.wait(timeout=10)
            finally:
                if self.process.poll() is None:
                    try:
                        self.emulator.shell("am", "force-stop", APP)
                    finally:
                        self.process.terminate()
                        self.process.wait(timeout=10)


def counts(status):
    count = COUNTS.search(status["diagnosticText"])
    if count is None:
        raise DrivingFailure("The Maps probe did not provide callback counts.")
    return int(count[1]), int(count[2])


def navigation(snapshot):
    observations = snapshot["observations"]
    if not observations and "No notifications from this profile." not in snapshot["heading"]:
        raise DrivingFailure(f"Active notification snapshot unavailable: {snapshot['heading']}")
    return [item for item in observations if " · navigation · " in item["timeline"]]


def candidate_frame(arrow, step_meters):
    distance, unit = (step_meters, 1) if step_meters < 1000 else (step_meters // 100, 2)
    body = (
        bytes([0x10, 0x11, POD_ICONS[arrow]])
        + distance.to_bytes(2, "big")
        + bytes([unit])
        + bytes.fromhex("00 FF FF FF 41 FF FF FF 00 00 00 00")
    )
    return (body + crc_hqx(body, 0xFFFF).to_bytes(2, "big")).hex()


def mirror_matches(status, generation, arrow, meters):
    return (
        status["phase"] == "GUIDING"
        and status["generation"] == generation
        and status["maneuver"] == arrow.upper()
        and status["distanceMeters"] == meters
        and status["candidateFrame"] == candidate_frame(arrow, meters)
    )


def require_turn(probe, name, streets, arrow, minimum, maximum, generation=None, *, require_trip_summary=True):
    latest = ""

    def matches():
        nonlocal latest
        banner_distances = None
        latest = "screen-off notification comparison"
        if streets is not None:
            screen = probe.call("screen")
            banner_distances = screen["bannerDistancesMeters"]
            latest = f"banner streets {screen['bannerStreets']}, distances {banner_distances}"
            if not screen["foregroundMaps"] or not streets.intersection(screen["bannerStreets"]):
                return False
        for item in navigation(probe.call("snapshot")):
            step = next((int(match[1]) for field in item["details"] if (match := TITLE.match(field))), None)
            trip = next((int(match[1]) for field in item["details"] if (match := SUBTEXT.match(field))), None)
            fingerprint = item.get("bitmapFingerprint")
            latest += f"; notification step={step}, trip={trip}, bitmap={fingerprint}"
            if (
                fingerprint == ARROWS[arrow]
                and step is not None and minimum <= step <= maximum
                and (not require_trip_summary or (trip is not None and trip > step))
                and (banner_distances is None or any(abs(step - visible) <= 1 for visible in banner_distances))
            ):
                if generation is not None:
                    mirror = probe.call("mirror")
                    latest += f"; mirror={mirror}"
                    if not mirror_matches(mirror, generation, arrow, step):
                        continue
                return step, trip
        return False

    try:
        step, trip = wait_for(name, matches, timeout=18)
    except DrivingFailure as error:
        raise DrivingFailure(f"{error} Last observation: {latest}") from error
    summary = f", {trip} m remaining" if trip is not None else ""
    log(f"PASS {name}: {arrow} at {step} m{summary}")
    return step


def return_to_maps(emulator, probe, task):
    emulator.shell("am", "task", "focus", task)
    wait_for("the existing Maps trip in the foreground", lambda: probe.call("screen")["foregroundMaps"])


def attach_mirror(emulator, probe):
    maps_task = emulator.maps_task()
    previous_generation = probe.call("mirror")["generation"]
    probe.call("attachTrip")
    latest = None

    def attached():
        nonlocal latest
        latest = probe.call("mirror")
        if (
            latest["phase"] in {"GUIDING", "WAITING_FOR_FRESH_GUIDANCE"}
            and latest["generation"] not in (None, previous_generation)
        ):
            return latest
        return False

    try:
        status = wait_for("a new explicit Maps attachment", attached, timeout=10)
    except DrivingFailure as error:
        raise DrivingFailure(f"{error} Last mirror state: {latest}") from error
    if status["phase"] == "WAITING_FOR_FRESH_GUIDANCE":
        if any(status[key] is not None for key in ("maneuver", "distanceMeters", "candidateFrame")):
            raise DrivingFailure(f"The pending Maps attachment sent a cue: {status}")
        log("PASS pending Maps attachment kept the fake display clear")
    probe.call("verifyDisconnectedPodReadout")
    log("PASS launcher distinguished Maps attachment from Pod output")
    return_to_maps(emulator, probe, maps_task)
    return status["generation"]


def require_cleared_mirror(probe, name, phase):
    latest = None

    def cleared():
        nonlocal latest
        latest = probe.call("mirror")
        if latest["phase"] == phase and all(
            latest[key] is None for key in ("generation", "maneuver", "distanceMeters", "candidateFrame")
        ):
            return latest
        return False

    try:
        status = wait_for(name, cleared, timeout=18)
    except DrivingFailure as error:
        raise DrivingFailure(f"{error} Last mirror state: {latest}") from error
    log(f"PASS {name}")
    return status


def require_card_removal(probe, name, previous_removals):
    wait_for(
        name,
        lambda: counts(probe.call("status"))[1] > previous_removals and not navigation(probe.call("snapshot")),
    )
    mirror = probe.call("mirror")
    if mirror["maneuver"] is not None or mirror["candidateFrame"] is not None:
        raise DrivingFailure(f"The fake display retained guidance after the Maps card disappeared: {mirror}")
    log(f"PASS {name}")


def begin_trip(emulator, probe, route, *, destination=None, wait_for_notification=True):
    emulator.drive(route, 0, 0, hold=4)
    longitude, latitude = route.position_at(route.length_m) if destination is None else destination
    uri = f"google.navigation:q={latitude:.6f},{longitude:.6f}&mode=d"
    emulator.shell("am", "start", "-a", "android.intent.action.VIEW", "-d", uri, "-p", MAPS)
    emulator.drive(route, 0, 0, hold=5)
    wait_for(
        "the Lawton Street departure in Google Maps",
        lambda: "lawton" in probe.call("screen")["bannerStreets"],
    )
    if wait_for_notification:
        wait_for("a Maps navigation notification", lambda: navigation(probe.call("snapshot")))


def run_maps(emulator, probe):
    direct = load_route("direct")
    probe.call("watchCompassIdle")
    wait_for("Maps idle to permit Compass", lambda: probe.call("compassIdle")["idle"])
    log("Starting the direct trip")
    begin_trip(emulator, probe, direct)
    wait_for("active Maps to suppress Compass before attachment", lambda: not probe.call("compassIdle")["idle"])
    log("PASS active Maps suppressed idle Compass before attachment")
    generation = attach_mirror(emulator, probe)
    log("PASS attached to the existing Maps notification before departure")
    emulator.drive(direct, 0, 65, hold=8)
    require_turn(probe, "Lawton turn on the departure attachment", {"lawton"}, "right", 15, 90, generation)

    before = probe.call("status")
    before_sleep = probe.call("mirror")
    last_before = max((float(value) for value, _ in TIMELINE.findall(before["diagnosticText"])), default=0)
    try:
        emulator.key("KEYCODE_SLEEP")
        emulator.drive(direct, 65, 260, hold=5)
        require_turn(probe, "screen-off 47th Avenue guidance", None, "left", 350, 700, generation)
        if "mWakefulness=Asleep" not in emulator.shell("dumpsys", "power"):
            raise DrivingFailure("The emulator display did not stay asleep.")
        asleep = probe.call("status")
        asleep_mirror = probe.call("mirror")
    finally:
        emulator.key("KEYCODE_WAKEUP")
    if not (
        counts(asleep)[0] > counts(before)[0]
        and any(
            float(value) > last_before and state == "screen off"
            for value, state in TIMELINE.findall(asleep["diagnosticText"])
        )
    ):
        raise DrivingFailure("No new Maps navigation callback was recorded while the display was asleep.")
    if asleep_mirror["revision"] <= before_sleep["revision"]:
        raise DrivingFailure(f"The fake display did not accept the new left turn while asleep: {asleep_mirror}")
    log("PASS fresh screen-off navigation callbacks and fake display update")
    require_turn(probe, "attached 47th Avenue turn", {"47th"}, "left", 350, 700, generation)

    removals = counts(probe.call("status"))[1]
    emulator.drive(direct, 260, None, hold=12)
    wait_for("the Maps arrival screen", lambda: probe.call("screen")["arrived"])
    probe.call("finishArrival")
    require_card_removal(probe, "Maps card removal after closing the arrival screen", removals)
    previous = require_cleared_mirror(probe, "guidance cleared after Maps card removal", "REATTACH_REQUIRED")
    wait_for("Maps ending to restore idle Compass eligibility", lambda: probe.call("compassIdle")["idle"])
    log("PASS Maps ending restored idle Compass eligibility")

    detour = load_route("reroute")
    log("Starting a separate trip for rerouting and cancellation")
    begin_trip(emulator, probe, detour)
    emulator.drive(detour, 0, 440)
    require_turn(probe, "route before detour", {"47th"}, "left", 140, 450)
    current = require_cleared_mirror(probe, "separate trip stayed detached", "REATTACH_REQUIRED")
    if current["revision"] != previous["revision"]:
        raise DrivingFailure("The fake display changed during a separate trip before explicit attachment.")
    generation = attach_mirror(emulator, probe)
    require_turn(probe, "attached route before detour", {"47th"}, "left", 140, 450, generation)
    emulator.drive(detour, 440, 600, hold=5)
    require_turn(
        probe, "attached reroute down 44th Avenue", {"ortega", "noriega", "moraga"}, "right", 25, 700, generation,
    )
    emulator.drive(detour, 600, 725, hold=9)
    require_turn(
        probe, "attached recalculated turn from Moraga", {"45th", "46th", "47th"}, "left", 25, 450, generation,
    )

    maps_task = emulator.maps_task()
    probe.call("stopMirroring")
    stopped = require_cleared_mirror(probe, "guidance cleared on Stop mirroring", "IDLE")
    return_to_maps(emulator, probe, maps_task)
    require_turn(probe, "Maps continued after Stop mirroring", {"45th", "46th", "47th"}, "left", 25, 450)
    if probe.call("mirror")["revision"] != stopped["revision"]:
        raise DrivingFailure("The fake display changed after Stop mirroring.")
    generation = attach_mirror(emulator, probe)
    require_turn(
        probe, "explicit reattachment after Stop mirroring", {"45th", "46th", "47th"}, "left", 25, 450, generation,
    )

    removals = counts(probe.call("status"))[1]
    emulator.key("KEYCODE_BACK")
    require_card_removal(probe, "Maps card removal after cancelling the second trip", removals)
    require_cleared_mirror(probe, "guidance cleared after Maps cancellation", "REATTACH_REQUIRED")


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


def run_offline_start(emulator, probe):
    route = load_route("direct")
    emulator.shell("am", "force-stop", MAPS)
    log("Starting a fresh coordinate route with Wi-Fi and mobile data off")
    try:
        begin_trip(emulator, probe, route, destination=OFFLINE_DESTINATION, wait_for_notification=False)
    except DrivingFailure as error:
        raise DrivingFailure("Maps did not start the fresh offline route. Check that the offline area covers the whole route.") from error
    if not default_network_absent(emulator):
        raise DrivingFailure("The default network returned during the offline route start.")
    log("PASS Maps started the fresh offline route with no default network")
    emulator.drive(route, 0, 65, hold=8)
    require_turn(probe, "offline Lawton turn", {"lawton"}, "right", 15, 90, require_trip_summary=False)
    generation = attach_mirror(emulator, probe)
    require_turn(
        probe, "mirrored offline Lawton turn", {"lawton"}, "right", 15, 90, generation, require_trip_summary=False,
    )
    emulator.drive(route, 65, 260, hold=5)
    require_turn(
        probe, "mirrored offline 47th Avenue turn", {"47th"}, "left", 350, 700, generation, require_trip_summary=False,
    )
    if not default_network_absent(emulator):
        raise DrivingFailure("The default network returned before the left-turn checkpoint.")
    emulator.check_target()
    removals = counts(probe.call("status"))[1]
    emulator.key("KEYCODE_BACK")
    require_card_removal(probe, "cancelled offline trip cleared the fake display", removals)


def profile_app_uids(emulator, user):
    uids = {}
    for package in (APP, MAPS):
        try:
            result = emulator.shell("cmd", "package", "list", "packages", "--user", user, "-U", package, timeout=6)
        except (OSError, subprocess.SubprocessError):
            result = ""
        matches = re.findall(rf"^package:{re.escape(package)} uid:(\d+)$", result, re.MULTILINE)
        uids[package] = matches[0] if len(matches) == 1 else None
    return uids


def profile_battery(emulator, uids):
    readings = {}
    for package, uid in uids.items():
        readings[package] = None
        if uid is not None:
            try:
                report = emulator.shell("dumpsys", "batterystats", "-c", package, timeout=6)
                readings[package] = parse_battery_snapshot(report, uid)
            except (OSError, subprocess.SubprocessError):
                pass
    return readings


def run_profile(emulator, probe, user):
    route = load_route("direct")
    uids = profile_app_uids(emulator, user)
    for mirror in (False, True):
        mode = "fake-mirror" if mirror else "maps-only"
        log(f"Profiling {mode} with Maps awake and foreground")
        begin_trip(emulator, probe, route)
        emulator.drive(route, 0, 65, hold=8)
        start_step = require_turn(probe, "profile segment start", {"lawton"}, "right", 15, 90)
        generation = None
        if mirror:
            generation = attach_mirror(emulator, probe)
            start_step = require_turn(probe, "profile attached segment start", {"lawton"}, "right", 15, 90, generation)
        emulator.check_target()

        battery_before = profile_battery(emulator, uids)
        mirror_before = probe.call("mirror")
        callbacks_before = probe.call("timeline")
        begin = time.monotonic()
        emulator.drive(route, 65, 260, hold=5)
        elapsed = time.monotonic() - begin
        callbacks_after = probe.call("timeline")
        mirror_after = probe.call("mirror")
        battery_after = profile_battery(emulator, uids)

        emulator.check_target()
        end_step = require_turn(probe, "profile segment end", {"47th"}, "left", 350, 700, generation)
        revisions = mirror_after["revision"] - mirror_before["revision"]
        if mirror and revisions <= 0:
            raise DrivingFailure("The fake display did not update within the measured segment.")
        if not mirror and (revisions != 0 or any(state["generation"] is not None for state in (mirror_before, mirror_after))):
            raise DrivingFailure("The Maps-only pass changed the fake display.")

        metrics = summarize_callbacks(callbacks_before, callbacks_after)
        if metrics["maps_callbacks"] == 0:
            raise DrivingFailure("No Maps callbacks were recorded within the measured segment.")
        log("PROFILE " + json.dumps({
            "mode": mode,
            "drive_elapsed_s": round(elapsed, 3),
            **metrics,
            "fake_display_revisions": revisions,
            "start_right_m": start_step,
            "end_left_m": end_step,
            "verified_fake_frame_checkpoints": 2 if mirror else 0,
            "battery": {
                package: battery_deltas(battery_before[package], battery_after[package]) for package in uids
            },
        }, sort_keys=True))

        removals = counts(probe.call("status"))[1]
        emulator.key("KEYCODE_BACK")
        require_card_removal(probe, f"{mode} profiling trip ended", removals)


def require_simulation(probe):
    probe.call("simulation")

    def completed():
        result = probe.call("status")["simulation"]
        if result["phase"] == "failed":
            raise DrivingFailure(result.get("error", "In-app simulation failed."))
        return result if result["phase"] == "passed" else None

    result = wait_for("the in-app simulation checkpoints", completed, timeout=90)
    if result["checkpoints"] != 23:
        raise DrivingFailure(f"Expected 23 completed checkpoints, got {result['checkpoints']}.")
    log("PASS all 23 in-app simulation checkpoints")


def cleanup(action, errors, *args):
    try:
        action(*args)
    except (DrivingFailure, OSError, subprocess.SubprocessError, ValueError) as error:
        errors.append(str(error))
        print(f"Cleanup failed: {error}", file=sys.stderr)


def start_probe(emulator, stack, errors, *, notification_access):
    """Start instrumentation before enabling a listener in the process it restarts."""
    user = None
    originally_allowed = False
    if notification_access:
        user = emulator.shell("am", "get-current-user")
        if not user.isdecimal():
            raise DrivingFailure("Could not identify the emulator's Android user.")
        allowed = emulator.shell("settings", "--user", user, "get", "secure", "enabled_notification_listeners")
        originally_allowed = LISTENER in allowed.split(":")

    transcript = stack.enter_context(tempfile.TemporaryFile())
    probe = Probe(emulator, transcript)
    stack.callback(cleanup, probe.close, errors)
    wait_for("test instrumentation", lambda: probe.call("status", ready=True), timeout=20)

    if notification_access:
        connected = probe.call("status")["listenerConnected"]
        if not originally_allowed or not connected:
            # Register restoration before a command that can change Android state and then fail.
            restore = "allow_listener" if originally_allowed else "disallow_listener"
            stack.callback(cleanup, emulator.shell, errors, "cmd", "notification", restore, LISTENER, user)
            if originally_allowed:
                # Instrumentation force-stops its target. Regrant only this emulator test listener
                # when Android did not reconnect the already-authorized service after that restart.
                emulator.shell("cmd", "notification", "disallow_listener", LISTENER, user)
            emulator.shell("cmd", "notification", "allow_listener", LISTENER, user)
    return probe, user


def run(args):
    emulator = Emulator(args.adb, args.serial, args.verbose)
    emulator.check_target()
    if not args.simulation_only:
        baseline = emulator.baseline(args.restore_position)
        if not emulator.shell("pm", "path", MAPS).startswith("package:"):
            raise DrivingFailure("Install Google Maps and complete first-run setup on this emulator.")
        density = emulator.shell("wm", "density").splitlines()
        if not density or not density[-1].endswith(": 420"):
            raise DrivingFailure("The live bitmap fixture requires the emulator’s effective density to be 420 dpi.")
    emulator.install(args.apk)
    emulator.install(args.test_apk)
    errors = []
    with ExitStack() as stack:
        probe, user = start_probe(emulator, stack, errors, notification_access=not args.simulation_only)
        if not (args.profile or args.offline_start):
            require_simulation(probe)
        if not args.simulation_only:
            wait_for("Maps notification access", lambda: probe.call("status")["listenerConnected"])
            settings = probe.call("start")
            if f"Google Maps {MAPS_VERSION} · en-US" not in settings["diagnosticText"]:
                raise DrivingFailure(f"The recorded live profile requires Maps {MAPS_VERSION} with locale en-US.")
            if navigation(probe.call("snapshot")):
                raise DrivingFailure("End the emulator’s existing Maps navigation before starting the test.")
            pip_mode = emulator.maps_pip_mode()
            if pip_mode not in {"ignore", "deny"}:
                stack.callback(cleanup, emulator.set_maps_pip_mode, errors, pip_mode)
                emulator.set_maps_pip_mode("ignore")
            probe.call("attachTrip")
            require_cleared_mirror(probe, "Attach without an active Maps trip stayed detached", "NO_ACTIVE_TRIP")
            stack.callback(cleanup, emulator.fix, errors, baseline[0], 0, baseline[1])
            if args.offline_start:
                prepare_offline_network(emulator, stack, errors)
            stack.callback(cleanup, emulator.shell, errors, "am", "force-stop", MAPS)
            if args.offline_start:
                run_offline_start(emulator, probe)
            elif args.profile:
                run_profile(emulator, probe, user)
            else:
                run_maps(emulator, probe)
    if errors:
        raise DrivingFailure("Emulator cleanup failed: " + "; ".join(errors))
    log("Driving checks passed and temporary emulator state restored.")


def find_adb():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    executable = "adb.exe" if os.name == "nt" else "adb"
    for directory in (Path(sdk) if sdk else None, ROOT / ".tooling/android-sdk"):
        if directory is not None and (candidate := directory / "platform-tools" / executable).is_file():
            return str(candidate)
    return shutil.which("adb")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Explicit emulator serial, for example emulator-5556.")
    parser.add_argument("--adb", default=find_adb())
    parser.add_argument("--apk", type=Path, default=ROOT / "app/build/outputs/apk/debug/app-debug.apk")
    parser.add_argument(
        "--test-apk", type=Path, default=ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
    )
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--simulation-only", action="store_true", help="Run the offline UI test without Maps or GPS.")
    modes.add_argument("--profile", action="store_true", help="Profile a paired Maps-only and fake-mirror drive.")
    modes.add_argument("--offline-start", action="store_true", help="Verify a fresh trip with a downloaded Maps area.")
    parser.add_argument("--restore-position", nargs=3, type=float, metavar=("LATITUDE", "LONGITUDE", "ALTITUDE"))
    parser.add_argument("--verbose", action="store_true", help="Show every emulator command.")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("Only a selected Android emulator is supported.")
    if not args.adb:
        parser.error("Set ANDROID_HOME or pass --adb to locate Android platform-tools.")
    try:
        run(args)
    except (DrivingFailure, OSError, subprocess.SubprocessError, ValueError) as error:
        print(f"FAIL {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
