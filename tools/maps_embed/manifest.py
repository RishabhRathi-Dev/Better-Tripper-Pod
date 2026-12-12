"""Explicit manifest merge for isolated Pod components; no payload provider/launcher."""
import struct

from axml import ANDROID, NONE, Manifest, RESOURCE_IDS, u16, u32, put32

RESOURCE_IDS.update({'appComponentFactory': 0x0101057a, 'allowBackup': 0x01010280, 'minSdkVersion': 0x0101020c})
FACTORY = 'dev.bettertripperpod.host.PodComponentFactory'
APP_LABEL = 'Better Tripper Pod'
COMPONENT_TAGS = {'activity', 'service', 'receiver'}


def attrs(manifest, chunk):
    return {manifest.text(u32(a, 4)): manifest.attribute_value(a) for a in manifest.attributes(chunk)}


def tag(manifest, chunk): return manifest.text(u32(chunk, 20))


def children(manifest, parent_tag):
    """Return complete direct-child ranges, excluding parent and namespace chunks."""
    parent = manifest.elements(parent_tag)
    if len(parent) != 1: raise ValueError('Expected one ' + parent_tag)
    begin = next(i for i, c in enumerate(manifest.chunks) if c is parent[0])
    depth, start = 0, None
    result = []
    for i in range(begin + 1, len(manifest.chunks)):
        chunk = manifest.chunks[i]
        if u16(chunk, 0) == 0x102:
            if depth == 0: start = i
            depth += 1
        elif u16(chunk, 0) == 0x103:
            if depth == 0: break
            depth -= 1
            if depth == 0: result.append((start, i + 1))
    return result


def insert_under(manifest, parent_tag, chunks):
    ends = [i for i, c in enumerate(manifest.chunks) if u16(c, 0) == 0x103 and tag(manifest, c) == parent_tag]
    if len(ends) != 1: raise ValueError('Expected one parent end')
    manifest.chunks[ends[0]:ends[0]] = chunks


def import_chunks(source, destination, chunks):
    def string(index): return NONE if index == NONE else destination.string(source.text(index))
    result = []
    for original in chunks:
        chunk = bytearray(original)
        kind = u16(chunk, 0)
        if kind not in (0x102, 0x103): raise ValueError('Unexpected manifest subtree chunk')
        put32(chunk, 12, string(u32(chunk, 12)))
        put32(chunk, 16, string(u32(chunk, 16)))
        put32(chunk, 20, string(u32(chunk, 20)))
        if kind == 0x102:
            source_attrs = source.attributes(original)
            target_attrs = []
            for old in source_attrs:
                value = bytearray(old)
                old_name = u32(old, 4); new_name = string(old_name)
                put32(value, 0, string(u32(old, 0))); put32(value, 4, new_name)
                put32(value, 8, string(u32(old, 8)))
                if value[15] == 3: put32(value, 16, string(u32(old, 16)))
                if old_name < len(source.resource_ids) and source.resource_ids[old_name]:
                    expected = source.resource_ids[old_name]
                    if new_name >= len(destination.resource_ids): destination.resource_ids.extend([0] * (new_name + 1 - len(destination.resource_ids)))
                    if destination.resource_ids[new_name] not in (0, expected): raise ValueError('Attribute resource identity collision')
                    destination.resource_ids[new_name] = expected
                target_attrs.append(value)
            # Current chunk attribute string indices still refer to source. No id/class/style
            # special attribute is legal in these manifest nodes, so clear before replacing.
            for offset in (30, 32, 34): struct.pack_into('<H', chunk, offset, 0)
            destination._replace_attrs(chunk, target_attrs)
        result.append(chunk)
    return result


