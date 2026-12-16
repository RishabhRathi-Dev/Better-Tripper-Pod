from contextlib import ExitStack
import unittest

from driving_test import DrivingFailure, default_network_absent, prepare_offline_network


class OfflineDrivingTest(unittest.TestCase):
    def test_restores_what_changed_and_leaves_an_already_disabled_switch_alone(self):
        emulator = FakeEmulator(data="0", wifi="1")
        errors = []
        with ExitStack() as stack:
            prepare_offline_network(emulator, stack, errors)
            self.assertTrue(default_network_absent(emulator))
        self.assertEqual(errors, [])
        self.assertEqual(emulator.switches, {"mobile_data": "0", "wifi_on": "1"})
        self.assertEqual(emulator.mutations, [("wifi", "disable"), ("wifi", "enable")])

    def test_restores_both_switches_after_partial_disable_failure(self):
        emulator = FakeEmulator(data="1", wifi="1", fail_after_wifi_disable=True)
        errors = []
        with self.assertRaises(OSError), ExitStack() as stack:
            prepare_offline_network(emulator, stack, errors)
        self.assertEqual(errors, [])
        self.assertEqual(emulator.switches, {"mobile_data": "1", "wifi_on": "1"})
        self.assertEqual(emulator.mutations, [
            ("data", "disable"), ("wifi", "disable"), ("wifi", "enable"), ("data", "enable"),
        ])

    def test_unknown_initial_switch_value_leaves_both_switches_untouched(self):
        emulator = FakeEmulator(data="null", wifi="1")
        with self.assertRaisesRegex(DrivingFailure, "restorable"), ExitStack() as stack:
            prepare_offline_network(emulator, stack, [])
        self.assertEqual(emulator.mutations, [])


class FakeEmulator:
    def __init__(self, *, data, wifi, fail_after_wifi_disable=False):
        self.switches = {"mobile_data": data, "wifi_on": wifi}
        self.mutations = []
        self.fail_after_wifi_disable = fail_after_wifi_disable

    def shell(self, *args, timeout):
        if args[:3] == ("settings", "get", "global"):
            return "0" if args[3] == "airplane_mode_on" else self.switches[args[3]]
        if args == ("getprop", "persist.radio.multisim.config"):
            return ""
        if args == ("dumpsys", "connectivity"):
            network = "none" if set(self.switches.values()) == {"0"} else "100"
            return f"Active default network: {network}\n"
        if args[0] == "svc":
            _, service, action = args
            self.mutations.append((service, action))
            key = {"data": "mobile_data", "wifi": "wifi_on"}[service]
            self.switches[key] = "1" if action == "enable" else "0"
            if self.fail_after_wifi_disable and (service, action) == ("wifi", "disable"):
                raise OSError("Fixture platform failure after the switch changed")
            return ""
        raise AssertionError(args)


if __name__ == "__main__":
    unittest.main()
