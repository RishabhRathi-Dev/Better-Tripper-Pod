"""Inspect and validate isolated in-process Pod payloads without installing APKs.

Uses APK bytes directly for DEX definitions, resources and Android manifests.
Passing structural checks is not runtime or hardware acceptance.
"""
from __future__ import annotations

import argparse
from collections import Counter
import hashlib
import io
import json
from pathlib import Path
import re
import struct
import xml.etree.ElementTree as ET
import zipfile
import zlib

ROOT = Path(__file__).resolve().parents[1]
ANDROID = "{http://schemas.android.com/apk/res/android}"
TOOLS = "{http://schemas.android.com/tools}"
POD_PACKAGE = "dev.bettertripperpod"
COMPONENT_TAGS = {"activity", "activity-alias", "service", "receiver", "provider"}
DEX_NAME = re.compile(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex")
FGS_TYPES = {"dataSync": 1, "mediaPlayback": 2, "phoneCall": 4, "location": 8,
             "connectedDevice": 16, "mediaProjection": 32, "camera": 64,
             "microphone": 128, "health": 256, "remoteMessaging": 512,
             "systemExempted": 1024, "shortService": 2048, "mediaProcessing": 8192,
             "specialUse": 0x40000000}

# Each row is an audited user capability, not a claim that class presence proves it works.
FEATURES = {
    "pairing": {"components": ["PodBenchActivity", "ble.PodHardwareService"],
                "sources": ["PodBenchActivity.kt", "ble/PodBenchTransport.kt", "ble/PodHardwareEvidence.kt"],
                "tests": ["PodBenchWriteScopeTest", "PodHardwareRecordTest", "PodCodecTest"]},
    "guidance_and_safety": {"components": ["MainActivity", "PodHardwareActivity", "ble.PodHardwareService"],
                "sources": ["LivePodGuidanceControls.kt", "maps/MapsAttachment.kt", "ble/PodBenchWriteScope.kt"],
                "tests": ["PodMirrorWriteStateTest", "PodConnectionPolicyTest", "MapsTripSessionTest", "ExpandedGuidanceTest"]},
    "reconnect_and_presence": {"components": ["PodHardwareActivity", "ble.PodHardwarePresenceService"],
                "sources": ["ble/PodCompanionPresence.kt", "ble/PodReconnectBackoff.kt", "ble/PodHardwareService.kt"],
                "tests": ["PodCompanionAssociationTest", "PodReconnectBackoffTest", "PodSessionControllerTest"]},
    "clock": {"components": ["PodHardwareActivity", "ble.PodHardwareService"],
                "sources": ["ble/PodHardwareService.kt", "ble/PodBenchTransport.kt"],
                "tests": ["PodSessionControllerTest", "PodConnectionPolicyTest"]},
    "gps_compass": {"components": ["PodHardwareActivity", "ble.PodHardwareService"],
                "sources": ["PodDisplayControls.kt", "ble/PodDisplayPreferences.kt", "route/ForegroundCourse.kt"],
                "tests": ["PodCompassPreferenceTest", "CarriedCompassTest", "PodCompassRefreshTest"]},
    "mounted_compass": {"components": ["PodHardwareActivity", "ble.PodHardwareService"],
                "sources": ["MountedCompassControls.kt", "route/MountedCompassSource.kt", "route/MagneticSensorFusion.kt"],
                "tests": ["AssistedMountCalibrationTest", "MountedCompassTest", "MountedCompassConfirmationTest", "MountedCompassAuthorizationTest"]},
    "appearance": {"components": ["AppearanceActivity", "PodHardwareActivity"],
                "sources": ["AppearanceActivity.kt", "ui/AppAppearance.kt", "PodDisplayControls.kt"],
                "tests": ["AppAppearanceTest", "PodDisplayPolicyTest"]},
    "diagnostics": {"components": ["MapsProbeActivity", "PodConnectionLogActivity", "PodDisplayPreviewActivity", "PodSessionPreviewActivity"],
                "sources": ["VariantTools.kt", "diagnostics/RideDiagnostics.kt", "ble/PodTransportTimeline.kt"],
                "tests": ["RideDiagnosticEventTest", "PodTransportTimelineTest", "FakeGuidanceSinkTest"]},
    "maps_symbols_and_trip_consent": {"components": ["MapsSettingsActivity", "MapsProbeActivity", "MainActivity"],
                "sources": ["MapsSettingsActivity.kt", "maps/EmbeddedSymbolSettings.kt", "maps/EmbeddedMapsSource.kt",
                            "EmbeddedMapsControls.kt", "MapsTripOptions.kt"],
                "tests": ["EmbeddedSymbolSettingsTest", "EmbeddedMapsSourceTest", "MapsContinuationReviewTest",
                          "EmbeddedMapsSymbolRecognizerTest"]},
    "share_and_route_editor": {"components": ["MainActivity"],
                "sources": ["MainActivity.kt", "maps/SharedPlaceImport.kt", "ui/RouteEditor.kt", "maps/MapsLauncher.kt"],
                "tests": ["SharedPlaceImportTest", "MapsLauncherTest", "RouteEditorViewModelTest", "DestinationViewModelTest"]},
    "offline_preparation": {"components": ["MainActivity"],
                "sources": ["OfflinePreparation.kt", "maps/MapsLauncher.kt"], "tests": ["MapsLauncherTest"]},
    "driving_simulation_and_replay": {"components": ["RouteTestActivity", "route.MockRouteReplayService"],
                "sources": ["RouteTestActivity.kt", "route/MockRouteReplayService.kt", "route/DebugRoutePlayback.kt"],
                "tests": ["DebugRoutePlaybackTest", "test_driving_routes", "test_driving_guidance"]},
}


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def bounded(data, offset, length):
    if offset < 0 or length < 0 or offset + length > len(data):
        raise ValueError("Binary section exceeds file bounds")
    return data[offset:offset + length]


def u16(data, offset):
    return struct.unpack("<H", bounded(data, offset, 2))[0]


def u32(data, offset):
    return struct.unpack("<I", bounded(data, offset, 4))[0]


def chunks(data, start=0, end=None):
    end = len(data) if end is None else end
    offset = start
    while offset < end:
        kind, header, size = struct.unpack("<HHI", bounded(data, offset, 8))
        if header < 8 or size < header or offset + size > end:
            raise ValueError("Malformed Android resource/XML chunk")
        yield kind, offset, header, size
        offset += size
    if offset != end:
        raise ValueError("Chunk alignment exceeds parent")


def string_pool(data, offset, header, size):
    if header < 28:
        raise ValueError("Short string pool header")
    count, styles, flags, start, style_start = (u32(data, offset + n) for n in (8, 12, 16, 20, 24))
    if count > 1_000_000 or header + 4 * (count + styles) > size or not header <= start <= size:
        raise ValueError("Invalid string pool table")
    limit = offset + (style_start if style_start else size)
    values = []
    def length(at, utf8):
        first = bounded(data, at, 1)[0] if utf8 else u16(data, at)
        step, mask = (1, 0x80) if utf8 else (2, 0x8000)
        if first & mask:
            second = bounded(data, at + step, 1)[0] if utf8 else u16(data, at + step)
            return ((first & (mask - 1)) << (8 if utf8 else 16)) | second, at + step * 2
        return first, at + step
    for index in range(count):
        at = offset + start + u32(data, offset + header + index * 4)
        if not offset + start <= at < limit:
            raise ValueError("String offset exceeds pool")
        if flags & 0x100:
            _, at = length(at, True)
            length_bytes, at = length(at, True)
            if at + length_bytes + 1 > limit or data[at + length_bytes] != 0:
                raise ValueError("Unterminated UTF-8 resource string")
            value = bounded(data, at, length_bytes).decode("utf-8")
        else:
            length_chars, at = length(at, False)
            if at + length_chars * 2 + 2 > limit or u16(data, at + length_chars * 2) != 0:
                raise ValueError("Unterminated UTF-16 resource string")
            value = bounded(data, at, length_chars * 2).decode("utf-16-le")
        values.append(value)
    return values


def manifest_xml(data):
    if data.lstrip().startswith(b"<"):
        return ET.fromstring(data)
    if u16(data, 0) != 3 or u32(data, 4) != len(data):
        raise ValueError("Expected binary Android XML")
    strings, stack, root = None, [], None
    def string(index):
        if strings is None or not 0 <= index < len(strings):
            raise ValueError("XML string index is invalid")
        return strings[index]
    def qualified(ns, name):
        return ("{" + string(ns) + "}" if ns != 0xFFFFFFFF else "") + string(name)
    for kind, offset, header, size in chunks(data, u16(data, 2)):
        if kind == 1:
            if strings is not None:
                raise ValueError("Duplicate XML string pool")
            strings = string_pool(data, offset, header, size)
        elif kind == 0x0102:
            if header != 16 or size < 36:
                raise ValueError("Invalid start element")
            node = ET.Element(qualified(u32(data, offset + 16), u32(data, offset + 20)))
            start, stride, count = (u16(data, offset + n) for n in (24, 26, 28))
            if stride < 20 or start < 20 or 16 + start + count * stride > size:
                raise ValueError("Invalid XML attributes")
            for index in range(count):
                at = offset + 16 + start + index * stride
                name = qualified(u32(data, at), u32(data, at + 4))
                if name in node.attrib:
                    raise ValueError("Duplicate XML attribute")
                raw, value_type, value = u32(data, at + 8), data[at + 15], u32(data, at + 16)
                if u16(data, at + 12) != 8:
                    raise ValueError("Invalid typed XML value")
                if raw != 0xFFFFFFFF:
                    text = string(raw)
                elif value_type == 3:
                    text = string(value)
                elif value_type in (1, 2):
                    text = ("@" if value_type == 1 else "?") + f"0x{value:08x}"
                elif value_type == 0x12:
                    text = "true" if value else "false"
                elif value_type in (0x10, 0x11):
                    text = str(value) if value_type == 0x10 else f"0x{value:x}"
                else:
                    text = f"typed:{value_type}:{value}"
                node.set(name, text)
            if stack:
                stack[-1].append(node)
            elif root is not None:
                raise ValueError("Multiple XML root elements")
            else:
                root = node
            stack.append(node)
        elif kind == 0x0103:
            if not stack or stack[-1].tag != qualified(u32(data, offset + 16), u32(data, offset + 20)):
                raise ValueError("Mismatched XML end element")
            stack.pop()
        elif kind not in (0x0180, 0x0100, 0x0101, 0x0104):
            raise ValueError(f"Unsupported XML chunk {kind:#x}")
    if root is None or stack:
        raise ValueError("Incomplete XML tree")
    return root


def resource_packages(data):
    if u16(data, 0) != 2 or u16(data, 2) < 12 or u32(data, 4) != len(data):
        raise ValueError("Expected a complete resources.arsc table")
    result = []
    for kind, offset, header, size in chunks(data, u16(data, 2)):
        if kind == 0x0200:
            if header < 284:
                raise ValueError("Short resource package header")
            package_id = u32(data, offset + 8)
            if not 1 <= package_id <= 255:
                raise ValueError("Invalid resource package ID")
            name = bounded(data, offset + 12, 256).decode("utf-16-le").split("\0", 1)[0]
            result.append({"id": package_id, "name": name})
    if len(result) != u32(data, 8) or len({row["id"] for row in result}) != len(result):
        raise ValueError("Resource package count or IDs are ambiguous")
    return result


def dex_classes(data):
    if len(data) < 112 or data[:4] != b"dex\n" or data[4:8] not in (b"035\0", b"037\0", b"038\0", b"039\0", b"040\0"):
        raise ValueError("Unsupported or truncated DEX format")
    if u32(data, 32) != len(data) or u32(data, 36) != 112 or u32(data, 40) != 0x12345678:
        raise ValueError("DEX size/header/endian mismatch")
    if data[12:32] != hashlib.sha1(data[32:]).digest() or u32(data, 8) != zlib.adler32(data[12:]) & 0xFFFFFFFF:
        raise ValueError("DEX integrity checksum mismatch")
    string_count, string_offset, type_count, type_offset = (u32(data, at) for at in (56, 60, 64, 68))
    class_count, class_offset = u32(data, 96), u32(data, 100)
    bounded(data, string_offset, string_count * 4)
    bounded(data, type_offset, type_count * 4)
    bounded(data, class_offset, class_count * 32)
    result = []
    for index in range(class_count):
        type_index = u32(data, class_offset + index * 32)
        if type_index >= type_count:
            raise ValueError("DEX class type index out of range")
        string_index = u32(data, type_offset + type_index * 4)
        if string_index >= string_count:
            raise ValueError("DEX descriptor string index out of range")
        at = u32(data, string_offset + string_index * 4)
        for length_byte in range(5):
            part = bounded(data, at, 1)[0]
            at += 1
            if not part & 0x80:
                break
        else:
            raise ValueError("Invalid DEX string length")
        end = data.find(b"\0", at)
        if end < 0 or end - at > 65535:
            raise ValueError("Unterminated DEX descriptor")
        descriptor = data[at:end].decode("utf-8")
        if not descriptor.startswith("L") or not descriptor.endswith(";"):
            raise ValueError("Invalid DEX class descriptor")
        result.append(descriptor)
    return result


def dex_defined_methods(data, descriptor):
    """Return declared method signatures/access flags, not mere references to names."""
    classes = dex_classes(data)
    if descriptor not in classes:
        return {}
    class_offset = u32(data, 100) + classes.index(descriptor) * 32
    at = u32(data, class_offset + 24)
    if not at:
        return {}
    def uleb(offset):
        value = 0
        for index in range(5):
            item = bounded(data, offset + index, 1)[0]
            value |= (item & 0x7F) << (index * 7)
            if not item & 0x80:
                return value, offset + index + 1
        raise ValueError("Invalid class-data ULEB128")
    def string(index):
        if index >= u32(data, 56):
            raise ValueError("Method string index exceeds DEX")
        offset = u32(data, u32(data, 60) + index * 4)
        _, offset = uleb(offset)
        end = data.find(b"\0", offset)
        if end < 0:
            raise ValueError("Method string is unterminated")
        return data[offset:end].decode("utf-8")
    def type_name(index):
        if index >= u32(data, 64):
            raise ValueError("Method type index exceeds DEX")
        return string(u32(data, u32(data, 68) + index * 4))
    counts = []
    for _ in range(4):
        count, at = uleb(at)
        counts.append(count)
    for _ in range(counts[0] + counts[1]):
        _, at = uleb(at)
        _, at = uleb(at)
    methods = {}
    for count in counts[2:]:
        method_index = 0
        for _ in range(count):
            delta, at = uleb(at)
            flags, at = uleb(at)
            _, at = uleb(at)
            method_index += delta
            if method_index >= u32(data, 88):
                raise ValueError("Declared method index exceeds DEX")
            item = u32(data, 92) + method_index * 8
            proto_index, name_index = u16(data, item + 2), u32(data, item + 4)
            if proto_index >= u32(data, 72):
                raise ValueError("Method prototype exceeds DEX")
            proto = u32(data, 76) + proto_index * 12
            returns = type_name(u32(data, proto + 4))
            parameters_at = u32(data, proto + 8)
            parameters = []
            if parameters_at:
                length = u32(data, parameters_at)
                bounded(data, parameters_at + 4, length * 2)
                parameters = [type_name(u16(data, parameters_at + 4 + index * 2)) for index in range(length)]
            methods[string(name_index) + "(" + "".join(parameters) + ")" + returns] = flags
    return methods


def class_name(name, package):
    if not name:
        raise ValueError("Component name is empty")
    return package + name if name.startswith(".") else name if "." in name else package + "." + name


def matches_activity_intent(node, action, category, mime_type=None):
    # Android resolves one filter at a time. Combining attributes from separate
    # filters would accept a launcher or share target that cannot actually open.
    if node.tag not in {"activity", "activity-alias"}:
        return False
    for intent in node.findall("intent-filter"):
        if not any(a.get(ANDROID + "name") == action for a in intent.findall("action")):
            continue
        if not any(c.get(ANDROID + "name") == category for c in intent.findall("category")):
            continue
        data = intent.findall("data")
        if mime_type is None:
            if not data:
                return True
        elif any(d.get(ANDROID + "mimeType") == mime_type for d in data) and not any(
                d.get(ANDROID + "scheme") for d in data):
            return True
    return False


def manifest_inventory(root, default_package=POD_PACKAGE):
    package = root.get("package", default_package)
    application = root.find("application")
    if application is None:
        raise ValueError("Manifest has no application")
    components = {}
    for node in application:
        if node.tag not in COMPONENT_TAGS or node.get(TOOLS + "node") == "remove":
            continue
        name = class_name(node.get(ANDROID + "name"), package)
        if name in components:
            raise ValueError("Duplicate manifest component " + name)
        components[name] = {"kind": node.tag, "attributes": dict(node.attrib),
                            "launcher": matches_activity_intent(node, "android.intent.action.MAIN", "android.intent.category.LAUNCHER"),
                            "text_share": matches_activity_intent(node, "android.intent.action.SEND", "android.intent.category.DEFAULT", "text/plain"),
                            "actions": sorted({item.get(ANDROID + "name") for item in node.findall("intent-filter/action")}),
                            "categories": sorted({item.get(ANDROID + "name") for item in node.findall("intent-filter/category")}),
                            "mime_types": sorted({item.get(ANDROID + "mimeType") for item in node.findall("intent-filter/data") if item.get(ANDROID + "mimeType")}),
                            "properties": {item.get(ANDROID + "name"): dict(item.attrib) for item in node.findall("property")}}
    requested = {node.get(ANDROID + "name"): dict(node.attrib) for node in root if node.tag.startswith("uses-permission")}
    sdk = root.find("uses-sdk")
    return {"package": package, "application": dict(application.attrib), "components": components,
            "sdk": dict(sdk.attrib) if sdk is not None else {},
            "permissions": requested}


def apk_inventory(path_or_bytes):
    data = path_or_bytes if isinstance(path_or_bytes, bytes) else Path(path_or_bytes).read_bytes()
    with zipfile.ZipFile(io.BytesIO(data)) as apk:
        names = apk.namelist()
        if len(names) != len(set(names)):
            raise ValueError("APK contains duplicate ZIP entry names")
        if any(name.startswith("/") or "\\" in name or ".." in name.split("/") for name in names):
            raise ValueError("APK entry path is unsafe")
        entries = {name: sha256(apk.read(name)) for name in names if not name.endswith("/")}
        definitions = {}
        for name in names:
            if DEX_NAME.fullmatch(name):
                for descriptor in dex_classes(apk.read(name)):
                    if descriptor in definitions:
                        raise ValueError("Duplicate DEX definition " + descriptor)
                    definitions[descriptor] = name
        return {"sha256": sha256(data), "entries": entries, "classes": definitions,
                "resources": resource_packages(apk.read("resources.arsc")),
                "manifest": manifest_inventory(manifest_xml(apk.read("AndroidManifest.xml"))),
                "native": {name: digest for name, digest in entries.items() if name.startswith("lib/")},
                "assets": {name: digest for name, digest in entries.items() if name.startswith("assets/")}}


def source_inventory(root=ROOT):
    source = root / "app/src/main/kotlin/dev/bettertripperpod"
    tests = list((root / "app/src/test").rglob("*Test.kt")) + list((root / "core/src/test").rglob("*Test.kt")) + list((root / "tools").glob("test_*.py"))
    test_names = {path.stem for path in tests}
    features = {}
    for name, value in FEATURES.items():
        paths = [source / item for item in value["sources"]]
        missing = [str(path.relative_to(root)) for path in paths if not path.is_file()]
        if missing:
            raise ValueError("Missing audited feature source: " + ", ".join(missing))
        if set(value["tests"]) - test_names:
            raise ValueError("Missing feature regression suite: " + name)
        features[name] = {**value, "source_sha256": {str(path.relative_to(root)).replace("\\", "/"): sha256(path.read_bytes()) for path in paths}}
    manifest = manifest_inventory(ET.parse(root / "app/src/main/AndroidManifest.xml").getroot())
    return {"schema": 1, "features": features, "manifest": manifest,
            "replay_assets": {str(path.relative_to(root / "app/src/main")).replace("\\", "/"): sha256(path.read_bytes())
                              for path in sorted((root / "app/src/main/assets/gps-replay").glob("*")) if path.is_file()},
            "limits": "Source/component inventory does not prove runtime reachability, source adaptation, hardware compatibility or feature completion."}


def fgs_mask(value):
    if not value:
        return 0
    if value.startswith("0x") or value.isdigit():
        return int(value, 0) if value.startswith("0x") else int(value)
    values = value.split("|")
    if any(item not in FGS_TYPES for item in values):
        raise ValueError("Unknown foreground-service type")
    return sum(FGS_TYPES[item] for item in set(values))


def validate_app_entries(manifest, *, integrated):
    # Maps also declares a projection service with MAIN/LAUNCHER. Only an
    # activity or an activity alias creates an app icon.
    components = manifest["components"]
    launchers = {name for name, item in components.items() if item["launcher"]}
    expected = {"com.google.android.maps.MapsActivity"} if integrated else set()
    if launchers != expected:
        raise ValueError("Missing Maps launcher or separate launcher added: " + repr(sorted(launchers)))
    for name in launchers:
        launcher = components[name]
        if (launcher["kind"] != "activity" or launcher["attributes"].get(ANDROID + "exported") != "true"
                or launcher["attributes"].get(ANDROID + "enabled", "true") != "true"
                or manifest["application"].get(ANDROID + "enabled", "true") != "true"):
            raise ValueError("Maps launcher must be enabled and exported")
    for name, item in components.items():
        attrs = item["attributes"]
        if (attrs.get(ANDROID + "permission") == "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"
                or "android.service.notification.NotificationListenerService" in item["actions"]):
            raise ValueError("Maps guidance must not require a notification listener: " + name)
        if not name.startswith(POD_PACKAGE + "."):
            continue
        if attrs.get(ANDROID + "process"):
            raise ValueError("Pod component must stay in the Maps main process: " + name)
        # Handle the source values and AAPT's compiled integer enum values.
        if (ANDROID + "taskAffinity" in attrs
                or attrs.get(ANDROID + "documentLaunchMode", "none") not in {"none", "0", "0x0"}
                or attrs.get(ANDROID + "launchMode", "standard") not in {"standard", "singleTop", "0", "1", "0x0", "0x1"}):
            raise ValueError("Pod controls must share the Maps task: " + name)
    main = components.get(POD_PACKAGE + ".MainActivity")
    if main is None or "android.intent.category.LAUNCHER" in main["categories"] or "android.intent.action.MAIN" in main["actions"]:
        raise ValueError("Embedded Pod must not add a separate launcher")
    if main["attributes"].get(ANDROID + "exported") != "true" or not main["text_share"]:
        raise ValueError("Reviewed text/plain share import must remain reachable")
    return sorted(launchers)


def validate_components(inventory, source, inherited_permissions=None):
    manifest = inventory["manifest"]
    components = manifest["components"]
    expected = source["manifest"]["components"]
    for name, previous in expected.items():
        current = components.get(name)
        if current is None or current["kind"] != previous["kind"]:
            raise ValueError("Missing or changed Pod feature component: " + name)
        descriptor = "L" + name.replace(".", "/") + ";"
        if descriptor not in inventory["payload_classes"]:
            raise ValueError("Pod component has no payload class definition: " + name)
        attrs = current["attributes"]
        if name != POD_PACKAGE + ".MainActivity" and attrs.get(ANDROID + "exported", "false") != previous["attributes"].get(ANDROID + "exported", "false"):
            raise ValueError("Pod component export boundary changed: " + name)
        required_permission = previous["attributes"].get(ANDROID + "permission")
        if required_permission and attrs.get(ANDROID + "permission") != required_permission:
            raise ValueError("Protected Pod service lost its system permission: " + name)
        required_types = fgs_mask(previous["attributes"].get(ANDROID + "foregroundServiceType"))
        if required_types != fgs_mask(attrs.get(ANDROID + "foregroundServiceType")):
            raise ValueError("Pod foreground-service types changed: " + name)
        if current["properties"] != previous["properties"]:
            raise ValueError("Pod component properties changed: " + name)
        for value in attrs.values():
            if isinstance(value, str) and re.match(r"[@?]0x80[0-9a-fA-F]{6}$", value):
                raise ValueError("System-visible Pod component references embedded-only resources: " + name)
    for name, value in components.items():
        if name.startswith(POD_PACKAGE + ".") and value["kind"] == "provider":
            raise ValueError("Payload providers must not initialize in the host process")
        if name.startswith(POD_PACKAGE + ".") and value["attributes"].get(ANDROID + "exported") == "true" and name not in {
            POD_PACKAGE + ".MainActivity", POD_PACKAGE + ".ble.PodHardwarePresenceService"
        }:
            raise ValueError("Unexpected exported Pod entry point: " + name)
    requested = manifest["permissions"]
    for name, attrs in source["manifest"]["permissions"].items():
        if name not in requested:
            raise ValueError("Embedded feature permission missing: " + name)
        if name == "android.permission.BLUETOOTH_SCAN" and name not in (inherited_permissions or {}):
            flag = requested[name].get(ANDROID + "usesPermissionFlags")
            if flag not in ("neverForLocation", "0x10000", "65536"):
                raise ValueError("Pod Bluetooth scan neverForLocation boundary missing")


def validate_embedding(host_path, payload_path, embedded_path, contract, source=None):
    if contract.get("schema") != 1 or contract.get("mode") != "isolated-payload":
        raise ValueError("Unknown embedding architecture contract")
    if contract.get("replaced_components"):
        raise ValueError("All Pod feature components are required")
    host, payload, embedded = (apk_inventory(path) for path in (host_path, payload_path, embedded_path))
    if host["sha256"] != contract["host_sha256"] or payload["sha256"] != contract["payload_sha256"]:
        raise ValueError("Frozen input APK hash changed")
    entry = contract["payload_entry"]
    if not entry.startswith("assets/") or entry not in embedded["assets"] or embedded["assets"][entry] != payload["sha256"]:
        raise ValueError("Embedded payload asset does not match the frozen APK")
    if {item["id"] for item in payload["resources"]} != {0x80}:
        raise ValueError("Payload resources must use isolated package ID 0x80")
    if embedded["entries"].get("resources.arsc") != host["entries"].get("resources.arsc") or embedded["native"] != host["native"]:
        raise ValueError("Host resource table or native libraries changed")
    changed = {name for name, digest in host["entries"].items()
               if name not in embedded["entries"] or embedded["entries"][name] != digest}
    # Signing metadata legitimately changes; every other change is explicit.
    def signing_metadata(name):
        return re.fullmatch(r"META-INF/(?:[^/]+\.(?:RSA|DSA|EC|SF)|MANIFEST\.MF)", name, re.IGNORECASE) is not None
    changed = {name for name in changed if not signing_metadata(name)}
    allowed = set(contract["allowed_host_changes"])
    if changed != allowed or allowed != {"AndroidManifest.xml", "classes2.dex", "classes6.dex"}:
        raise ValueError("Unexpected host APK content change: " + ", ".join(sorted(changed - allowed)))
    helper_dex = contract.get("helper_dex", "classes9.dex")
    if DEX_NAME.fullmatch(helper_dex) is None or helper_dex in host["entries"]:
        raise ValueError("Helper DEX must be a new explicitly scoped root entry")
    if "helper_dex" in contract:
        last_dex = max(int(name[7:-4] or "1") for name in host["entries"] if DEX_NAME.fullmatch(name))
        if helper_dex != f"classes{last_dex + 1}.dex":
            raise ValueError("Explicit helper DEX must immediately follow the frozen host DEX sequence")
    added_entries = set(embedded["entries"]) - set(host["entries"])
    if {name for name in added_entries if not signing_metadata(name)} != {entry, helper_dex}:
        raise ValueError("Unexpected added host ZIP entries")
    if not set(host["classes"]) <= set(embedded["classes"]):
        raise ValueError("An original Maps class was removed")
    added = set(embedded["classes"]) - set(host["classes"])
    prefixes = contract["bootstrap_class_prefixes"]
    if set(prefixes) != {"Ldev/bettertripperpod/host/", "Ldev/bettertripperpod/bridge/"}:
        raise ValueError("Bootstrap namespaces must be explicitly scoped to Pod integration")
    if any(not any(name.startswith(prefix) for prefix in prefixes) for name in added):
        raise ValueError("Payload classes escaped isolation into host DEX")
    if any(embedded["classes"][name] != helper_dex for name in added):
        raise ValueError("Bootstrap classes must stay in the explicitly scoped helper DEX")
    factory = contract["application_factory"]
    if embedded["manifest"]["application"].get(ANDROID + "appComponentFactory") != factory:
        raise ValueError("Embedding component factory is not installed")
    if "L" + factory.replace(".", "/") + ";" not in added:
        raise ValueError("Embedding component factory class is absent")
    if embedded["manifest"]["package"] != host["manifest"]["package"]:
        raise ValueError("Host application ID changed")
    if embedded["manifest"]["application"].get(ANDROID + "allowBackup") != "false":
        raise ValueError("Integrated Pod storage must remain excluded from backup")
    if embedded["manifest"]["application"].get(ANDROID + "debuggable", "false") != payload["manifest"]["application"].get(ANDROID + "debuggable", "false"):
        raise ValueError("Host debuggability must match payload variant")
    label = ANDROID + "label"
    host_label = host["manifest"]["application"].get(label)
    if embedded["manifest"]["application"].get(label) not in (host_label, "Better Tripper Pod"):
        raise ValueError("Unreviewed host application label")
    mutable_app_attrs = {ANDROID + name for name in ("appComponentFactory", "allowBackup", "debuggable", "label")}
    original_app_attrs = {key: value for key, value in host["manifest"]["application"].items() if key not in mutable_app_attrs}
    actual_app_attrs = {key: value for key, value in embedded["manifest"]["application"].items() if key not in mutable_app_attrs}
    if original_app_attrs != actual_app_attrs:
        raise ValueError("Unreviewed host application attributes changed")
    if embedded["manifest"]["sdk"].get(ANDROID + "minSdkVersion") != "31":
        raise ValueError("Embedding public APIs require minSdk 31")
    if embedded["manifest"]["sdk"].get(ANDROID + "targetSdkVersion") != host["manifest"]["sdk"].get(ANDROID + "targetSdkVersion"):
        raise ValueError("Host target SDK changed")
    for name, component in host["manifest"]["components"].items():
        if embedded["manifest"]["components"].get(name) != component:
            raise ValueError("Original Maps component changed or disappeared: " + name)
    for name, attrs in host["manifest"]["permissions"].items():
        if embedded["manifest"]["permissions"].get(name) != attrs:
            raise ValueError("Original Maps permission changed or disappeared: " + name)
    forbidden = {"android.permission.ACCESS_BACKGROUND_LOCATION", "android.permission.QUERY_ALL_PACKAGES", "android.permission.MANAGE_EXTERNAL_STORAGE", "android.permission.REQUEST_INSTALL_PACKAGES"}
    new_permissions = set(embedded["manifest"]["permissions"]) - set(host["manifest"]["permissions"])
    if forbidden & new_permissions:
        raise ValueError("Embedding introduced an unrelated broad permission")
    source = source or source_inventory()
    embedded["payload_classes"] = payload["classes"]
    validate_app_entries(payload["manifest"], integrated=False)
    launchers = validate_app_entries(embedded["manifest"], integrated=True)
    validate_components(embedded, source, host["manifest"]["permissions"])
    for name, digest in source["replay_assets"].items():
        if payload["assets"].get(name) != digest:
            raise ValueError("A shipped replay fixture is absent or changed: " + name)
    return {"schema": 1, "structural_contract_passed": True, "host_sha256": host["sha256"],
            "payload_sha256": payload["sha256"], "embedded_sha256": embedded["sha256"],
            "host_class_count": len(host["classes"]), "payload_class_count": len(payload["classes"]),
            "added_root_class_count": len(added), "added_root_classes": sorted(added), "helper_dex": helper_dex,
            "overlapping_class_descriptors_isolated_in_payload": len(set(host["classes"]) & set(payload["classes"])),
            "payload_resource_packages": payload["resources"], "payload_native": payload["native"],
            "feature_components": sorted(source["manifest"]["components"]), "launchers": launchers,
            "limits": ["Class-loader routing and resource/native resolution still require Android runtime tests.",
                       "Source adaptation, guidance correctness, BLE transport and UI behavior are not proved by packaging checks.",
                       "No emulator or physical-device acceptance is implied."]}


def validate_variant_parity(debug_apk, release_apk):
    debug, release = apk_inventory(debug_apk), apk_inventory(release_apk)
    for variant in (debug, release):
        validate_app_entries(variant["manifest"], integrated=True)
    if debug["manifest"]["application"].get(ANDROID + "debuggable", "false") != "true":
        raise ValueError("Debug integration must be identified as debuggable")
    if release["manifest"]["application"].get(ANDROID + "debuggable", "false") != "false":
        raise ValueError("Release integration must not be debuggable")
    for field in ("package", "components", "permissions", "sdk"):
        if debug["manifest"][field] != release["manifest"][field]:
            raise ValueError("Debug/release integrated " + field + " differ")
    app_attributes = lambda item: {key: value for key, value in item["manifest"]["application"].items() if key != ANDROID + "debuggable"}
    if app_attributes(debug) != app_attributes(release):
        raise ValueError("Debug/release application behavior differs beyond debuggability")
    return {"schema": 1, "manifest_feature_parity": True, "debug_sha256": debug["sha256"],
            "release_sha256": release["sha256"], "component_count": len(debug["manifest"]["components"]),
            "limits": "Each variant must also pass its own isolated-payload contract, shared behavior tests and runtime acceptance."}


def validate_payload_parity(debug_apk, release_apk, source=None):
    """CI-safe check requiring only project outputs, never proprietary Maps inputs."""
    debug, release = apk_inventory(debug_apk), apk_inventory(release_apk)
    source = source or source_inventory()
    signatures = {}
    facade = "Ldev/bettertripperpod/integration/EmbeddedRuntime;"
    required_methods = {"install(Landroid/app/Application;)V", "onSnapshot(Ljava/lang/String;J)V", "isInterested()Z",
                        "onHostResumed(Landroid/app/Activity;)V"}
    for name, path, item in (("debug", debug_apk, debug), ("release", release_apk, release)):
        manifest = item["manifest"]
        validate_app_entries(manifest, integrated=False)
        if manifest["package"] != "dev.bettertripperpod.payload":
            raise ValueError("Unexpected private payload application ID")
        if {package["id"] for package in item["resources"]} != {0x80}:
            raise ValueError("Both payload variants must use resource package 0x80")
        if manifest["application"].get(ANDROID + "allowBackup") != "false":
            raise ValueError("Payload backup exclusion missing")
        expected_debug = "true" if name == "debug" else "false"
        if manifest["application"].get(ANDROID + "debuggable", "false") != expected_debug:
            raise ValueError("Payload variant debuggability mismatch")
        source_permissions = set(source["manifest"]["permissions"])
        actual_permissions = set(manifest["permissions"])
        local_permission = manifest["package"] + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        if actual_permissions - {local_permission} != source_permissions:
            raise ValueError("Payload permissions differ from the shared feature manifest")
        for component, expected in source["manifest"]["components"].items():
            current = manifest["components"].get(component)
            if current is None or current["kind"] != expected["kind"]:
                raise ValueError("Payload feature component missing: " + component)
            descriptor = "L" + component.replace(".", "/") + ";"
            if descriptor not in item["classes"]:
                raise ValueError("Payload feature component class stripped: " + component)
            for attribute in ("exported", "permission"):
                if current["attributes"].get(ANDROID + attribute) != expected["attributes"].get(ANDROID + attribute):
                    raise ValueError("Payload component protection changed: " + component)
            if fgs_mask(current["attributes"].get(ANDROID + "foregroundServiceType")) != fgs_mask(expected["attributes"].get(ANDROID + "foregroundServiceType")):
                raise ValueError("Payload FGS feature types changed: " + component)
            if current["actions"] != expected["actions"] or current["categories"] != expected["categories"] or current["mime_types"] != expected["mime_types"]:
                raise ValueError("Payload feature intent filters changed: " + component)
        for asset, digest in source["replay_assets"].items():
            if item["assets"].get(asset) != digest:
                raise ValueError("Payload replay asset missing or changed")
        dex_entry = item["classes"].get(facade)
        if dex_entry is None:
            raise ValueError("Reflective host facade was stripped")
        archive_input = io.BytesIO(path) if isinstance(path, bytes) else path
        with zipfile.ZipFile(archive_input) as archive:
            methods = dex_defined_methods(archive.read(dex_entry), facade)
        if any(method not in methods or methods[method] & 9 != 9 for method in required_methods):
            raise ValueError("Reflective host facade public static method contract changed")
        signatures[name] = {"components": manifest["components"], "permissions": manifest["permissions"], "sdk": manifest["sdk"]}
    if signatures["debug"] != signatures["release"]:
        raise ValueError("Payload debug/release feature manifests differ")
    if debug["native"] != release["native"]:
        raise ValueError("Payload debug/release native library bytes or ABI coverage differ")
    return {"schema": 1, "payload_feature_parity": True, "debug_sha256": debug["sha256"], "release_sha256": release["sha256"],
            "resource_package": "0x80", "feature_components": sorted(source["manifest"]["components"]),
            "public_static_facade_methods": sorted(required_methods), "native_libraries": sorted(debug["native"]),
            "limits": "Shared-source packaging and reflection reachability only; does not prove behavior or final Maps host assembly."}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", action="store_true", help="Inventory shared source features; no APK or device access")
    parser.add_argument("--apk", type=Path, help="Inspect a standalone APK without executing it")
    parser.add_argument("--host", type=Path)
    parser.add_argument("--payload", type=Path)
    parser.add_argument("--embedded", type=Path)
    parser.add_argument("--contract", type=Path)
    parser.add_argument("--compare-debug", type=Path)
    parser.add_argument("--compare-release", type=Path)
    parser.add_argument("--payload-debug", type=Path)
    parser.add_argument("--payload-release", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.source:
        result = source_inventory()
    elif args.apk:
        result = apk_inventory(args.apk)
        result["classes"] = {"count": len(result["classes"])}
    elif all((args.host, args.payload, args.embedded, args.contract)):
        result = validate_embedding(args.host, args.payload, args.embedded, json.loads(args.contract.read_text(encoding="utf-8")))
    elif args.compare_debug and args.compare_release:
        result = validate_variant_parity(args.compare_debug, args.compare_release)
    elif args.payload_debug and args.payload_release:
        result = validate_payload_parity(args.payload_debug, args.payload_release)
    else:
        parser.error("Use --source, --apk, --payload-debug/--payload-release, --compare-debug/--compare-release, or --host/--payload/--embedded/--contract")
    text = json.dumps(result, indent=2, sort_keys=True) + "\n"
    if args.output:
        with args.output.open("x", encoding="utf-8") as stream:
            stream.write(text)
        print(args.output)
    else:
        print(text)


if __name__ == "__main__":
    main()