def merge(host_bytes, payload_bytes):
    host, payload = Manifest(host_bytes), Manifest(payload_bytes)
    host_root = attrs(host, host.elements('manifest')[0])
    if host_root.get('package') != 'app.bettertripper.android.apps.maps' or host_root.get('versionName') != '11.129.0103' or host_root.get('versionCode') != 1067529190:
        raise ValueError('Unknown official-GMS Maps profile')
    app = host.elements('application')[0]
    original_factory = attrs(host, app).get('appComponentFactory')
    if original_factory != 'androidx.core.app.CoreComponentFactory': raise ValueError('Unknown host component factory')
    host.set_attribute('application', 'label', APP_LABEL)
    host.set_attribute('application', 'appComponentFactory', FACTORY)
    host.set_attribute('application', 'allowBackup', False, kind='bool')
    host.set_attribute('uses-sdk', 'minSdkVersion', 31, kind='int')
    payload_package = attrs(payload, payload.elements('manifest')[0])['package']
    components, skipped = [], []
    for start, end in children(payload, 'application'):
        chunk = payload.chunks[start]
        kind, values = tag(payload, chunk), attrs(payload, chunk)
        if kind == 'provider':
            if values.get('name') != 'androidx.startup.InitializationProvider': raise ValueError('Unexpected payload provider')
            skipped.append(values['name']); continue
        if kind not in COMPONENT_TAGS:
            if kind in ('meta-data', 'uses-library'): skipped.append(kind + ':' + str(values.get('name'))); continue
            raise ValueError('Unexpected payload application child: ' + kind)
        name = values.get('name', '')
        if name.startswith('.'): name = payload_package + name
        if not name.startswith('dev.bettertripperpod.'):
            raise ValueError('Unexpected non-Pod component: ' + name)
        if name == 'dev.bettertripperpod.maps.MapsNotificationListener':
            skipped.append(name + ':replaced-by-internal-source'); continue
        # Work on a separately parsed copy so removing intent filters is index-stable.
        imported = import_chunks(payload, host, payload.chunks[start:end])
        current = imported[0]
        replacement_attrs = []
        for attribute in host.attributes(current):
            attribute_name = host.text(u32(attribute, 4))
            if attribute_name in ('theme', 'label', 'icon', 'logo', 'banner', 'roundIcon', 'description'):
                continue  # OS-facing values cannot reference resource package 0x80.
            if attribute[15] in (1, 2) and (u32(attribute, 16) >> 24) == 0x80:
                raise ValueError('Payload resource escapes into manifest: ' + attribute_name)
            if attribute_name == 'name': attribute = host._attribute('name', name, 'string', ANDROID)
            replacement_attrs.append(attribute)
        replacement_attrs.append(host._attribute('label', APP_LABEL, 'string', ANDROID))
        if kind == 'activity':
            replacement_attrs.append(host._attribute('theme', 16974401, 'reference', ANDROID))  # SDK 36 android.R.style.Theme_Material_Light_NoActionBar
        host._replace_attrs(current, replacement_attrs)
        # Remove only the launcher intent-filter; share review and protected services remain.
        i = 1
        while i < len(imported) - 1:
            if u16(imported[i], 0) != 0x102 or tag(host, imported[i]) != 'intent-filter': i += 1; continue
            depth, j = 1, i + 1
            while depth:
                if u16(imported[j], 0) == 0x102: depth += 1
                elif u16(imported[j], 0) == 0x103: depth -= 1
                j += 1
            launcher = any(u16(c, 0) == 0x102 and attrs(host, c).get('name') == 'android.intent.category.LAUNCHER' for c in imported[i:j])
            if launcher: del imported[i:j]
            else: i = j
        # No nested OS-visible value may contain an unresolved payload resource either.
        for nested in imported:
            if u16(nested, 0) == 0x102:
                for attribute in host.attributes(nested):
                    if attribute[15] in (1, 2) and (u32(attribute, 16) >> 24) == 0x80:
                        raise ValueError('Nested payload resource escapes into manifest')
        insert_under(host, 'application', imported)
        components.append({'kind': kind, 'name': name, 'exported': bool(values.get('exported', False)), 'permission': values.get('permission')})
    existing_permissions = {attrs(host, c).get('name') for permission_tag in ('uses-permission', 'uses-permission-sdk-23')
                            for c in host.elements(permission_tag)}
    existing_features = {attrs(host, c).get('name') for c in host.elements('uses-feature')}
    added_permissions = []
    for start, end in children(payload, 'manifest'):
        chunk = payload.chunks[start]
        kind, values = tag(payload, chunk), attrs(payload, chunk)
        if kind in ('uses-permission', 'uses-permission-sdk-23'):
            name = values.get('name')
            if not isinstance(name, str) or not name.startswith('android.permission.'):
                continue  # Host already owns its ContextCompat dynamic-receiver permission.
            if name not in existing_permissions:
                insert_under(host, 'manifest', import_chunks(payload, host, payload.chunks[start:end]))
                existing_permissions.add(name); added_permissions.append(name)
        elif kind == 'uses-feature' and values.get('name') not in existing_features:
            insert_under(host, 'manifest', import_chunks(payload, host, payload.chunks[start:end]))
            existing_features.add(values.get('name'))
    if len({c['name'] for c in components}) != len(components): raise ValueError('Duplicate Pod component')
    if not any(c['name'] == 'dev.bettertripperpod.MainActivity' for c in components): raise ValueError('Missing Pod entry point')
    return host.to_bytes(), {'components': components, 'original_factory': original_factory, 'added_permissions': added_permissions, 'skipped_payload_entries': skipped}
