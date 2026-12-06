from contextlib import ExitStack
import unittest
from unittest.mock import patch

from driving_test import LISTENER, DrivingFailure, start_probe


class ListenerStartupTest(unittest.TestCase):
    def start(self, emulator, stack, errors, *, notification_access=True):
        return start_probe(emulator, stack, errors, notification_access=notification_access)

    def test_new_grant_occurs_after_instrumentation_is_ready_and_is_removed_on_exit(self):
        emulator = FakeEmulator(allowed=False)
        errors = []
        with patch("driving_test.Probe", FakeProbe), patch("driving_test.wait_for", poll_once), ExitStack() as stack:
            probe, user = self.start(emulator, stack, errors)
            self.assertEqual(user, "10")
            self.assertTrue(probe.call("status")["listenerConnected"])
            self.assertLess(emulator.events.index("instrumentation-ready"), emulator.events.index("allow_listener"))
        self.assertFalse(emulator.allowed)
        self.assertEqual(emulator.mutations, ["allow_listener", "disallow_listener"])
        self.assertEqual(errors, [])

    def test_previously_granted_but_disconnected_listener_is_rebound_and_keeps_its_grant(self):
        emulator = FakeEmulator(allowed=True)
        errors = []
        with patch("driving_test.Probe", FakeProbe), patch("driving_test.wait_for", poll_once), ExitStack() as stack:
            probe, _ = self.start(emulator, stack, errors)
            self.assertTrue(probe.call("status")["listenerConnected"])
            self.assertLess(emulator.events.index("instrumentation-ready"), emulator.events.index("disallow_listener"))
        self.assertTrue(emulator.allowed)
        self.assertEqual(emulator.mutations, ["disallow_listener", "allow_listener", "allow_listener"])
        self.assertEqual(errors, [])

    def test_already_reconnected_listener_needs_no_grant_toggle(self):
        emulator = FakeEmulator(allowed=True, reconnect=True)
        with patch("driving_test.Probe", FakeProbe), patch("driving_test.wait_for", poll_once), ExitStack() as stack:
            self.start(emulator, stack, [])
        self.assertTrue(emulator.allowed)
        self.assertEqual(emulator.mutations, [])

    def test_partial_platform_failures_restore_the_original_grant(self):
        for allowed, failure in [(False, "allow_listener"), (True, "disallow_listener")]:
            with self.subTest(allowed=allowed):
                emulator = FakeEmulator(allowed=allowed, fail_after=failure)
                errors = []
                with self.assertRaises(OSError), patch("driving_test.Probe", FakeProbe), \
                        patch("driving_test.wait_for", poll_once), ExitStack() as stack:
                    self.start(emulator, stack, errors)
                self.assertEqual(emulator.allowed, allowed)
                self.assertEqual(errors, [])

    def test_failed_instrumentation_does_not_change_access(self):
        emulator = FakeEmulator(allowed=False, ready=False)
        with self.assertRaises(DrivingFailure), patch("driving_test.Probe", FakeProbe), \
                patch("driving_test.wait_for", poll_once), ExitStack() as stack:
            self.start(emulator, stack, [])
        self.assertFalse(emulator.allowed)
        self.assertEqual(emulator.mutations, [])

    def test_simulation_only_never_reads_or_changes_notification_access(self):
        emulator = FakeEmulator(allowed=True)
        with patch("driving_test.Probe", FakeProbe), patch("driving_test.wait_for", poll_once), ExitStack() as stack:
            _, user = self.start(emulator, stack, [], notification_access=False)
            self.assertIsNone(user)
        self.assertEqual(emulator.shell_calls, [])
        self.assertTrue(emulator.allowed)


def poll_once(description, test, timeout=20):
    outcome = test()
    if not outcome:
        raise DrivingFailure(f"Timed out waiting for {description}.")
    return outcome


class FakeEmulator:
    def __init__(self, *, allowed, reconnect=False, ready=True, fail_after=None):
        self.allowed = allowed
        self.reconnect = reconnect
        self.ready = ready
        self.fail_after = fail_after
        self.connected = allowed
        self.instrumentation_ready = False
        self.events = []
        self.mutations = []
        self.shell_calls = []

    def shell(self, *args):
        self.shell_calls.append(args)
        if args == ("am", "get-current-user"):
            return "10"
        if args == ("settings", "--user", "10", "get", "secure", "enabled_notification_listeners"):
            return f"other.package/Listener:{LISTENER}" if self.allowed else "other.package/Listener"
        if args[:2] == ("cmd", "notification"):
            _, _, action, component, user = args
            assert component == LISTENER and user == "10"
            assert self.instrumentation_ready, "A grant before instrumentation is restarted can bind a doomed process"
            self.events.append(action)
            self.mutations.append(action)
            self.allowed = action == "allow_listener"
            self.connected = self.allowed
            if self.fail_after == action:
                self.fail_after = None
                raise OSError("Fixture failure after the platform changed access")
            return ""
        raise AssertionError(args)


class FakeProbe:
    def __init__(self, emulator, transcript):
        self.emulator = emulator
        emulator.events.append("instrumentation-start")
        # am instrument restarts the target process, invalidating its previous listener instance.
        emulator.connected = emulator.allowed and emulator.reconnect

    def call(self, command, ready=False):
        assert command == "status"
        if ready:
            if not self.emulator.ready:
                return None
            self.emulator.instrumentation_ready = True
            self.emulator.events.append("instrumentation-ready")
        return {"listenerConnected": self.emulator.connected}

    def close(self):
        self.emulator.events.append("instrumentation-stop")


if __name__ == "__main__":
    unittest.main()
