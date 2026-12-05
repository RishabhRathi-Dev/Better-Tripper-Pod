import unittest
from unittest.mock import patch

from driving_test import ARROWS, DrivingFailure, candidate_frame, require_turn


class ScreenOffGuidanceTest(unittest.TestCase):
    def test_compares_the_exact_maps_turn_and_frame_without_reading_the_screen(self):
        self.assertEqual(require_turn(
            ScreenOffProbe(), "screen-off guidance", None, "left", 350, 700, generation=9,
        ), 483)

    def test_rejects_a_consistent_frame_at_a_different_valid_distance(self):
        probe = ScreenOffProbe(mirror_distance=499)

        def poll_once(description, test, *, timeout):
            outcome = test()
            if not outcome:
                raise DrivingFailure(f"Timed out waiting for {description}.")
            return outcome

        with patch("driving_test.wait_for", side_effect=poll_once):
            with self.assertRaisesRegex(DrivingFailure, "notification step=483, trip=1287"):
                require_turn(probe, "screen-off guidance", None, "left", 350, 700, generation=9)


class ScreenOffProbe:
    def __init__(self, mirror_distance=483):
        self.mirror_distance = mirror_distance

    def call(self, command):
        if command == "snapshot":
            return {"observations": [{
                "timeline": "1 s · screen off · navigation · active snapshot",
                "details": [
                    "Title · text present · 483 m (whole field)",
                    "Subtext · text present · 1287 m (embedded)",
                ],
                "bitmapFingerprint": ARROWS["left"],
            }]}
        if command == "mirror":
            return {
                "phase": "GUIDING", "generation": 9, "maneuver": "LEFT", "distanceMeters": self.mirror_distance,
                "candidateFrame": candidate_frame("left", self.mirror_distance),
            }
        raise AssertionError(command)
