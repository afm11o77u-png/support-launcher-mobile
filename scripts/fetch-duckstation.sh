#!/usr/bin/env bash
set -euo pipefail

DUCKSTATION_COMMIT="aa955b8ae28314ae061613f0ddf13183a98aca03"
DEST_DIR="third_party/duckstation"

if [ -d "$DEST_DIR/.git" ]; then
  CURRENT_COMMIT="$(git -C "$DEST_DIR" rev-parse HEAD || true)"
  if [ "$CURRENT_COMMIT" = "$DUCKSTATION_COMMIT" ]; then
    echo "DuckStation ($DUCKSTATION_COMMIT) already present at $DEST_DIR"
    exit 0
  fi
  echo "Existing DuckStation checkout ($CURRENT_COMMIT) does not match $DUCKSTATION_COMMIT; re-cloning..."
  rm -rf "$DEST_DIR"
fi

mkdir -p "$DEST_DIR"
git -C "$DEST_DIR" init
git -C "$DEST_DIR" remote add origin https://github.com/stenzek/duckstation.git
git -C "$DEST_DIR" fetch --depth 1 origin "$DUCKSTATION_COMMIT"
git -C "$DEST_DIR" checkout FETCH_HEAD

ACTUAL_COMMIT="$(git -C "$DEST_DIR" rev-parse HEAD)"
if [ "$ACTUAL_COMMIT" != "$DUCKSTATION_COMMIT" ]; then
  echo "ERROR: Expected DuckStation commit $DUCKSTATION_COMMIT but got $ACTUAL_COMMIT" >&2
  exit 1
fi

echo "Fetched DuckStation ($ACTUAL_COMMIT) into $DEST_DIR"

# Fix upstream Android logPriority[LOGLEVEL_COUNT] array size mismatch in src/common/log.cpp
sed -i '/\/\/ PERF$/d; /\/\/ PROFILE$/d' "$DEST_DIR/src/common/log.cpp"
# Fix stale __ANDROID__ reference to removed audio_expansion_mode in src/core/settings.cpp
sed -i '/audio_expansion_mode = AudioExpansionMode::Disabled;/d' "$DEST_DIR/src/core/settings.cpp"

RES_DEST="android/app/src/main/assets/duckstation/resources"
mkdir -p "$RES_DEST"
cp -f "$DEST_DIR/data/resources/gamedb.yaml" "$RES_DEST/gamedb.yaml"
cp -f "$DEST_DIR/data/resources/discdb.yaml" "$RES_DEST/discdb.yaml"
echo "Copied DuckStation game/disc databases into $RES_DEST"

ZSTD_TAG="v1.5.6"
ZSTD_DIR="third_party/zstd"
if [ ! -f "$ZSTD_DIR/lib/zstd.h" ]; then
  rm -rf "$ZSTD_DIR"
  git clone --depth 1 --branch "$ZSTD_TAG" https://github.com/facebook/zstd.git "$ZSTD_DIR"
  echo "Fetched zstd ($ZSTD_TAG) into $ZSTD_DIR"
else
  echo "zstd ($ZSTD_TAG) already present at $ZSTD_DIR"
fi
