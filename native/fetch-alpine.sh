#!/bin/bash
# Puts the pinned Alpine mini root filesystem into the app's assets.
# Named .bin because the Android build tools unpack .gz assets on their own.
set -euo pipefail
VER=3.25.1
SHA=ec3045bc27d4fdb0a6f4405f7f8a71058477832225c03f853f062e949d442964
OUT="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/alpine-rootfs.bin"
mkdir -p "$(dirname "$OUT")"
[ -f "$OUT" ] || curl -sSfL -o "$OUT" "https://dl-cdn.alpinelinux.org/alpine/v${VER%.*}/releases/aarch64/alpine-minirootfs-$VER-aarch64.tar.gz"
echo "$SHA  $OUT" | shasum -a 256 -c - || { rm -f "$OUT"; exit 1; }
