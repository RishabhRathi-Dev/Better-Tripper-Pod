import unittest

from driving_profile import battery_deltas, parse_battery_snapshot, summarize_callbacks


UID = 10023
UNAVAILABLE = {"cpu_ms": None, "wakeup_alarms": None, "estimated_mah": None}


class DrivingProfileTest(unittest.TestCase):
    def test_profile_scopes_callback_counts_and_navigation_gaps(self):
        start = timeline(12, 0, [callback(1, 12)])
        end = timeline(44, 0, [
            callback(1, 12), callback(2, 21), callback(3, 28, kind="removal"), callback(4, 36),
            callback(5, 41, category="status"),
        ])
        self.assertEqual(summarize_callbacks(start, end), {
            "maps_callbacks": 4,
            "navigation_posts": 2,
            "navigation_max_post_gap_ms": 15,
            "timeline_complete": True,
        })

    def test_profile_keeps_the_total_and_marks_truncated_detail_unavailable(self):
        start = timeline(12, 0, [callback(1, 12)])
        end = timeline(40, 2, [callback(3, 30), callback(4, 39)])
        self.assertEqual(summarize_callbacks(start, end), {
            "maps_callbacks": 3,
            "navigation_posts": None,
            "navigation_max_post_gap_ms": None,
            "timeline_complete": False,
        })
        with self.assertRaisesRegex(ValueError, "restarted"):
            summarize_callbacks(end, start)
        with self.assertRaisesRegex(ValueError, "unlocked"):
            summarize_callbacks(start, timeline(40, 0, [callback(1, 12), callback(2, 39, screen="screen off")]))

    def test_uid_counters_use_paired_readings_only(self):
        before = parse_battery_snapshot(checkin(1000, 3000, 50, 60, 2, 0.2), UID)
        after = parse_battery_snapshot(checkin(2000, 4000, 53, 62, 3, 0.35), UID)
        self.assertEqual(battery_deltas(before, after), {"cpu_ms": 5, "wakeup_alarms": 1, "estimated_mah": 0.15})

    def test_missing_reset_and_plugged_counters_are_unavailable(self):
        before = parse_battery_snapshot(checkin(1000, 3000, 50, 60, 2, 0.2), UID)
        empty = parse_battery_snapshot(checkin(1000, 3000, 50, 60, 2, 0.2), UID + 1)
        self.assertIsNotNone(empty)
        self.assertEqual(battery_deltas(empty, before), UNAVAILABLE)
        self.assertIsNone(parse_battery_snapshot("9,0,l,bt,bad", UID))
        plugged = parse_battery_snapshot(checkin(1000, 4000, 50, 60, 2, 0.2), UID)
        self.assertEqual(battery_deltas(before, plugged), UNAVAILABLE)
        reset = parse_battery_snapshot(checkin(2000, 4000, 53, 62, 3, 0.35, epoch=55), UID)
        self.assertEqual(battery_deltas(before, reset), UNAVAILABLE)
        decreased = parse_battery_snapshot(checkin(2000, 4000, 48, 60, 1, 0.1), UID)
        self.assertEqual(battery_deltas(before, decreased), UNAVAILABLE)


def timeline(elapsed, dropped, events):
    return {"elapsedMillis": elapsed, "droppedCallbacks": dropped, "events": events}


def callback(sequence, elapsed, *, kind="post", category="navigation", screen="screen unlocked"):
    return {"sequence": sequence, "elapsedMillis": elapsed, "kind": kind, "category": category, "screen": screen}


def checkin(battery_ms, total_ms, user_ms, system_ms, wakeups, mah, *, epoch=42):
    return (
        f"9,0,l,bt,1,{battery_ms},1,{total_ms},2,{epoch},0,0,0,0,0,0\n"
        f"9,{UID},l,cpu,{user_ms},{system_ms},0\n"
        f"9,{UID},l,wua,fixture,{wakeups}\n"
        f"9,{UID},l,pwi,uid,{mah},0,0,0\n"
        "9,0,l,pwi,screen,23,0,0,0\n"
    )


if __name__ == "__main__":
    unittest.main()
