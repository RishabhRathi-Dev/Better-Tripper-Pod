"""Protect the single Maps entry point and hidden-time simulation check."""

import unittest
from unittest.mock import Mock, call, patch

from controls_ui_test import DrivingFailure, run, verify_simulation_catch_up
from driving_test import APP, LAUNCH_INTENT


class ControlsUiNavigationTest(unittest.TestCase):
    def test_uses_the_maps_launcher_and_pod_button_without_installing_any_packages(self):
        with (
            patch("controls_ui_test.Emulator") as target,
            patch("controls_ui_test.ControlsUi") as controls,
            patch("controls_ui_test.screen_lock_simulation"),
            patch("controls_ui_test.log"),
        ):
            ui = controls.return_value
            ui.checkpoint.side_effect = [(number, 23) for number in range(1, 24)]
            run(Mock())
            self.assertEqual(target.return_value.method_calls, [
                call.check_target(),
                call.shell("am", "start", "-W", *LAUNCH_INTENT),
                call.shell("rm", "-f", ui.path),
            ])
            self.assertEqual(LAUNCH_INTENT[-1], APP)
            self.assertEqual(ui.tap.call_args_list[:8], [
                call("Pod"), call("Attach the next Maps trip"), call("Pod"),
                call("Cancel next-trip attachment"), call("Open Pod controls"), call("Ride diagnostics"),
                call("Tests and diagnostics"), call("Driving test"),
            ])
            self.assertEqual(ui.checkpoint.call_args_list, [call(ui.layout.return_value)] * 23)
            self.assertEqual(ui.tap.call_args_list.count(call("Next check", ui.layout.return_value)), 23)
            self.assertEqual(ui.method_calls[-3:], [call.find("Tests and diagnostics"), call.back(), call.find("Pod")])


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
