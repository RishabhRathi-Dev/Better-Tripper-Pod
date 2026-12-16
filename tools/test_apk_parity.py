"""Ensure packaging checks reject missing features and weakened component protection."""

import io
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET
from verify_apk_parity import ANDROID, PACKAGE, inspect_manifest


class ApkParityTest(unittest.TestCase):
    def manifest(self):
        root = ET.parse(Path(__file__).resolve().parents[1] / "app/src/main/AndroidManifest.xml").getroot()
        root.set("package", PACKAGE + ".payload")
        app = root.find("application")
        for child in list(app):
            if child.get("{http://schemas.android.com/tools}node") == "remove":
                app.remove(child)
                continue
            name = child.get(ANDROID + "name", "")
            if name.startswith("."):
                child.set(ANDROID + "name", PACKAGE + name)
        return root

    def inspect(self, root):
        return inspect_manifest(io.BytesIO(ET.tostring(root)), PACKAGE + ".payload", release=True)

    def test_shared_manifest_has_all_features_without_internet_permission(self):
        self.assertTrue(self.inspect(self.manifest()))

    def test_missing_feature_or_new_external_access_fails(self):
        root = self.manifest()
        app = root.find("application")
        app.remove(next(n for n in app if n.get(ANDROID + "name") == PACKAGE + ".PodBenchActivity"))
        with self.assertRaises(ValueError):
            self.inspect(root)
        root = self.manifest()
        ET.SubElement(root, "uses-permission", {ANDROID + "name": "android.permission.INTERNET"})
        with self.assertRaises(ValueError):
            self.inspect(root)

    def test_exported_or_unprotected_services_fail(self):
        for service, attribute, value in [
            ("ble.PodHardwareService", "exported", "true"),
            ("ble.PodHardwarePresenceService", "permission", ""),
        ]:
            root = self.manifest()
            node = next(n for n in root.find("application") if n.get(ANDROID + "name") == PACKAGE + "." + service)
            node.set(ANDROID + attribute, value)
            with self.assertRaises(ValueError):
                self.inspect(root)

    def test_no_companion_launcher_or_listener(self):
        for element, name in (("category", "android.intent.category.LAUNCHER"),
                              ("action", "android.service.notification.NotificationListenerService")):
            root = self.manifest()
            ET.SubElement(root.find("application/activity/intent-filter"), element, {ANDROID + "name": name})
            with self.assertRaisesRegex(ValueError, "launcher or notification listener"):
                self.inspect(root)


if __name__ == "__main__":
    unittest.main()
