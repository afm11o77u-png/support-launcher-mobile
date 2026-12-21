#!/usr/bin/env bash
set -euo pipefail

DEST_DIR="android/app/src/main/jniLibs/arm64-v8a"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

mkdir -p "$DEST_DIR"

fetch_core() {
  local url="$1"
  local raw_name="$2"
  local out_name="$3"
  local zip_path="$TMP_DIR/${raw_name}.zip"

  echo "Downloading $url ..."
  curl -fsSL "$url" -o "$zip_path"
  unzip -oq "$zip_path" "$raw_name" -d "$TMP_DIR"
  mv -f "$TMP_DIR/$raw_name" "$DEST_DIR/$out_name"
  chmod 0755 "$DEST_DIR/$out_name"
  ls -lh "$DEST_DIR/$out_name"
}

fetch_core \
  "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/fceumm_libretro_android.so.zip" \
  "fceumm_libretro_android.so" \
  "libfceumm_libretro_android.so"

fetch_core \
  "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/snes9x_libretro_android.so.zip" \
  "snes9x_libretro_android.so" \
  "libsnes9x_libretro_android.so"
