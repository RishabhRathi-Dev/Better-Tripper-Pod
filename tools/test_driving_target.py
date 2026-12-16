"""The integrated app must be the only launcher used for emulator checks."""

import unittest

from driving_test import APP, LAUNCHER, LAUNCH_INTENT, SERIAL, DrivingFailure, Emulator


class LabEmulator(Emulator):
    def __init__(self, serial=SERIAL):
        super().__init__("adb", serial, False)
        self.launchers = LAUNCHER
        self.evidence = "absent"
        self.package = ("versionName=11.129.0103\nDEBUGGABLE\nandroid.permission.BLUETOOTH_SCAN: granted=false\n"
                        "android.permission.BLUETOOTH_CONNECT: granted=false")

    def command(self, *args):
        if args == ("emu", "avd", "name"):
            # Windows ADB can return CR-CR-LF, normalized to two line breaks.
            return "BetterTripperRootlessLab\n\nOK"
        raise AssertionError(args)

    def shell(self, *args):
        if args[:4] == ("run-as", APP, "sh", "-c"):
            return self.evidence
        return {
            ("getprop", "ro.boot.qemu"): "1",
            ("getprop", "ro.build.type"): "user",
            ("id",): "uid=2000(shell)",
            ("am", "get-current-user"): "0",
            ("dumpsys", "power"): "mWakefulness=Awake",
            ("cmd", "package", "query-activities", "--components", *LAUNCH_INTENT): self.launchers,
            ("dumpsys", "package", APP): self.package,
            ("dumpsys", "activity", "instrumentation"): "",
            ("dumpsys", "activity", "services", APP): "",
        }[args]


class DrivingTargetTest(unittest.TestCase):
    def test_accepts_only_the_maps_launcher(self):
        emulator = LabEmulator()
        emulator.check_target()
        pod = f"{APP}/dev.bettertripperpod.MainActivity"
        for launchers in ("", pod, f"{LAUNCHER}\n{pod}"):
            emulator.launchers = launchers
            with self.subTest(launchers=launchers), self.assertRaisesRegex(DrivingFailure, "one Maps launcher"):
                emulator.check_target()

    def test_rejects_other_devices_bluetooth_access_and_remembered_pods(self):
        with self.assertRaises(DrivingFailure):
            LabEmulator("different-device").check_target()
        emulator = LabEmulator()
        emulator.evidence = "present"
        with self.assertRaisesRegex(DrivingFailure, "remembered"):
            emulator.check_target()
        emulator = LabEmulator()
        emulator.package = emulator.package.replace("granted=false", "granted=true")
        with self.assertRaisesRegex(DrivingFailure, "Bluetooth"):
            emulator.check_target()


if __name__ == "__main__":
    unittest.main()
