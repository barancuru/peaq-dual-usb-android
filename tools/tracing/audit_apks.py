#!/usr/bin/env python3
"""Compare APK contents and typed binary manifests without extracting entries."""

import argparse
import hashlib
import json
import struct
from pathlib import Path
from zipfile import ZIP_STORED, ZipFile


def chunks(data, start):
    while start < len(data):
        kind, header, size = struct.unpack_from("<HHI", data, start)
        if not 8 <= header <= size <= len(data) - start:
            raise ValueError("invalid AXML chunk size")
        yield kind, header, data[start:start + size]
        start += size


def length(data, offset, width):
    value = int.from_bytes(data[offset:offset + width], "little")
    high = 1 << (width * 8 - 1)
    if value & high:
        following = int.from_bytes(data[offset + width:offset + 2 * width], "little")
        return (value & (high - 1)) << (width * 8) | following, offset + 2 * width
    return value, offset + width


def string_pool(chunk, header):
    count, _, flags, start, _ = struct.unpack_from("<IIIII", chunk, 8)
    utf8 = bool(flags & 0x100)
    strings = []
    for index in range(count):
        offset = start + struct.unpack_from("<I", chunk, header + index * 4)[0]
        size, offset = length(chunk, offset, 1 if utf8 else 2)
        if utf8:
            size, offset = length(chunk, offset, 1)
        strings.append(chunk[offset:offset + size * (1 if utf8 else 2)]
                       .decode("utf-8" if utf8 else "utf-16le"))
    return strings


def manifest(data):
    kind, header, size = struct.unpack_from("<HHI", data)
    if kind != 3 or size != len(data):
        raise ValueError("invalid binary Android manifest")
    strings = []
    resource_ids = []
    stack = []
    events = []

    def string(index):
        return None if index == 0xFFFFFFFF else strings[index]

    for kind, header, chunk in chunks(data, header):
        if kind == 1:
            strings = string_pool(chunk, header)
        elif kind == 0x180:
            resource_ids = [value for value, in struct.iter_unpack("<I", chunk[header:])]
        elif kind in (0x100, 0x101, 0x103):
            namespace, name = struct.unpack_from("<II", chunk, header)
            events.append({"kind": kind, "namespace": string(namespace), "name": string(name)})
            if kind == 0x103:
                stack.pop()
        elif kind == 0x104:
            text, _, _, value_type, value = struct.unpack_from("<IHBBI", chunk, header)
            events.append({"kind": kind, "text": string(text), "type": value_type,
                           "value": string(value) if value_type == 3 else value})
        elif kind == 0x102:
            namespace, name, start, stride, count = struct.unpack_from("<IIHHH", chunk, header)
            stack.append(string(name))
            attributes = []
            for index in range(count):
                offset = header + start + index * stride
                ns, key, raw, _, _, value_type, value = struct.unpack_from("<IIIHBBI", chunk, offset)
                attributes.append({
                    "namespace": string(ns), "name": string(key), "raw": string(raw),
                    "type": value_type, "value": string(value) if value_type == 3 else value,
                    "resource_id": resource_ids[key] if key < len(resource_ids) else 0,
                })
            events.append({"kind": kind, "namespace": string(namespace), "path": stack.copy(),
                           "attributes": attributes})
        else:
            raise ValueError(f"unsupported AXML chunk {kind:#x}")
    return events


def inventory(path):
    with ZipFile(path) as apk, path.open("rb") as stream:
        entries = {}
        for entry in apk.infolist():
            if entry.filename in entries:
                raise ValueError(f"duplicate APK entry: {entry.filename}")
            stream.seek(entry.header_offset)
            header = stream.read(30)
            if header[:4] != b"PK\x03\x04":
                raise ValueError("invalid ZIP local header")
            name_size, extra_size = struct.unpack_from("<HH", header, 26)
            offset = entry.header_offset + 30 + name_size + extra_size
            entries[entry.filename] = {
                "sha256": hashlib.sha256(apk.read(entry)).hexdigest(),
                "compression": entry.compress_type, "data_offset": offset,
                "native_16k_aligned": (offset % 16384 == 0)
                if entry.filename.startswith("lib/") and entry.filename.endswith(".so")
                and entry.compress_type == ZIP_STORED else None,
            }
        stream.seek(0)
        return {"sha256": hashlib.file_digest(stream, "sha256").hexdigest(),
                "manifest": manifest(apk.read("AndroidManifest.xml")), "entries": entries}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path)
    parser.add_argument("rebuilt", type=Path)
    args = parser.parse_args()
    original, rebuilt = inventory(args.original), inventory(args.rebuilt)
    before, after = original["entries"], rebuilt["entries"]
    changed = sorted(name for name in before.keys() & after.keys()
                     if before[name]["sha256"] != after[name]["sha256"])
    print(json.dumps({"original": original, "rebuilt": rebuilt, "changes": {
        "manifest": original["manifest"] != rebuilt["manifest"],
        "changed_payloads": changed, "added_entries": sorted(after.keys() - before.keys()),
        "removed_entries": sorted(before.keys() - after.keys()),
    }}, indent=2))


if __name__ == "__main__":
    main()
