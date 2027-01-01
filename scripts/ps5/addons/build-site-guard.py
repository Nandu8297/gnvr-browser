#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Builds site-guard.bin (see src/core/site_guard.cpp) from Adblock Plus lists.

  build-site-guard.py OUT --dangerous LIST... --ads LIST...

Only plain host rules (||host^) are used; everything else is ignored.
"""
import argparse
import pathlib
import re
import struct
import sys

RULE = re.compile(r"^\|\|([a-z0-9.-]+\.[a-z0-9-]+)\^$")
# A mistake in a list must never lock people out of these.
NEVER = {"google.com", "youtube.com", "github.com", "github.io", "duckduckgo.com", "wikipedia.org",
         "bing.com", "microsoft.com", "apple.com", "cloudflare.com", "reddit.com", "amazon.com",
         "playstation.com", "nandu8297.github.io"}


def fnv1a(text):
    h = 0xCBF29CE484222325
    for byte in text.encode("ascii"):
        h = ((h ^ byte) * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h


def hosts(paths):
    found = set()
    for path in paths:
        for line in pathlib.Path(path).read_text(encoding="utf-8").splitlines():
            match = RULE.match(line.strip().lower())
            if match and match.group(1) not in NEVER:
                found.add(match.group(1))
    return found


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("out")
    parser.add_argument("--dangerous", nargs="+", required=True)
    parser.add_argument("--ads", nargs="+", required=True)
    parser.add_argument("--min", type=int, default=20000)
    args = parser.parse_args()
    bad = hosts(args.dangerous)
    ads = hosts(args.ads) - bad
    if len(bad) < args.min or len(ads) < args.min:
        sys.exit(f"site guard: too few hosts ({len(bad)} dangerous, {len(ads)} ads)")
    bad, ads = sorted(map(fnv1a, bad)), sorted(map(fnv1a, ads))
    data = b"GSG1" + struct.pack("<II", len(bad), len(ads))
    data += struct.pack(f"<{len(bad)}Q", *bad) + struct.pack(f"<{len(ads)}Q", *ads)
    pathlib.Path(args.out).write_bytes(data)
    print(f"site guard: {len(bad)} dangerous hosts, {len(ads)} ad hosts, {len(data)} bytes")


main()
