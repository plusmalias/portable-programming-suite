#!/bin/bash
# Rebuilds libtermux.so (the pty helper of Termux's terminal-emulator, Apache-2.0) with 16 KB alignment.
# The published library has 4 KB alignment. The version must match terminal-emulator in app/build.gradle.kts.
set -euo pipefail
VER=v0.118.3
SHA=af9485e2f170eb91b5c5594063190727fd5d4b7932a30e32349c6fdea0b7eee5
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/work/dl/termux-$VER.c"
OUT="$HERE/../app/src/main/jniLibs/arm64-v8a"
NDK="${ANDROID_NDK:-$HOME/Projects/.toolchain/android-sdk/ndk/27.3.13750724}"
LLVM="$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin"
mkdir -p "$(dirname "$SRC")" "$OUT"
[ -f "$SRC" ] || curl -sSfL -o "$SRC" "https://raw.githubusercontent.com/termux/termux-app/$VER/terminal-emulator/src/main/jni/termux.c"
echo "$SHA  $SRC" | shasum -a 256 -c - >/dev/null || { echo "Checksum mismatch" >&2; rm -f "$SRC"; exit 1; }
"$LLVM/aarch64-linux-android26-clang" -std=c11 -Wall -Wextra -Os -fPIC -shared -s \
  -Wl,-z,max-page-size=16384 -Wl,-soname,libtermux.so -o "$OUT/libtermux.so" "$SRC"
