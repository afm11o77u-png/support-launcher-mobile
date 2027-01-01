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
# Enable POSIX FileSystem and Path implementations on Android in src/common/file_system.cpp
git -C "$DEST_DIR" checkout -- src/common/file_system.cpp
sed -i 's/^#ifndef __ANDROID__$/#if 1/; s/^#elif !defined(__ANDROID__)$/#else/' "$DEST_DIR/src/common/file_system.cpp"

# Enable POSIX MemMap and SharedMemoryMappingArea on Android API 26+ in src/common/memmap.cpp
git -C "$DEST_DIR" checkout -- src/common/memmap.cpp
python3 - "$DEST_DIR/src/common/memmap.cpp" <<'PYEOF'
import sys
path = sys.argv[1]
with open(path, "r", encoding="utf-8") as f:
    src = f.read().replace("\r\n", "\n")

replacements = [
    (
        "#elif !defined(__ANDROID__)\n#include <cerrno>\n#include <dlfcn.h>\n#include <fcntl.h>\n#include <sys/mman.h>\n#include <unistd.h>\n#endif",
        "#else\n#include <cerrno>\n#include <dlfcn.h>\n#include <fcntl.h>\n#include <sys/mman.h>\n#include <unistd.h>\n#ifdef __ANDROID__\n#include <sys/syscall.h>\nstatic inline int android_memfd_create(const char* name, unsigned int flags) {\n  return static_cast<int>(syscall(__NR_memfd_create, name, flags));\n}\n#endif\n#endif",
    ),
    (
        "#elif !defined(__ANDROID__)\n\nbool MemMap::MemProtect",
        "#else\n\nbool MemMap::MemProtect",
    ),
    (
        "  const int fd = is_anonymous ? memfd_create(\"\", 0) : shm_open(name, O_CREAT | O_EXCL | O_RDWR, 0600);",
        "#ifdef __ANDROID__\n  const int fd = android_memfd_create(name ? name : \"\", 0);\n#else\n  const int fd = is_anonymous ? memfd_create(\"\", 0) : shm_open(name, O_CREAT | O_EXCL | O_RDWR, 0600);\n#endif",
    ),
    (
        "  shm_unlink(name);\n}",
        "#ifndef __ANDROID__\n  shm_unlink(name);\n#else\n  (void)name;\n#endif\n}",
    ),
]

for old, new in replacements:
    assert old in src, f"Pattern not found in memmap.cpp: {old!r}"
    src = src.replace(old, new, 1)

src = src.replace("shm_unlink(name);", "#ifndef __ANDROID__\n      shm_unlink(name);\n#endif")

with open(path, "w", encoding="utf-8", newline="\n") as f:
    f.write(src)
PYEOF

# Fix upstream __ANDROID__ compile issues in src/core/system.cpp (zlib uncompress2, Error::SetStringView, MediaCapture)
git -C "$DEST_DIR" checkout -- src/core/system.cpp
python3 - "$DEST_DIR/src/core/system.cpp" <<'PYEOF'
import sys
path = sys.argv[1]
with open(path, "r", encoding="utf-8") as f:
    src = f.read().replace("\r\n", "\n")

replacements = [
    (
        "const int err = uncompress2(dst.data(), &dest_len, compressed_data.data(), &source_len);",
        "const int err = uncompress(dst.data(), &dest_len, compressed_data.data(), source_len);",
    ),
    (
        'Error::SetStringView(error, "Missing SBI file.", "The selected game requires a SBI file to run properly.");',
        'Error::SetStringView(error, "Missing SBI file. The selected game requires a SBI file to run properly.");',
    ),
    (
        "  if (parameters.start_media_capture)\n    StartMediaCapture({});",
        "#ifndef __ANDROID__\n  if (parameters.start_media_capture)\n    StartMediaCapture({});\n#endif",
    ),
    (
        "  if (s_media_capture)\n    StopMediaCapture();",
        "#ifndef __ANDROID__\n  if (s_media_capture)\n    StopMediaCapture();\n#endif",
    ),
    (
        "  if (s_media_capture && s_media_capture->IsCapturingVideo()) [[unlikely]]",
        "#ifndef __ANDROID__\n  if (s_media_capture && s_media_capture->IsCapturingVideo()) [[unlikely]]",
    ),
    (
        "      if (!g_gpu->SendDisplayToMediaCapture(s_media_capture.get())) [[unlikely]]\n        StopMediaCapture();\n    }\n  }",
        "      if (!g_gpu->SendDisplayToMediaCapture(s_media_capture.get())) [[unlikely]]\n        StopMediaCapture();\n    }\n  }\n#endif",
    ),
    (
        "static std::string_view GetCaptureTypeForMessage(",
        "#ifndef __ANDROID__\nstatic std::string_view GetCaptureTypeForMessage(",
    ),
    (
        "  Host::OnMediaCaptureStopped();\n}\n\nstd::string System::GetGameSaveStateFileName",
        "  Host::OnMediaCaptureStopped();\n}\n#endif\n\nstd::string System::GetGameSaveStateFileName",
    ),
]

for old, new in replacements:
    assert old in src, f"Pattern not found in system.cpp: {old!r}"
    src = src.replace(old, new, 1)

with open(path, "w", encoding="utf-8", newline="\n") as f:
    f.write(src)
PYEOF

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
