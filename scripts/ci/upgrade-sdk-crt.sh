#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Upgrade the CRT of an installed ps5-payload-sdk so payloads run on
# firmware 14.0 and later.
#
# The pacbrew bundle (v0.41.1) ships a CRT whose kernel.c only knows
# firmware up to 13.60. On 14.0 the CRT's kernel_get_fw_version() switch
# hits `default: return -ENOSYS`, so every payload (the spawn broker and the
# WebProcess/NetworkProcess ELF) exits before main() and the browser never
# starts. ps5-payload-dev/sdk v0.45+ (and master) add the 14.0..14.42
# offsets; this script takes the CRT objects from one of those releases and
# drops them over the installed bundle.
#
#   scripts/ci/upgrade-sdk-crt.sh [--dry-run]
#
# Environment:
#   PS5_SDK_CRT_VERSION  sdk release tag to take the CRT from  (required, e.g. v0.50)
#   PS5_SDK_CRT_SHA256   sha256 of ps5-payload-sdk.zip         (optional)
#   PS5_PAYLOAD_SDK      install location                      (/opt/ps5-payload-sdk)
set -euo pipefail

DRY=0
[[ "${1:-}" == "--dry-run" ]] && DRY=1

VERSION="${PS5_SDK_CRT_VERSION:?PS5_SDK_CRT_VERSION is required}"
SHA256="${PS5_SDK_CRT_SHA256:-}"
DEST="${PS5_PAYLOAD_SDK:-/opt/ps5-payload-sdk}"
LIB="${DEST}/target/lib"
URL="https://github.com/ps5-payload-dev/sdk/releases/download/${VERSION}/ps5-payload-sdk.zip"

log() { printf '[sdk-crt] %s\n' "$*"; }
die() { printf '[sdk-crt] error: %s\n' "$*" >&2; exit 1; }

[[ -d "${LIB}" ]] || die "no SDK at ${DEST} (${LIB} missing); install the bundle first"

# CRT and libc/libc++ objects that carry (or must stay in lockstep with) the
# per-firmware kernel offsets compiled into the CRT.
FILES=(crt1.o crti.o crtn.o crtbegin.o crtbeginS.o crtend.o crtendS.o
       libc.a libc++.a libc++abi.a libc++experimental.a)

WORK="$(mktemp -d "${RUNNER_TEMP:-/tmp}/sdkcrt.XXXXXX")"
trap 'rm -rf -- "${WORK}"' EXIT

if (( DRY )); then
    log "would download ${URL} and replace ${#FILES[@]} files under ${LIB}"
    for f in "${FILES[@]}"; do
        log "  ${f}"
    done
    exit 0
fi

log "downloading ${URL}"
curl -fsSL --retry 3 -o "${WORK}/sdk.zip" "${URL}"
if [[ -n "${SHA256}" ]]; then
    echo "${SHA256}  ${WORK}/sdk.zip" | sha256sum --check --quiet - \
        || die "checksum mismatch for ${VERSION} ps5-payload-sdk.zip"
fi
unzip -q "${WORK}/sdk.zip" -d "${WORK}/new"

NEW_LIB="$(find "${WORK}/new" -type d -path '*/target/lib' | head -1)"
[[ -d "${NEW_LIB}" ]] || die "unexpected zip layout: no target/lib directory"

for f in "${FILES[@]}"; do
    [[ -f "${NEW_LIB}/${f}" ]] || die "missing ${f} in ${VERSION} CRT"
    cp -f -- "${NEW_LIB}/${f}" "${LIB}/${f}"
    log "replaced ${f}"
done

log "CRT upgraded to ${VERSION} (14.0+ offsets)"
