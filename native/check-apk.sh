#!/bin/bash
# Fails if a native library in the APK can't load on a phone with 16 KB memory pages.
set -euo pipefail
APK="$1"; L="$HOME/Projects/.toolchain/android-sdk/ndk/27.3.13750724/toolchains/llvm/prebuilt/darwin-x86_64/bin"
D="$(mktemp -d)"; trap 'rm -rf "$D"' EXIT
unzip -qj "$APK" 'lib/arm64-v8a/*' -d "$D"
bad=0
for f in "$D"/*.so; do
  while read -r _ off addr _ _ _ rest; do
    align="${rest##* }"
    if (( align < 0x4000 || (off - addr) % 0x4000 != 0 )); then echo "BAD  $(basename "$f") align=$align off=$off addr=$addr"; bad=1; fi
  done < <("$L/llvm-readelf" -lW "$f" | grep -E '^ +LOAD')
  echo "seen $(basename "$f")"
done
for n in libproot libproot-loader libtermux; do [ -f "$D/$n.so" ] || { echo "MISSING $n.so"; bad=1; }; done
exit $bad
