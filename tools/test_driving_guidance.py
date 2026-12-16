"""Exercise the native stream checks without a device or a Maps APK."""

import json
from pathlib import Path
import unittest
from unittest.mock import Mock

from driving_test import DrivingFailure, check_guidance


def sample(sequence, left, meters):
    return {
        "sampleElapsedMillis": sequence, "receivedNanos": sequence * 1_000_000,
        "wire": {
            "sequence": sequence, "sourceElapsedRealtimeNanos": sequence * 1_000_000,
            "current": {"drawable": "ic_turn_right", "mirrored": left},
            "nativeGuidanceVisible": True, "metersToCurrent": meters,
        },
        "consumer": {
            "phase": "GUIDING", "generation": 9, "sourceSequence": sequence, "reason": None,
            "current": "LEFT" if left else "RIGHT", "following": None,
            "meters": meters, "deadlineMillis": sequence + 30_000,
        },
    }


class NativeGuidanceTest(unittest.TestCase):
    def check(self, *samples, complete=True):
        lines = ["INSTRUMENTATION_STATUS: native_stream_sample=" + json.dumps(row) for row in samples]
        if complete:
            lines.append('INSTRUMENTATION_RESULT: report={"success": true}')
        path = Mock(spec=Path)
        path.read_text.return_value = "\n".join(lines)
        path.read_bytes.return_value = path.read_text.return_value.encode("utf-8")
        return check_guidance(path)

    def test_matches_native_turns_and_step_distances_without_a_trip_summary(self):
        report = self.check(sample(1, False, 52), sample(2, True, 642))
        self.assertEqual(2, report["consumer_sequence_matched"])

    def test_rejects_a_different_turn_distance_attachment_or_sequence(self):
        for key, value in (("current", "RIGHT"), ("meters", 641), ("generation", 10), ("sourceSequence", 1)):
            with self.subTest(field=key), self.assertRaises(DrivingFailure):
                changed = sample(2, True, 642)
                changed["consumer"][key] = value
                self.check(sample(1, False, 52), changed)

    def test_rejects_reversed_turns_or_incomplete_instrumentation(self):
        with self.assertRaises(DrivingFailure):
            self.check(sample(1, True, 642), sample(2, False, 52))
        with self.assertRaises(DrivingFailure):
            self.check(sample(1, False, 52), sample(2, True, 642), complete=False)

    def test_keeps_checking_after_the_first_matching_pair(self):
        for key, value in (("current", "RIGHT"), ("meters", 620), ("generation", 10)):
            with self.subTest(field=key), self.assertRaises(DrivingFailure):
                later = sample(3, True, 621)
                later["consumer"][key] = value
                self.check(sample(1, False, 52), sample(2, True, 642), later)


if __name__ == "__main__":
    unittest.main()
