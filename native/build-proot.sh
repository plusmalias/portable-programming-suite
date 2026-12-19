#!/bin/bash
# Builds proot and its loader for arm64 Android, with talloc linked statically.
# Output: app/src/main/jniLibs/arm64-v8a/{libproot.so,libproot-loader.so}
# proot is GPL-2.0, talloc is LGPL-3.0. Versions and checksums match termux-packages.
set -euo pipefail
PROOT_VER=5.1.107.105
PROOT_SHA=d41ccba799f2998b19f13b89cf1bcc756cdd1f264f8d74f41fbf6bcf77990971
TALLOC_VER=2.5.0
TALLOC_SHA=912afa237510ae542a7733998eb18a12bcda35ab6729c8e2ddb43e8d0ebab007

HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="$HERE/work"
OUT="$HERE/../app/src/main/jniLibs/arm64-v8a"
NDK="${ANDROID_NDK:-$HOME/Projects/.toolchain/android-sdk/ndk/27.3.13750724}"
LLVM="$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin"
CC="$LLVM/aarch64-linux-android26-clang"

fetch() { # url sha file
  [ -f "$3" ] || curl -sSfL -o "$3" "$1"
  echo "$2  $3" | shasum -a 256 -c - >/dev/null || { echo "Checksum mismatch: $3" >&2; rm -f "$3"; exit 1; }
}
mkdir -p "$WORK/dl" "$OUT"
fetch "https://github.com/termux/proot/archive/v$PROOT_VER.zip" "$PROOT_SHA" "$WORK/dl/proot-$PROOT_VER.zip"
fetch "https://www.samba.org/ftp/talloc/talloc-$TALLOC_VER.tar.gz" "$TALLOC_SHA" "$WORK/dl/talloc-$TALLOC_VER.tar.gz"
rm -rf "$WORK/src" "$WORK/lib" "$WORK/shim"
mkdir -p "$WORK/src" "$WORK/lib" "$WORK/shim"
unzip -q "$WORK/dl/proot-$PROOT_VER.zip" -d "$WORK/src"
tar xzf "$WORK/dl/talloc-$TALLOC_VER.tar.gz" -C "$WORK/src"
TALLOC="$WORK/src/talloc-$TALLOC_VER"
# Upstream relies on an implicit <string.h>, which NDK 27's clang rejects.
ASHMEM="$WORK/src/proot-$PROOT_VER/src/extension/ashmem_memfd/ashmem_memfd.c"
{ echo '#include <string.h>'; cat "$ASHMEM"; } > "$ASHMEM.tmp" && mv "$ASHMEM.tmp" "$ASHMEM"

"$CC" -O2 -fPIC -I"$HERE/talloc-shim" -I"$TALLOC" -c "$TALLOC/talloc.c" -o "$WORK/lib/talloc.o"
"$LLVM/llvm-ar" rcs "$WORK/lib/libtalloc.a" "$WORK/lib/talloc.o"
# proot only needs talloc.h from the source tree, so keep it apart from the shim.
mkdir -p "$WORK/lib/include" && cp "$TALLOC/talloc.h" "$WORK/lib/include/"
# The makefile calls plain `readelf`, which macOS does not have.
ln -s "$LLVM/llvm-readelf" "$WORK/shim/readelf"

cd "$WORK/src/proot-$PROOT_VER/src"
# loader-info.awk does hex arithmetic, which macOS awk silently turns into 0. Build the loader first
# and write loader-info.c here, then check the offset.
export PATH="$WORK/shim:$PATH"
export CPPFLAGS="-I$WORK/lib/include -DARG_MAX=131072 -DVERSION=\\\"$PROOT_VER\\\""
export LDFLAGS="-L$WORK/lib -Wl,-z,max-page-size=16384"
# The makefile links the loader with its own flags. Through the environment it adds to them; on the
# make command line this would replace them. Phones with 16 KB pages can't load a 4 KB-aligned loader.
export LOADER_LDFLAGS="-Wl,-z,max-page-size=16384"
build() {
  make -j4 GIT=false CC="$CC" STRIP="$LLVM/llvm-strip" OBJCOPY="$LLVM/llvm-objcopy" OBJDUMP="$LLVM/llvm-objdump" \
       PROOT_UNBUNDLE_LOADER=/nonexistent "$@"
}
build loader/loader
sym() { readelf -s loader/loader | awk -v n="$1" '$8 == n { print $2; exit }'; }
OFFSET=$(( 0x$(sym pokedata_workaround) - 0x$(sym _start) ))
[ "$OFFSET" -gt 0 ] || { echo "Bad loader offset: $OFFSET" >&2; exit 1; }
printf '#include <unistd.h>\nconst ssize_t offset_to_pokedata_workaround=%d;\n' "$OFFSET" > loader/loader-info.c
build proot
grep -q "=$OFFSET;" loader/loader-info.c || { echo "loader-info.c was regenerated" >&2; exit 1; }
echo "Loader offset: $OFFSET"

"$LLVM/llvm-strip" -o "$OUT/libproot.so" proot
"$LLVM/llvm-strip" -o "$OUT/libproot-loader.so" loader/loader
ls -l "$OUT"
"$LLVM/llvm-readelf" -d "$OUT/libproot.so" | grep NEEDED
cat build.h
