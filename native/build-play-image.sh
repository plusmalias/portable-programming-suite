#!/bin/bash
# Packs Linux, Claude Code and the tools into one file for the Google Play version, which may not download programs.
# Needs Docker, on any computer. Output: app/src/play/assets/{alpine-rootfs.bin,linux.version}
#
# Run it again for every release, so people get the newest Claude Code. Claude Code belongs to Anthropic: shipping it
# inside an app needs their agreement first. See docs/RELEASE.md.
set -euo pipefail
VER=3.25
KEY_SHA=395759c1f7449ef4cdef305a42e820f3c766d6090d142634ebdb049f113168b6
OUT="$(cd "$(dirname "$0")/.." && pwd)/app/src/play/assets"
mkdir -p "$OUT"
docker run --rm --platform linux/arm64 -v "$OUT":/out -e KEY_SHA="$KEY_SHA" "alpine:$VER" /bin/sh -euc '
  apk add -q --no-cache tar gzip
  R=/image; mkdir -p $R/etc/apk/keys
  cp /etc/apk/keys/* $R/etc/apk/keys/; cp /etc/apk/repositories $R/etc/apk/repositories
  # Anthropic'"'"'s signed repository, stable channel, with the key checked like the full version does.
  wget -q -O $R/etc/apk/keys/claude-code.rsa.pub https://downloads.claude.ai/keys/claude-code.rsa.pub
  echo "$KEY_SHA  $R/etc/apk/keys/claude-code.rsa.pub" | sha256sum -c -
  echo https://downloads.claude.ai/claude-code/apk/stable >> $R/etc/apk/repositories
  apk --root $R --initdb --no-cache --keys-dir $R/etc/apk/keys --repositories-file $R/etc/apk/repositories add \
    alpine-base bash curl git less nodejs npm openssh-client-default python3 py3-pip ripgrep ca-certificates tzdata claude-code github-cli build-base cmake
  chroot $R claude --version
  apk --root $R list -I | sort | sha256sum | cut -c1-16 > /out/linux.version
  rm -rf $R/root/.claude* $R/root/.cache $R/root/.npm $R/var/cache/apk/* $R/tmp/* $R/dev/* $R/proc/* $R/sys/*
  # pax keeps long names in a form the app can read.
  tar --format=pax --numeric-owner --owner=0 --group=0 -C $R -cf - . | gzip -9 > /out/alpine-rootfs.bin
'
SIZE=$(( $(wc -c < "$OUT/alpine-rootfs.bin") / 1000000 ))
echo "Packed $SIZE MB, version $(cat "$OUT/linux.version")"
# Google Play takes 500 MB for an app's main part, and the rest of the app needs a little.
[ "$SIZE" -lt 460 ] || { echo "Too large for Google Play. Leave out build-base and cmake." >&2; exit 1; }
