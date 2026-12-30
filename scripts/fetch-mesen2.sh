#!/usr/bin/env bash
set -euo pipefail

MESEN2_TAG="2.1.1"
MESEN2_COMMIT="137ae7ce3bf3f539d007e2c4ef3cb3b6c97672a1"
DEST_DIR="third_party/mesen2"

if [ -d "$DEST_DIR/.git" ]; then
  CURRENT_COMMIT="$(git -C "$DEST_DIR" rev-parse HEAD || true)"
  if [ "$CURRENT_COMMIT" = "$MESEN2_COMMIT" ]; then
    echo "Mesen2 $MESEN2_TAG ($MESEN2_COMMIT) already present at $DEST_DIR"
    exit 0
  fi
  echo "Existing Mesen2 checkout ($CURRENT_COMMIT) does not match $MESEN2_COMMIT; re-cloning..."
  rm -rf "$DEST_DIR"
fi

mkdir -p "$(dirname "$DEST_DIR")"
git clone --depth 1 --branch "$MESEN2_TAG" https://github.com/SourMesen/Mesen2.git "$DEST_DIR"

ACTUAL_COMMIT="$(git -C "$DEST_DIR" rev-parse HEAD)"
if [ "$ACTUAL_COMMIT" != "$MESEN2_COMMIT" ]; then
  echo "ERROR: Expected Mesen2 commit $MESEN2_COMMIT but got $ACTUAL_COMMIT" >&2
  exit 1
fi

echo "Fetched Mesen2 $MESEN2_TAG ($ACTUAL_COMMIT) into $DEST_DIR"
