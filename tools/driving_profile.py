"""Summarize scoped redacted callback and read-only battery counter deltas."""

import csv
from dataclasses import dataclass
from itertools import pairwise
import math


def summarize_callbacks(before, after):
    start = before["droppedCallbacks"] + len(before["events"])
    finish = after["droppedCallbacks"] + len(after["events"])
    if finish < start or after["elapsedMillis"] < before["elapsedMillis"]:
        raise ValueError("The Maps probe timeline restarted during the measured segment.")
    events = [event for event in after["events"] if event["sequence"] > start]
    if any(event["screen"] not in {"screen unlocked", "screen on"} for event in events):
        raise ValueError("The emulator was not awake and unlocked throughout the observed callbacks.")

    truncated = len(events) != finish - start
    navigation_posts = [
        event["elapsedMillis"] for event in events
        if event["kind"] == "post" and event["category"] == "navigation"
    ]
    return {
        "maps_callbacks": finish - start,
        "navigation_posts": None if truncated else len(navigation_posts),
        "navigation_max_post_gap_ms": None if truncated else max(
            (end - begin for begin, end in pairwise(navigation_posts)), default=None,
        ),
        "timeline_complete": not truncated,
    }


@dataclass(frozen=True)
class BatterySnapshot:
    epoch: tuple[int, int]
    battery_ms: int
    total_ms: int
    cpu_ms: int | None
    wakeup_alarms: int | None
    estimated_mah: float | None


def parse_battery_snapshot(report, uid):
    # Android 15 BatteryStats since-charged checkin rows. This is a read-only `-c` dump.
    battery = cpu_ms = wakeup_alarms = estimated_mah = None
    try:
        for row in csv.reader(report.splitlines()):
            if len(row) < 4 or row[0] != "9" or row[2] != "l":
                continue
            identifier, kind = row[1], row[3]
            if identifier == "0" and kind == "bt":
                battery = (int(row[4]), int(row[9])), int(row[5]), int(row[7])
            if identifier != str(uid):
                continue
            if kind == "cpu":
                user_ms, system_ms = int(row[4]), int(row[5])
                cpu_ms = user_ms + system_ms if min(user_ms, system_ms) >= 0 else None
            elif kind == "wua":
                count = int(row[5])
                if count < 0:
                    return None
                wakeup_alarms = (wakeup_alarms or 0) + count
            elif kind == "pwi" and row[4] == "uid":
                value = float(row[5])
                estimated_mah = value if math.isfinite(value) and value >= 0 else None
    except (IndexError, ValueError, csv.Error):
        return None

    if battery is None or not 0 <= battery[1] <= battery[2]:
        return None
    return BatterySnapshot(*battery, cpu_ms, wakeup_alarms, estimated_mah)


def battery_deltas(before, after):
    output = {"cpu_ms": None, "wakeup_alarms": None, "estimated_mah": None}
    if before is None or after is None or before.epoch != after.epoch:
        return output
    elapsed_ms = after.total_ms - before.total_ms
    on_battery_ms = after.battery_ms - before.battery_ms
    if elapsed_ms <= 0 or on_battery_ms <= 0 or abs(on_battery_ms - elapsed_ms) > 1:
        return output
    for name in output:
        begin, end = getattr(before, name), getattr(after, name)
        if begin is not None and end is not None and end >= begin:
            delta = end - begin
            output[name] = round(delta, 6) if name == "estimated_mah" else delta
    return output
