"""Small lossless-index Android binary XML editor for the pinned emulator lab.

Existing string indices, resource identities and unedited chunks are preserved.
No APK resources, code, certificate checks or service routing are changed here.
"""
import struct

ANDROID = 'http://schemas.android.com/apk/res/android'
NONE = 0xffffffff
RESOURCE_IDS = {
    'theme': 0x01010000, 'label': 0x01010001, 'name': 0x01010003,
    'permission': 0x01010006, 'enabled': 0x0101000e, 'debuggable': 0x0101000f,
    'exported': 0x01010010, 'process': 0x01010011, 'excludeFromRecents': 0x01010017,
    'launchMode': 0x0101001d,
}


def u16(data, offset): return struct.unpack_from('<H', data, offset)[0]
def u32(data, offset): return struct.unpack_from('<I', data, offset)[0]
def put16(data, offset, value): struct.pack_into('<H', data, offset, value)
def put32(data, offset, value): struct.pack_into('<I', data, offset, value)


class Manifest:
    def __init__(self, data):
        if data[:4] != b'\x03\x00\x08\x00' or u32(data, 4) != len(data):
            raise ValueError('Not a complete Android binary XML document')
        self.chunks = []
        at = 8
        while at < len(data):
            size = u32(data, at + 4)
            if size < 8 or at + size > len(data): raise ValueError('Malformed chunk')
            self.chunks.append(bytearray(data[at:at + size]))
            at += size
        pools = [c for c in self.chunks if u16(c, 0) == 1]
        if len(pools) != 1: raise ValueError('Expected one string pool')
        self.pool = pools[0]
        if u16(self.pool, 2) != 28: raise ValueError('Unsupported string pool header')
        count, styles, self.flags, start, style_start = struct.unpack_from('<5I', self.pool, 8)
        self.style_offsets = list(struct.unpack_from('<' + 'I' * styles, self.pool, 28 + count * 4))
        self.style_data = bytes(self.pool[style_start:]) if style_start else b''
        self.strings = []
        for i in range(count):
            offset = start + u32(self.pool, 28 + 4 * i)
            if self.flags & 0x100:
                _, offset = self._len8(self.pool, offset)
                length, offset = self._len8(self.pool, offset)
                value = self.pool[offset:offset + length].decode('utf-8')
            else:
                length, offset = self._len16(self.pool, offset)
                value = self.pool[offset:offset + 2 * length].decode('utf-16le')
            self.strings.append(value)
        maps = [c for c in self.chunks if u16(c, 0) == 0x180]
        if len(maps) != 1: raise ValueError('Expected one XML resource map')
        self.resource_map = maps[0]
        self.resource_ids = list(struct.unpack_from('<' + 'I' * ((len(maps[0]) - 8) // 4), maps[0], 8))

    @staticmethod
    def _len8(data, offset):
        value = data[offset]; offset += 1
        if value & 0x80:
            value = ((value & 0x7f) << 8) | data[offset]; offset += 1
        return value, offset

    @staticmethod
    def _len16(data, offset):
        value = u16(data, offset); offset += 2
        if value & 0x8000:
            value = ((value & 0x7fff) << 16) | u16(data, offset); offset += 2
        return value, offset

    @staticmethod
    def _enc8(value):
        if value > 0x7fff: raise ValueError('String too long')
        return bytes([0x80 | (value >> 8), value & 255]) if value > 127 else bytes([value])

    @staticmethod
    def _enc16(value):
        return struct.pack('<HH', 0x8000 | (value >> 16), value & 0xffff) if value > 0x7fff else struct.pack('<H', value)

    def string(self, value):
        try: return self.strings.index(value)
        except ValueError:
            self.strings.append(value)
            return len(self.strings) - 1

    def text(self, index): return None if index == NONE else self.strings[index]

    def attributes(self, chunk):
        if u16(chunk, 0) != 0x102 or u16(chunk, 2) != 16 or u16(chunk, 26) != 20:
            raise ValueError('Unsupported XML element layout')
        start = 16 + u16(chunk, 24)
        return [bytearray(chunk[start + i * 20:start + (i + 1) * 20]) for i in range(u16(chunk, 28))]

    def elements(self, tag):
        return [c for c in self.chunks if u16(c, 0) == 0x102 and self.text(u32(c, 20)) == tag]

    def attribute_value(self, attr):
        return self.text(u32(attr, 8)) if u32(attr, 8) != NONE else (self.text(u32(attr, 16)) if attr[15] == 3 else u32(attr, 16))

    def _replace_attrs(self, chunk, attrs):
        start = 16 + u16(chunk, 24)
        # Existing id/class/style indices need preserving across edits and sorting.
        originals = self.attributes(chunk)
        selected = []
        for off in (30, 32, 34):
            index = u16(chunk, off)
            selected.append(bytes(originals[index - 1][:8]) if index else None)
        attrs.sort(key=lambda a: self.resource_ids[u32(a, 4)] if u32(a, 4) < len(self.resource_ids) else 0)
        chunk[:] = chunk[:start] + b''.join(attrs)
        put32(chunk, 4, len(chunk)); put16(chunk, 28, len(attrs))
        for off, key in zip((30, 32, 34), selected):
            put16(chunk, off, next((i + 1 for i, a in enumerate(attrs) if bytes(a[:8]) == key), 0) if key else 0)

    def _attribute(self, name, value, kind, namespace):
        ns = NONE if namespace is None else self.string(namespace)
        index = self.string(name)
        if namespace == ANDROID:
            if index >= len(self.resource_ids): self.resource_ids.extend([0] * (index + 1 - len(self.resource_ids)))
            if not self.resource_ids[index]:
                if name not in RESOURCE_IDS: raise ValueError('Unknown Android attribute resource ID: ' + name)
                self.resource_ids[index] = RESOURCE_IDS[name]
        if kind == 'string': raw = data = self.string(value); data_type = 3
        elif kind == 'bool': raw = NONE; data = 0xffffffff if value else 0; data_type = 0x12
        elif kind == 'reference': raw = NONE; data = int(value); data_type = 1
        elif kind == 'int': raw = NONE; data = int(value); data_type = 0x10
        else: raise ValueError('Unsupported attribute type')
        return bytearray(struct.pack('<IIIHBBI', ns, index, raw, 8, 0, data_type, data))

    def set_attribute(self, tag, name, value, kind='string', namespace=ANDROID, match=None):
        count = 0
        for chunk in self.elements(tag):
            attrs = self.attributes(chunk)
            if match and not any(self.text(u32(a, 4)) == match[0] and self.attribute_value(a) == match[1] for a in attrs): continue
            attrs = [a for a in attrs if not (self.text(u32(a, 4)) == name and self.text(u32(a, 0)) == namespace)]
            attrs.append(self._attribute(name, value, kind, namespace))
            self._replace_attrs(chunk, attrs); count += 1
        return count

    def remove_attribute(self, tag, name, namespace=ANDROID):
        count = 0
        for chunk in self.elements(tag):
            attrs = self.attributes(chunk)
            new = [a for a in attrs if not (self.text(u32(a, 4)) == name and self.text(u32(a, 0)) == namespace)]
            count += len(attrs) - len(new)
            self._replace_attrs(chunk, new)
        return count

    def append_component(self, tag, attrs):
        if tag not in ('activity', 'service'): raise ValueError('Only embedded components are supported')
        if any(any(self.text(u32(a, 4)) == 'name' and self.attribute_value(a) == attrs['name'] for a in self.attributes(c)) for c in self.elements(tag)):
            raise ValueError('Component already exists')
        ends = [i for i, c in enumerate(self.chunks) if u16(c, 0) == 0x103 and self.text(u32(c, 20)) == 'application']
        if len(ends) != 1: raise ValueError('Expected one application end tag')
        name = self.string(tag)
        begin = bytearray(struct.pack('<HHIII', 0x102, 16, 36, 0, NONE) + struct.pack('<II6H', NONE, name, 20, 20, 0, 0, 0, 0))
        values = []
        for key, value in attrs.items():
            kind, actual = value if isinstance(value, tuple) else ('string', value)
            values.append(self._attribute(key, actual, kind, ANDROID))
        self._replace_attrs(begin, values)
        end = bytearray(struct.pack('<HHIIIII', 0x103, 16, 24, 0, NONE, NONE, name))
        self.chunks[ends[0]:ends[0]] = [begin, end]

    def to_bytes(self):
        offsets, strings = [], bytearray()
        for value in self.strings:
            offsets.append(len(strings)); utf16 = value.encode('utf-16le'); length = len(utf16) // 2
            if self.flags & 0x100:
                encoded = value.encode('utf-8')
                strings += self._enc8(length) + self._enc8(len(encoded)) + encoded + b'\0'
            else: strings += self._enc16(length) + utf16 + b'\0\0'
        strings += b'\0' * (-len(strings) % 4)
        start = 28 + 4 * (len(offsets) + len(self.style_offsets))
        style_start = start + len(strings) if self.style_offsets else 0
        # Appending values invalidates a formerly sorted-pool assertion.
        pool = struct.pack('<HHI5I', 1, 28, start + len(strings) + len(self.style_data), len(offsets), len(self.style_offsets), self.flags & ~1, start, style_start)
        pool += struct.pack('<' + 'I' * (len(offsets) + len(self.style_offsets)), *(offsets + self.style_offsets)) + strings + self.style_data
        mapping = struct.pack('<HHI', 0x180, 8, 8 + 4 * len(self.resource_ids)) + struct.pack('<' + 'I' * len(self.resource_ids), *self.resource_ids)
        body = b''.join(pool if c is self.pool else mapping if c is self.resource_map else c for c in self.chunks)
        return struct.pack('<HHI', 3, 8, 8 + len(body)) + body
