"""The lock check must distinguish hidden-time catch-up from later visible progress."""

import unittest

from controls_ui_test import DrivingFailure, verify_simulation_catch_up


class ControlsUiTimingTest(unittest.TestCase):
    def test_accepts_catch_up_when_visible_time_cannot_reach_the_observed_stage(self):
        verify_simulation_catch_up((1, 23), (3, 23), visible_seconds=9.9, asleep_seconds=12)

    def test_rejects_paused_clock_even_if_it_advanced_to_the_next_checkpoint(self):
        for after in ((1, 23), (2, 23)):
            with self.subTest(after=after), self.assertRaises(DrivingFailure):
                verify_simulation_catch_up((1, 23), after, visible_seconds=9.9, asleep_seconds=12)

    def test_rejects_measurements_that_cannot_distinguish_visible_progress(self):
        cases = [
            ((1, 23), (3, 23), 10, 12),  # Slow lookup can advance a paused clock to stage 3.
            ((1, 23), (4, 23), 15, 12),
            ((2, 23), (3, 23), 2, 12),  # Initial elapsed position is no longer bounded by stage 1.
            ((1, 23), (3, 23), 2, 11.9),
            ((1, 23), (3, 24), 2, 12),  # Fixture changed; the timing assumption needs review.
        ]
        for before, after, visible, asleep in cases:
            with self.subTest(case=(before, after, visible, asleep)), self.assertRaises(DrivingFailure):
                verify_simulation_catch_up(before, after, visible, asleep)


if __name__ == "__main__":
    unittest.main()
