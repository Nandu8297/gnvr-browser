#!/usr/bin/env python3
"""Makes android/assets/blocklist.bin from the open-source StevenBlack hosts list.

Use:  python3 tools/update_blocklist.py            (downloads the newest list)
      python3 tools/update_blocklist.py hosts.txt  (uses a file you already have)
"""
import pathlib
import struct
import sys
import urllib.request

SOURCE = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
OUT = pathlib.Path(__file__).resolve().parent.parent / "android/assets/blocklist.bin"


def fnv1a(text):
    """The same 64-bit hash as Blocklist.hash() in Java."""
    h = 0xCBF29CE484222325
    for byte in text.encode("ascii"):
        h = ((h ^ byte) * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h - (1 << 64) if h >= 1 << 63 else h  # Java numbers are signed


def hosts(text):
    """Yields every blocked host. Lines look like: 0.0.0.0 ads.example.com # note"""
    for line in text.splitlines():
        parts = line.split("#", 1)[0].split()
        if len(parts) >= 2 and parts[0] == "0.0.0.0":
            host = parts[1].lower().rstrip(".")
            if "." in host and host.isascii() and not host.replace(".", "").isdigit():
                yield host


def main():
    if len(sys.argv) > 1:
        text = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
    else:
        text = urllib.request.urlopen(SOURCE, timeout=60).read().decode("utf-8")
    numbers = sorted({fnv1a(h) for h in hosts(text)})
    if len(numbers) < 10000:
        sys.exit(f"Only {len(numbers)} hosts found. The old file was kept.")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_bytes(struct.pack(">II", 0x5A424C31, len(numbers)) + struct.pack(f">{len(numbers)}q", *numbers))
    print(f"{len(numbers)} hosts written to {OUT}")


main()
