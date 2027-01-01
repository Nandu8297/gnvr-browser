#!/usr/bin/env bash
# Builds the PS5 package. It only adds a tile that opens the start page in the console's own browser.
# Needs: git, python3, dotnet-sdk-10.0 and rsvg-convert (Ubuntu package librsvg2-bin), python3-pil.
# Other address or file name:  START_URL=https://example.com/ NAME=my-tile ./build.sh
set -euo pipefail                                       # stop at the first error
cd "$(dirname "$0")"

# The open-source packer (GPL-3.0). It is downloaded, not copied into this repository.
PACKER=https://github.com/kvnhrt/ps5-browser-app
COMMIT=d427877157b5ffdf90847a0c3ad54c7025100f55         # fixed version, so it cannot change unseen
NAME=${NAME:-gnvr-browser-ps5-1.1.0}

if [ ! -d build/packer/.git ]; then
  git init -q build/packer
  git -C build/packer fetch -q --depth 1 "$PACKER" "$COMMIT"
  git -C build/packer checkout -q FETCH_HEAD
fi
[ "$(git -C build/packer rev-parse HEAD)" = "$COMMIT" ] || { echo "Wrong packer version"; exit 1; }

rm -rf build/app build/out && mkdir -p build/app/sce_sys build/out ../dist
python3 - "${START_URL:-}" <<'PY'
import json, sys
p = json.load(open("param.json", encoding="utf-8"))
if sys.argv[1]:
    p["deeplinkUri"] = sys.argv[1]                      # use the address given by the user
assert p["deeplinkUri"].startswith("https://"), "The address must use https"
json.dump(p, open("build/app/sce_sys/param.json", "w", encoding="utf-8"), indent=2, ensure_ascii=False)
print("Opens:", p["deeplinkUri"])
PY
rsvg-convert -w 512 -h 512 icon.svg -o build/app/sce_sys/icon0.png
python3 -c "from PIL import Image; f='build/app/sce_sys/icon0.png'; Image.open(f).convert('RGBA').save(f)"   # PS5 wants 32-bit colour
: > build/app/eboot.bin                                 # empty on purpose: the package runs no program

dotnet run --project build/packer/tools/pkg-builder -c Release -- "$PWD/build/app" "$PWD/build/out"
cp build/out/*.pkg "../dist/$NAME.pkg"
echo "Ready: dist/$NAME.pkg"
