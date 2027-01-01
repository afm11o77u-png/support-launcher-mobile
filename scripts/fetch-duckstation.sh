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

# Fix RW_RAW vs non-interleaved RW subchannel mismatch in src/util/cd_image_chd.cpp and log track/index layout
git -C "$DEST_DIR" checkout -- src/util/cd_image_chd.cpp
python3 - "$DEST_DIR/src/util/cd_image_chd.cpp" <<'PYEOF'
import sys
path = sys.argv[1]
with open(path, "r", encoding="utf-8") as f:
    src = f.read().replace("\r\n", "\n")

old = """  m_lba_count = disc_lba;
  AddLeadOutIndex();

  m_sbi.LoadFromImagePath(filename);

  return Seek(1, Position{0, 0, 0});"""

new = """  m_lba_count = disc_lba;
  AddLeadOutIndex();

  // Detect CHDs whose CHT2 metadata declares SUBTYPE:RW_RAW but actually store non-interleaved (RW) subchannels.
  for (Track& track : m_tracks)
  {
    if (track.submode != SubchannelMode::RawInterleaved)
      continue;

    auto idx_it = std::find_if(m_indices.begin(), m_indices.end(), [&track](const Index& idx) {
      return idx.track_number == track.track_number && !idx.is_pregap && idx.length > 0;
    });
    if (idx_it == m_indices.end())
      continue;

    const LBA probe_lba = (idx_it->length > 1) ? 1 : 0;
    u32 hunk_offset = 0;
    if (!UpdateHunkBuffer(*idx_it, probe_lba, hunk_offset))
      continue;

    const u8* raw_sub = &m_hunk_buffer[hunk_offset + RAW_SECTOR_SIZE];
    u8 deint_sub[ALL_SUBCODE_SIZE];
    DeinterleaveSubcode(raw_sub, deint_sub);

    SubChannelQ subq_deint{};
    SubChannelQ subq_raw{};
    std::memcpy(subq_deint.data.data(), deint_sub + (1 * SUBCHANNEL_BYTES_PER_FRAME), SUBCHANNEL_BYTES_PER_FRAME);
    std::memcpy(subq_raw.data.data(), raw_sub + (1 * SUBCHANNEL_BYTES_PER_FRAME), SUBCHANNEL_BYTES_PER_FRAME);

    const bool expected_data = (track.mode != TrackMode::Audio);
    if (!subq_deint.IsCRCValid() && subq_raw.IsCRCValid() && subq_raw.IsData() == expected_data)
    {
      track.submode = SubchannelMode::Raw;
      for (Index& idx : m_indices)
      {
        if (idx.track_number == track.track_number)
          idx.submode = SubchannelMode::Raw;
      }
      WARNING_LOG("[CDImageWarn] Track {} declares SUBTYPE:RW_RAW in CHD metadata, but subchannel data is non-interleaved (RW); treating as RW",
                  track.track_number);
    }
  }

  auto track_mode_str = [](TrackMode m) -> const char* {
    switch (m)
    {
      case TrackMode::Audio: return "AUDIO";
      case TrackMode::Mode1: return "MODE1";
      case TrackMode::Mode1Raw: return "MODE1_RAW";
      case TrackMode::Mode2: return "MODE2";
      case TrackMode::Mode2Form1: return "MODE2_FORM1";
      case TrackMode::Mode2Form2: return "MODE2_FORM2";
      case TrackMode::Mode2FormMix: return "MODE2_FORM_MIX";
      case TrackMode::Mode2Raw: return "MODE2_RAW";
      default: return "UNKNOWN";
    }
  };
  auto submode_str = [](SubchannelMode s) -> const char* {
    switch (s)
    {
      case SubchannelMode::None: return "NONE";
      case SubchannelMode::RawInterleaved: return "RW_RAW";
      case SubchannelMode::Raw: return "RW";
      default: return "UNKNOWN";
    }
  };

  INFO_LOG("[CDImageInfo] File='{}' Tracks={} TotalLBA={}", Path::GetFileName(filename), m_tracks.size(), m_lba_count);
  for (const Track& track : m_tracks)
  {
    INFO_LOG("[CDImageInfo] Track {}: mode={} submode={} start_lba={} length={} control=0x{:02X}",
             track.track_number, track_mode_str(track.mode), submode_str(track.submode),
             track.start_lba, track.length, track.control.bits);
  }
  for (const Index& idx : m_indices)
  {
    INFO_LOG("[CDImageInfo]   Index {}.{}: disc_lba={} file_offset={} length={} pregap={} submode={}",
             idx.track_number, idx.index_number, idx.start_lba_on_disc, idx.file_offset,
             idx.length, idx.is_pregap ? 1 : 0, submode_str(idx.submode));
  }

  m_sbi.LoadFromImagePath(filename);

  return Seek(1, Position{0, 0, 0});"""

