"""Adversarial host-only checks for isolated Maps payload packaging.

Minimal synthetic binary fixtures are never executable APKs or runtime evidence.
"""
import copy
import hashlib
import io
import json
from pathlib import Path
import struct
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile
import zlib

import maps_embedding_inventory as m


def chunk(kind, header, body=b"", header_extra=b""):
    return struct.pack("<HHI", kind, header, header + len(body)) + header_extra + body


def utf8_pool(strings):
    data, offsets = bytearray(), []
    def length(value):
        return bytes([value]) if value < 128 else bytes([(value >> 8) | 128, value & 255])
    for value in strings:
        raw = value.encode()
        offsets.append(len(data))
        data += length(len(value.encode("utf-16-le")) // 2) + length(len(raw)) + raw + b"\0"
    data += b"\0" * (-len(data) % 4)
    extra = struct.pack("<IIIII", len(strings), 0, 0x100, 28 + len(strings) * 4, 0)
    return chunk(1, 28, b"".join(struct.pack("<I", value) for value in offsets) + data, extra)


def axml(root):
    strings = []
    def add(value):
        if value not in strings:
            strings.append(value)
        return strings.index(value)
    def split(name):
        if name.startswith("{"):
            namespace, local = name[1:].split("}", 1)
            return add(namespace), add(local)
        return 0xFFFFFFFF, add(name)
    def node(element):
        ns, name = split(element.tag)
        attrs = []
        for key, value in element.attrib.items():
            attr_ns, attr_name = split(key)
            raw = add(value)
            attrs.append(struct.pack("<IIIHBBI", attr_ns, attr_name, raw, 8, 0, 3, raw))
        body = struct.pack("<IIHHHHHH", ns, name, 20, 20, len(attrs), 0, 0, 0) + b"".join(attrs)
        result = chunk(0x0102, 16, body, struct.pack("<II", 1, 0xFFFFFFFF))
        result += b"".join(node(child) for child in element)
        return result + chunk(0x0103, 16, struct.pack("<II", ns, name), struct.pack("<II", 1, 0xFFFFFFFF))
    elements = node(root)
    return chunk(3, 8, utf8_pool(strings) + elements)


def resource_table(package_id):
    package_header = struct.pack("<I", package_id) + "fixture".encode("utf-16-le").ljust(256, b"\0") + b"\0" * 20
    package = chunk(0x0200, 288, b"", package_header)
    return chunk(2, 12, package, struct.pack("<I", 1))


def dex(descriptors, marker=0):
    count = len(descriptors)
    strings_at, types_at, classes_at = 112, 112 + count * 4, 112 + count * 8
    data_at = classes_at + count * 32
    data = bytearray(data_at)
    data[:8] = b"dex\n039\0"
    for index, descriptor in enumerate(descriptors):
        encoded = descriptor.encode()
        if len(encoded) >= 128:
            raise ValueError("Synthetic descriptor too long")
        struct.pack_into("<I", data, strings_at + index * 4, len(data))
        struct.pack_into("<I", data, types_at + index * 4, index)
        struct.pack_into("<I", data, classes_at + index * 32, index)
        data += bytes([len(encoded)]) + encoded + b"\0"
    data += bytes([marker])
    for offset, value in ((32, len(data)), (36, 112), (40, 0x12345678),
                          (56, count), (60, strings_at), (64, count), (68, types_at),
                          (96, count), (100, classes_at)):
        struct.pack_into("<I", data, offset, value)
    data[12:32] = hashlib.sha1(data[32:]).digest()
    struct.pack_into("<I", data, 8, zlib.adler32(data[12:]) & 0xFFFFFFFF)
    return bytes(data)


def apk(entries):
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as archive:
        for name, value in entries.items():
            archive.writestr(name, value)
    return buffer.getvalue()


def facade_dex(access=9, omit_last=False):
    descriptor = "Ldev/bettertripperpod/integration/EmbeddedRuntime;"
    types = [descriptor, "Landroid/app/Application;", "Ljava/lang/String;", "J", "V", "Z", "Landroid/app/Activity;"]
    names = ["install", "onSnapshot", "isInterested", "onHostResumed"]
    methods = [("install", [1], 4), ("onSnapshot", [2, 3], 4), ("isInterested", [], 5), ("onHostResumed", [6], 4)]
    if omit_last:
        methods.pop()
    strings = types + names
    strings_at = 112
    types_at = strings_at + len(strings) * 4
    protos_at = types_at + len(types) * 4
    methods_at = protos_at + len(methods) * 12
    classes_at = methods_at + len(methods) * 8
    data = bytearray(classes_at + 32)
    data[:8] = b"dex\n039\0"
    for index in range(len(types)):
        struct.pack_into("<I", data, types_at + index * 4, index)
    for index, (name, parameters, returns) in enumerate(methods):
        params_at = len(data) if parameters else 0
        if parameters:
            data += struct.pack("<I", len(parameters)) + b"".join(struct.pack("<H", value) for value in parameters)
            data += b"\0" * (-len(data) % 4)
        struct.pack_into("<III", data, protos_at + index * 12, 0, returns, params_at)
        struct.pack_into("<HHI", data, methods_at + index * 8, 0, index, strings.index(name))
    class_data = len(data)
    data += bytes([0, 0, len(methods), 0])
    for index in range(len(methods)):
        data += bytes([0 if index == 0 else 1, access, 0])
    struct.pack_into("<I", data, classes_at + 24, class_data)
    for index, value in enumerate(strings):
        struct.pack_into("<I", data, strings_at + index * 4, len(data))
        data += bytes([len(value)]) + value.encode() + b"\0"
    for offset, value in ((32, len(data)), (36, 112), (40, 0x12345678), (56, len(strings)),
                          (60, strings_at), (64, len(types)), (68, types_at), (72, len(methods)),
                          (76, protos_at), (88, len(methods)), (92, methods_at), (96, 1), (100, classes_at)):
        struct.pack_into("<I", data, offset, value)
    data[12:32] = hashlib.sha1(data[32:]).digest()
    struct.pack_into("<I", data, 8, zlib.adler32(data[12:]) & 0xFFFFFFFF)
    return bytes(data)


class EmbeddingTest(unittest.TestCase):
    def setUp(self):
        self.source = m.source_inventory()
        source_manifest = ET.parse(m.ROOT / "app/src/main/AndroidManifest.xml").getroot()
        app = source_manifest.find("application")
        for node in list(app):
            if node.get(m.TOOLS + "node") == "remove":
                app.remove(node)
                continue
            if node.tag in m.COMPONENT_TAGS:
                node.set(m.ANDROID + "name", m.class_name(node.get(m.ANDROID + "name"), m.POD_PACKAGE))
            for name in list(node.attrib):
                if name.startswith(m.TOOLS):
                    del node.attrib[name]
        self.host_manifest = ET.fromstring('<manifest package="maps.clone"><application><activity /></application></manifest>')
        host_app = self.host_manifest.find("application")
        host_app.set(m.ANDROID + "appComponentFactory", "androidx.core.app.CoreComponentFactory")
        host_app.set(m.ANDROID + "label", "Maps Pod Lab")
        host_app.find("activity").set(m.ANDROID + "name", "com.google.android.maps.MapsActivity")
        host_app.find("activity").set(m.ANDROID + "exported", "true")
        launcher = ET.SubElement(host_app.find("activity"), "intent-filter")
        ET.SubElement(launcher, "action", {m.ANDROID + "name": "android.intent.action.MAIN"})
        ET.SubElement(launcher, "category", {m.ANDROID + "name": "android.intent.category.LAUNCHER"})
        projection = ET.SubElement(host_app, "service", {m.ANDROID + "name": "maps.ProjectionService"})
        projection.append(copy.deepcopy(launcher))
        ET.SubElement(self.host_manifest, "uses-sdk", {m.ANDROID + "minSdkVersion": "23", m.ANDROID + "targetSdkVersion": "35"})
        self.final_manifest = copy.deepcopy(self.host_manifest)
        self.final_manifest.find("uses-sdk").set(m.ANDROID + "minSdkVersion", "31")
        final_app = self.final_manifest.find("application")
        final_app.set(m.ANDROID + "appComponentFactory", "dev.bettertripperpod.host.PodComponentFactory")
        final_app.set(m.ANDROID + "allowBackup", "false")
        for node in app:
            final_app.append(copy.deepcopy(node))
        for node in source_manifest:
            if node.tag.startswith("uses-permission"):
                self.final_manifest.append(copy.deepcopy(node))
        self.host = {"AndroidManifest.xml": axml(self.host_manifest), "resources.arsc": resource_table(127),
                     "classes.dex": dex(["Lmaps/MainActivity;", "Landroidx/core/app/CoreComponentFactory;"]),
                     "classes2.dex": dex(["Ljkl;"]), "classes6.dex": dex(["Lbcpt;"]),
                     "res/raw/map.xml": b"host-resource", "lib/x86_64/libmaps.so": b"host-native"}
        descriptors = ["L" + name.replace(".", "/") + ";" for name in self.source["manifest"]["components"]]
        self.payload = {"AndroidManifest.xml": axml(source_manifest), "resources.arsc": resource_table(128),
                        "classes.dex": dex(descriptors + ["Landroidx/core/app/CoreComponentFactory;"]),
                        "lib/x86_64/libandroidx.graphics.path.so": b"payload-native"}
        for path in self.source["replay_assets"]:
            self.payload[path] = (m.ROOT / "app/src/main" / path).read_bytes()
        self.final = {**self.host, "AndroidManifest.xml": axml(self.final_manifest),
                      "classes2.dex": dex(["Ljkl;"], 1), "classes6.dex": dex(["Lbcpt;"], 1),
                      "classes9.dex": dex(["Ldev/bettertripperpod/host/PodComponentFactory;", "Ldev/bettertripperpod/bridge/NativeTurnBridge;"])}
        self.contract = {"schema": 1, "mode": "isolated-payload", "payload_entry": "assets/better-tripper-pod/payload.apk",
                         "allowed_host_changes": ["AndroidManifest.xml", "classes2.dex", "classes6.dex"],
                         "application_factory": "dev.bettertripperpod.host.PodComponentFactory",
                         "bootstrap_class_prefixes": ["Ldev/bettertripperpod/host/", "Ldev/bettertripperpod/bridge/"]}

    def validate(self):
        payload = apk(self.payload)
        host = apk(self.host)
        self.final[self.contract["payload_entry"]] = payload
        contract = {**self.contract, "host_sha256": m.sha256(host), "payload_sha256": m.sha256(payload)}
        return m.validate_embedding(host, payload, apk(self.final), contract, self.source)

    def change_component(self, name, attribute, value):
        app = self.final_manifest.find("application")
        node = next(item for item in app if item.get(m.ANDROID + "name") == m.POD_PACKAGE + "." + name)
        node.set(m.ANDROID + attribute, value)
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)

    def test_full_isolated_feature_manifest_and_exact_payload_pass(self):
        result = self.validate()
        self.assertTrue(result["structural_contract_passed"])
        self.assertEqual(result["overlapping_class_descriptors_isolated_in_payload"], 1)
        self.assertEqual(result["payload_resource_packages"][0]["id"], 128)
        self.assertEqual(len(result["feature_components"]), 13)
        self.assertEqual(result["launchers"], ["com.google.android.maps.MapsActivity"])

    def test_host_application_label_can_change_to_better_tripper_pod(self):
        app = self.final_manifest.find("application")
        app.set(m.ANDROID + "label", "Better Tripper Pod")
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)
        self.assertTrue(self.validate()["structural_contract_passed"])

        app.set(m.ANDROID + "label", "Unexpected label")
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)
        with self.assertRaisesRegex(ValueError, "Unreviewed host application label"):
            self.validate()

    def test_binary_manifest_roundtrip_preserves_permissions_and_service_protection(self):
        before = m.manifest_inventory(self.final_manifest)
        after = m.manifest_inventory(m.manifest_xml(axml(self.final_manifest)))
        self.assertEqual(before, after)
        malformed = bytearray(axml(self.final_manifest))
        struct.pack_into("<I", malformed, 4, len(malformed) + 10)
        with self.assertRaises(ValueError):
            m.manifest_xml(malformed)

    def test_duplicate_dex_class_across_root_files_is_rejected(self):
        self.final["classes9.dex"] = dex(["Lmaps/MainActivity;"])
        with self.assertRaisesRegex(ValueError, "Duplicate DEX"):
            self.validate()

    def test_multidex_double_digit_files_are_inventoried_and_duplicates_rejected(self):
        archive = {**self.payload, "classes10.dex": dex(["Lfixture/Tenth;"]), "classes19.dex": dex(["Lfixture/Nineteenth;"])}
        classes = m.apk_inventory(apk(archive))["classes"]
        self.assertEqual(classes["Lfixture/Tenth;"], "classes10.dex")
        self.assertEqual(classes["Lfixture/Nineteenth;"], "classes19.dex")
        archive["classes11.dex"] = dex(["Lfixture/Tenth;"])
        with self.assertRaisesRegex(ValueError, "Duplicate DEX"):
            m.apk_inventory(apk(archive))

    def test_existing_compatibility_dex_is_retained_and_new_helper_is_explicit(self):
        existing = dex(["Ldev/bettertripperpod/compat/RequestIdentity;"])
        self.host["classes9.dex"] = existing
        self.final["classes10.dex"] = self.final["classes9.dex"]
        self.final["classes9.dex"] = existing
        with self.assertRaisesRegex(ValueError, "Helper DEX"):
            self.validate()
        self.contract["helper_dex"] = "classes10.dex"
        self.assertEqual(self.validate()["helper_dex"], "classes10.dex")
        self.contract["helper_dex"] = "classes11.dex"
        with self.assertRaisesRegex(ValueError, "immediately follow"):
            self.validate()
        self.contract["helper_dex"] = "classes10.dex"
        self.final["classes9.dex"] = dex(["Ldev/bettertripperpod/compat/RequestIdentity;"], 1)
        with self.assertRaisesRegex(ValueError, "host APK content"):
            self.validate()

    def test_nonsignature_meta_inf_services_cannot_change_or_be_added(self):
        name = "META-INF/services/example.Factory"
        self.host[name] = self.final[name] = b"original.Factory"
        self.validate()
        self.final[name] = b"replacement.Factory"
        with self.assertRaisesRegex(ValueError, "host APK content"):
            self.validate()
        self.final[name] = self.host[name]
        self.final["META-INF/services/extra.Factory"] = b"extra"
        with self.assertRaisesRegex(ValueError, "added host ZIP"):
            self.validate()

    def test_merging_payload_dependencies_into_root_is_rejected(self):
        self.final["classes9.dex"] = dex(["Ldev/bettertripperpod/host/PodComponentFactory;", "Landroidx/compose/Fake;"])
        with self.assertRaisesRegex(ValueError, "escaped isolation"):
            self.validate()

    def test_resource_package_collision_is_rejected(self):
        self.payload["resources.arsc"] = resource_table(127)
        with self.assertRaisesRegex(ValueError, "0x80"):
            self.validate()

    def test_host_resources_native_assets_and_original_classes_cannot_be_dropped(self):
        for name in ("resources.arsc", "res/raw/map.xml", "lib/x86_64/libmaps.so"):
            previous = self.final[name]
            self.final[name] = resource_table(127) + b"bad" if name == "resources.arsc" else b"changed"
            with self.assertRaises(ValueError):
                self.validate()
            self.final[name] = previous
        self.final["classes2.dex"] = dex(["Lnew/replacement;"])
        with self.assertRaisesRegex(ValueError, "original Maps class"):
            self.validate()

    def test_arbitrary_added_resource_or_nested_receiver_apk_is_rejected(self):
        for name in ("res/raw/new.xml", "assets/separate-companion.apk"):
            self.final[name] = b"unexpected"
            with self.assertRaisesRegex(ValueError, "added host ZIP"):
                self.validate()
            del self.final[name]

    def test_missing_feature_component_or_payload_class_is_rejected(self):
        app = self.final_manifest.find("application")
        app.remove(next(node for node in app if node.get(m.ANDROID + "name") == m.POD_PACKAGE + ".PodBenchActivity"))
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)
        with self.assertRaisesRegex(ValueError, "feature component"):
            self.validate()

    def test_weakening_presence_service_or_creating_second_process_is_rejected(self):
        self.change_component("ble.PodHardwarePresenceService", "permission", "")
        with self.assertRaisesRegex(ValueError, "system permission"):
            self.validate()
        self.change_component("ble.PodHardwarePresenceService", "permission", "android.permission.BIND_COMPANION_DEVICE_SERVICE")
        self.change_component("ble.PodHardwareService", "process", ":pod")
        with self.assertRaisesRegex(ValueError, "main process"):
            self.validate()

    def test_payload_resource_in_system_manifest_is_rejected(self):
        self.change_component("PodBenchActivity", "theme", "@0x80010001")
        with self.assertRaisesRegex(ValueError, "embedded-only resources"):
            self.validate()

    def test_private_service_export_or_lost_fgs_type_is_rejected(self):
        self.change_component("ble.PodHardwareService", "exported", "true")
        with self.assertRaisesRegex(ValueError, "export boundary"):
            self.validate()
        self.change_component("ble.PodHardwareService", "exported", "false")
        self.change_component("ble.PodHardwareService", "foregroundServiceType", "connectedDevice")
        with self.assertRaisesRegex(ValueError, "foreground-service"):
            self.validate()

    def test_pod_launcher_cannot_replace_one_interface(self):
        app = self.final_manifest.find("application")
        main = next(node for node in app if node.get(m.ANDROID + "name") == m.POD_PACKAGE + ".MainActivity")
        intent_filter = ET.SubElement(main, "intent-filter")
        ET.SubElement(intent_filter, "action", {m.ANDROID + "name": "android.intent.action.MAIN"})
        ET.SubElement(intent_filter, "category", {m.ANDROID + "name": "android.intent.category.LAUNCHER"})
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)
        with self.assertRaisesRegex(ValueError, "separate launcher"):
            self.validate()

    def test_lost_share_import_or_replay_fixture_is_rejected(self):
        self.change_component("MainActivity", "exported", "false")
        with self.assertRaisesRegex(ValueError, "share import"):
            self.validate()
        self.change_component("MainActivity", "exported", "true")
        self.payload[next(iter(self.source["replay_assets"]))] = b"changed route"
        with self.assertRaisesRegex(ValueError, "replay fixture"):
            self.validate()

    def test_no_omitted_components_or_separate_task(self):
        self.contract["replaced_components"] = [m.POD_PACKAGE + ".PodHardwareActivity"]
        with self.assertRaisesRegex(ValueError, "All Pod feature components"):
            self.validate()
        del self.contract["replaced_components"]
        self.change_component("MainActivity", "taskAffinity", "pod")
        with self.assertRaisesRegex(ValueError, "share the Maps task"):
            self.validate()

    def test_maps_icon_must_open_an_enabled_exported_activity(self):
        for attr in ("enabled", "exported"):
            root = copy.deepcopy(self.final_manifest)
            root.find("application/activity").set(m.ANDROID + attr, "false")
            with self.subTest(attr=attr), self.assertRaisesRegex(ValueError, "enabled and exported"):
                m.validate_app_entries(m.manifest_inventory(root), integrated=True)

    def test_ci_rejects_a_separate_pod_task_even_if_both_variants_match(self):
        for launch_mode in ("singleInstance", "3", "singleInstancePerTask", "4"):
            debug, release = self.payload_variants()
            for entries in (debug, release):
                root = m.manifest_xml(entries["AndroidManifest.xml"])
                root.find("application/activity").set(m.ANDROID + "launchMode", launch_mode)
                entries["AndroidManifest.xml"] = axml(root)
            with self.subTest(launch_mode=launch_mode), self.assertRaisesRegex(ValueError, "share the Maps task"):
                m.validate_payload_parity(apk(debug), apk(release), self.source)

    def test_disjoint_intent_filters_cannot_masquerade_as_a_text_share_target(self):
        main = next(node for node in self.final_manifest.findall("application/activity")
                    if node.get(m.ANDROID + "name") == m.POD_PACKAGE + ".MainActivity")
        original = main.find("intent-filter")
        mime = original.find("data")
        original.remove(mime)
        ET.SubElement(main, "intent-filter").append(mime)
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)
        with self.assertRaisesRegex(ValueError, "share import"):
            self.validate()

    def test_alias_or_listener_cannot_reintroduce_a_standalone_companion(self):
        app = self.final_manifest.find("application")
        alias = ET.SubElement(app, "activity-alias", {m.ANDROID + "name": "maps.Second"})
        alias.append(copy.deepcopy(app.find("activity/intent-filter")))
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)
        with self.assertRaisesRegex(ValueError, "separate launcher"):
            self.validate()
        app.remove(alias)
        ET.SubElement(app, "service", {m.ANDROID + "name": "maps.Listener",
                                       m.ANDROID + "permission": "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"})
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)
        with self.assertRaisesRegex(ValueError, "notification listener"):
            self.validate()

    def test_corrupt_dex_is_rejected_without_partial_inventory(self):
        broken = bytearray(self.payload["classes.dex"])
        broken[-1] ^= 1
        self.payload["classes.dex"] = bytes(broken)
        with self.assertRaisesRegex(ValueError, "integrity checksum"):
            self.validate()

    def test_foreground_service_symbolic_and_compiled_masks_match(self):
        self.assertEqual(m.fgs_mask("connectedDevice|location"), m.fgs_mask("0x18"))
        self.assertEqual(m.fgs_mask("specialUse"), m.fgs_mask("1073741824"))

    def test_backup_boundary_and_original_application_are_preserved(self):
        app = self.final_manifest.find("application")
        app.set(m.ANDROID + "allowBackup", "true")
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)
        with self.assertRaisesRegex(ValueError, "excluded from backup"):
            self.validate()
        app.set(m.ANDROID + "allowBackup", "false")
        app.set(m.ANDROID + "name", "dev.bettertripperpod.ReplacementApplication")
        self.final["AndroidManifest.xml"] = axml(self.final_manifest)
        with self.assertRaisesRegex(ValueError, "application attributes"):
            self.validate()

    def test_debug_release_manifest_parity_rejects_feature_or_permission_gating(self):
        debug_manifest = copy.deepcopy(self.final_manifest)
        debug_manifest.find("application").set(m.ANDROID + "debuggable", "true")
        debug = {**self.final, "AndroidManifest.xml": axml(debug_manifest)}
        release = {**self.final}
        self.assertTrue(m.validate_variant_parity(apk(debug), apk(release))["manifest_feature_parity"])
        extra = ET.SubElement(debug_manifest, "uses-permission", {m.ANDROID + "name": "android.permission.INTERNET"})
        debug["AndroidManifest.xml"] = axml(debug_manifest)
        with self.assertRaisesRegex(ValueError, "permissions differ"):
            m.validate_variant_parity(apk(debug), apk(release))
        debug_manifest.remove(extra)
        app = debug_manifest.find("application")
        app.remove(next(node for node in app if node.get(m.ANDROID + "name") == m.POD_PACKAGE + ".PodBenchActivity"))
        debug["AndroidManifest.xml"] = axml(debug_manifest)
        with self.assertRaisesRegex(ValueError, "components differ"):
            m.validate_variant_parity(apk(debug), apk(release))

    def payload_variants(self):
        manifest = m.manifest_xml(self.payload["AndroidManifest.xml"])
        manifest.set("package", "dev.bettertripperpod.payload")
        manifest.find("application").set(m.ANDROID + "debuggable", "true")
        debug = {**self.payload, "AndroidManifest.xml": axml(manifest), "classes2.dex": facade_dex()}
        manifest.find("application").set(m.ANDROID + "debuggable", "false")
        release = {**debug, "AndroidManifest.xml": axml(manifest)}
        return debug, release

    def test_ci_payload_parity_checks_declared_public_static_facade(self):
        debug, release = self.payload_variants()
        result = m.validate_payload_parity(apk(debug), apk(release), self.source)
        self.assertTrue(result["payload_feature_parity"])
        self.assertEqual(result["public_static_facade_methods"],
                         ["install(Landroid/app/Application;)V", "isInterested()Z",
                          "onHostResumed(Landroid/app/Activity;)V", "onSnapshot(Ljava/lang/String;J)V"])

    def test_missing_or_nonstatic_facade_method_is_not_hidden_by_class_presence(self):
        debug, release = self.payload_variants()
        for value in (facade_dex(access=1), facade_dex(omit_last=True)):
            release["classes2.dex"] = value
            with self.assertRaisesRegex(ValueError, "public static method"):
                m.validate_payload_parity(apk(debug), apk(release), self.source)

    def test_native_payload_parity_and_resource_package_are_required(self):
        debug, release = self.payload_variants()
        native = "lib/x86_64/libandroidx.graphics.path.so"
        release[native] = b"different JNI artifact"
        with self.assertRaisesRegex(ValueError, "native library"):
            m.validate_payload_parity(apk(debug), apk(release), self.source)
        release[native] = debug[native]
        release["resources.arsc"] = resource_table(127)
        with self.assertRaisesRegex(ValueError, "resource package"):
            m.validate_payload_parity(apk(debug), apk(release), self.source)


if __name__ == "__main__":
    unittest.main()
