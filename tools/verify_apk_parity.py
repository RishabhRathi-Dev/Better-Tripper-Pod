"""Verify feature and permission parity in Gradle's private Pod archives."""

import argparse
from pathlib import Path
import xml.etree.ElementTree as ET
import zipfile

ANDROID = "{http://schemas.android.com/apk/res/android}"
PACKAGE = "dev.bettertripperpod"
FEATURES = {
    "MainActivity", "AppearanceActivity", "MapsProbeActivity", "PodBenchActivity",
    "PodDisplayPreviewActivity", "PodSessionPreviewActivity", "PodHardwareActivity",
    "PodConnectionLogActivity", "RouteTestActivity", "MapsSettingsActivity",
    "PodHardwareService", "PodHardwarePresenceService", "MockRouteReplayService",
}
PERMISSIONS = {
    "BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "ACCESS_MOCK_LOCATION",
    "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_CONNECTED_DEVICE", "FOREGROUND_SERVICE_LOCATION", "POST_NOTIFICATIONS",
    "REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE", "REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND",
    "FOREGROUND_SERVICE_SPECIAL_USE", "WAKE_LOCK",
}


def inspect_manifest(path, package, *, release=False):
    manifest = ET.parse(path).getroot()
    if manifest.get("package") != package:
        raise ValueError("Unexpected application ID")
    app = manifest.find("application")
    if app is None or release and app.get(ANDROID + "debuggable", "false") != "false":
        raise ValueError("Release must not be debuggable")
    receiver_permission = package + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    requested = {node.get(ANDROID + "name") for node in manifest if node.tag.startswith("uses-permission")}
    expected = {"android.permission." + name for name in PERMISSIONS}
    if requested - {receiver_permission} != expected:
        raise ValueError(f"Unexpected permissions: {requested ^ expected}")
    declarations = {node.get(ANDROID + "name"): node.get(ANDROID + "protectionLevel") for node in manifest.findall("permission")}
    if receiver_permission in requested and declarations.get(receiver_permission) not in {"signature", "0x2"}:
        raise ValueError("Local receiver permission must be signature protected")
    components = {node.get(ANDROID + "name"): node for node in app if node.tag in {"activity", "activity-alias", "service", "receiver", "provider"}}
    if not FEATURES <= {name.rsplit(".", 1)[-1] for name in components}:
        raise ValueError("An app feature is missing")
    exported = {name for name, node in components.items() if node.get(ANDROID + "exported") == "true"}
    if exported != {PACKAGE + ".MainActivity", PACKAGE + ".ble.PodHardwarePresenceService"}:
        raise ValueError("Unexpected exported component")
    if components[PACKAGE + ".ble.PodHardwarePresenceService"].get(ANDROID + "permission") != "android.permission.BIND_COMPANION_DEVICE_SERVICE":
        raise ValueError("Companion presence must be system-permission protected")
    if any(node.get(ANDROID + "name") in {"android.intent.category.LAUNCHER",
                                         "android.service.notification.NotificationListenerService"}
           or node.get(ANDROID + "permission") == "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"
           for node in app.iter()):
        raise ValueError("Pod must not expose its own launcher or notification listener")
    return {(node.tag, name, node.get(ANDROID + "foregroundServiceType")) for name, node in components.items()}


def verify(debug_manifest, release_manifest, debug_apk, release_apk):
    debug = inspect_manifest(debug_manifest, PACKAGE + ".payload")
    release = inspect_manifest(release_manifest, PACKAGE + ".payload", release=True)
    if debug != release:
        raise ValueError("Debug and release component sets differ")
    with zipfile.ZipFile(debug_apk) as first, zipfile.ZipFile(release_apk) as second:
        first_assets = {name: first.read(name) for name in first.namelist() if name.startswith("assets/gps-replay/")}
        second_assets = {name: second.read(name) for name in second.namelist() if name.startswith("assets/gps-replay/")}
        if len(first_assets) != 2 or first_assets != second_assets:
            raise ValueError("Route replay assets must be present and identical in both variants")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("debug_manifest", "release_manifest", "debug_apk", "release_apk"):
        parser.add_argument(name, type=Path)
    args = parser.parse_args()
    verify(**vars(args))
    print("PASS debug/release features, permissions, component protection, and replay assets")