assert old in src, "Pattern not found in cd_image_chd.cpp"
src = src.replace(old, new, 1)

with open(path, "w", encoding="utf-8", newline="\n") as f:
    f.write(src)
PYEOF

# Fix GLSL ES noperspective interpolation support (only use when GL_NV_shader_noperspective_interpolation is present)
git -C "$DEST_DIR" checkout -- src/util/opengl_device.cpp src/util/shadergen.cpp src/core/gpu_hw.cpp
python3 - "$DEST_DIR" <<'PYEOF'
import os, sys

dest = sys.argv[1]

# 1. src/util/opengl_device.cpp
opengl_dev_path = os.path.join(dest, "src/util/opengl_device.cpp")
with open(opengl_dev_path, "r", encoding="utf-8") as f:
    src = f.read().replace("\r\n", "\n")
old = "  m_features.noperspective_interpolation = !is_gles;"
new = "  m_features.noperspective_interpolation = !is_gles || GLAD_GL_NV_shader_noperspective_interpolation;"
assert old in src, "noperspective_interpolation line not found in opengl_device.cpp"
src = src.replace(old, new, 1)
with open(opengl_dev_path, "w", encoding="utf-8", newline="\n") as f:
    f.write(src)

# 2. src/util/shadergen.cpp
shadergen_path = os.path.join(dest, "src/util/shadergen.cpp")
with open(shadergen_path, "r", encoding="utf-8") as f:
    src = f.read().replace("\r\n", "\n")

old_hdr = """    if (GLAD_GL_ARB_blend_func_extended)
      ss << "#extension GL_ARB_blend_func_extended : require\\n";"""
new_hdr = """    if (GLAD_GL_ARB_blend_func_extended)
      ss << "#extension GL_ARB_blend_func_extended : require\\n";
    if (GLAD_GL_NV_shader_noperspective_interpolation)
      ss << "#extension GL_NV_shader_noperspective_interpolation : require\\n";"""
assert old_hdr in src, "GLSLES header extension block not found in shadergen.cpp"
src = src.replace(old_hdr, new_hdr, 1)

old_vs = """  const char* qualifier =
    GetInterpolationQualifier(m_use_glsl_interface_blocks, msaa, ssaa, true);"""
# Guard noperspective_color in DeclareVertexEntryPoint and DeclareFragmentEntryPoint
src = src.replace(
    '(noperspective_color ? "noperspective " : "")',
    '((noperspective_color && (m_shader_language != GPUShaderLanguage::GLSLES || GLAD_GL_NV_shader_noperspective_interpolation)) ? "noperspective " : "")',
)
with open(shadergen_path, "w", encoding="utf-8", newline="\n") as f:
    f.write(src)

# 3. src/core/gpu_hw.cpp
gpu_hw_path = os.path.join(dest, "src/core/gpu_hw.cpp")
with open(gpu_hw_path, "r", encoding="utf-8") as f:
    src = f.read().replace("\r\n", "\n")
old_gen = "m_write_mask_as_depth, ShouldDisableColorPerspective(), m_supports_dual_source_blend,"
new_gen = "m_write_mask_as_depth, features.noperspective_interpolation && ShouldDisableColorPerspective(), m_supports_dual_source_blend,"
assert old_gen in src, "GPU_HW_ShaderGen call not found in gpu_hw.cpp"
src = src.replace(old_gen, new_gen, 1)
with open(gpu_hw_path, "w", encoding="utf-8", newline="\n") as f:
    f.write(src)

# 4. src/util/opengl_pipeline.cpp - include shader stage/name in compile error logs
opengl_pl_path = os.path.join(dest, "src/util/opengl_pipeline.cpp")
with open(opengl_pl_path, "r", encoding="utf-8") as f:
    src = f.read().replace("\r\n", "\n")
old_err = """      ERROR_LOG("Shader failed to compile:\\n{}", info_log);
      Error::SetStringFmt(error, "Shader failed to compile:\\n{}", info_log);"""
new_err = """      const char* stage_name = (m_stage == GPUShaderStage::Vertex) ? "Vertex" :
                               (m_stage == GPUShaderStage::Fragment) ? "Fragment" :
                               (m_stage == GPUShaderStage::Geometry) ? "Geometry" : "Compute";
      const char* shader_name = m_debug_name.empty() ? "unnamed" : m_debug_name.c_str();
      ERROR_LOG("Shader failed to compile (stage={}, name={}):\\n{}", stage_name, shader_name, info_log);
      Error::SetStringFmt(error, "Shader failed to compile (stage={}, name={}):\\n{}", stage_name, shader_name, info_log);"""
assert old_err in src, "Shader failed to compile block not found in opengl_pipeline.cpp"
src = src.replace(old_err, new_err, 1)
with open(opengl_pl_path, "w", encoding="utf-8", newline="\n") as f:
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
