# DuckStation (GPL-3.0, commit aa955b8ae28314ae061613f0ddf13183a98aca03) Android NDK build

get_filename_component(DS_REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.." ABSOLUTE)
set(DS_DIR "${DS_REPO_ROOT}/third_party/duckstation")
set(ZSTD_DIR "${DS_REPO_ROOT}/third_party/zstd")

if(NOT EXISTS "${DS_DIR}/src/core/system.cpp")
    message(FATAL_ERROR "DuckStation source not found at ${DS_DIR}. Run scripts/fetch-duckstation.sh first.")
endif()
if(NOT EXISTS "${ZSTD_DIR}/lib/zstd.h")
    message(FATAL_ERROR "zstd source not found at ${ZSTD_DIR}. Run scripts/fetch-duckstation.sh first.")
endif()

file(GLOB DS_COMMON_SRC CONFIGURE_DEPENDS "${DS_DIR}/src/common/*.cpp")
list(REMOVE_ITEM DS_COMMON_SRC
    "${DS_DIR}/src/common/crash_handler.cpp"
    "${DS_DIR}/src/common/log.cpp"
)
list(APPEND DS_COMMON_SRC "${DS_DIR}/src/common/thirdparty/SmallVector.cpp")

set(DS_UTIL_SRC
    "${DS_DIR}/src/util/audio_stream.cpp"
    "${DS_DIR}/src/util/cd_image.cpp"
    "${DS_DIR}/src/util/cd_image_bin.cpp"
    "${DS_DIR}/src/util/cd_image_cue.cpp"
    "${DS_DIR}/src/util/cd_image_chd.cpp"
    "${DS_DIR}/src/util/cd_image_device.cpp"
    "${DS_DIR}/src/util/cd_image_ecm.cpp"
    "${DS_DIR}/src/util/cd_image_hasher.cpp"
    "${DS_DIR}/src/util/cd_image_m3u.cpp"
    "${DS_DIR}/src/util/cd_image_memory.cpp"
    "${DS_DIR}/src/util/cd_image_mds.cpp"
    "${DS_DIR}/src/util/cd_image_pbp.cpp"
    "${DS_DIR}/src/util/cd_image_ppf.cpp"
    "${DS_DIR}/src/util/cd_subchannel_replacement.cpp"
    "${DS_DIR}/src/util/compress_helpers.cpp"
    "${DS_DIR}/src/util/cue_parser.cpp"
    "${DS_DIR}/src/util/gpu_device.cpp"
    "${DS_DIR}/src/util/gpu_shader_cache.cpp"
    "${DS_DIR}/src/util/gpu_texture.cpp"
    "${DS_DIR}/src/util/host.cpp"
    "${DS_DIR}/src/util/ini_settings_interface.cpp"
    "${DS_DIR}/src/util/input_manager.cpp"
    "${DS_DIR}/src/util/input_source.cpp"
    "${DS_DIR}/src/util/iso_reader.cpp"
    "${DS_DIR}/src/util/opengl_context.cpp"
    "${DS_DIR}/src/util/opengl_context_egl.cpp"
    "${DS_DIR}/src/util/opengl_device.cpp"
    "${DS_DIR}/src/util/opengl_pipeline.cpp"
    "${DS_DIR}/src/util/opengl_stream_buffer.cpp"
    "${DS_DIR}/src/util/opengl_texture.cpp"
    "${DS_DIR}/src/util/shadergen.cpp"
    "${DS_DIR}/src/util/shiftjis.cpp"
    "${DS_DIR}/src/util/state_wrapper.cpp"
    "${DS_DIR}/src/util/wav_writer.cpp"
    "${DS_DIR}/src/util/window_info.cpp"
)

file(GLOB DS_CORE_SRC CONFIGURE_DEPENDS "${DS_DIR}/src/core/*.cpp")
list(REMOVE_ITEM DS_CORE_SRC
    "${DS_DIR}/src/core/cpu_recompiler_code_generator_x64.cpp"
    "${DS_DIR}/src/core/cpu_recompiler_code_generator_aarch32.cpp"
    "${DS_DIR}/src/core/cpu_newrec_compiler_x64.cpp"
    "${DS_DIR}/src/core/cpu_newrec_compiler_aarch32.cpp"
    "${DS_DIR}/src/core/cpu_newrec_compiler_riscv64.cpp"
    "${DS_DIR}/src/core/gpu_sw_rasterizer_avx2.cpp"
    "${DS_DIR}/src/core/fullscreen_ui.cpp"
    "${DS_DIR}/src/core/imgui_overlays.cpp"
    "${DS_DIR}/src/core/achievements.cpp"
    "${DS_DIR}/src/core/pine_server.cpp"
    "${DS_DIR}/src/core/gdb_server.cpp"
)

set_source_files_properties("${DS_DIR}/src/core/settings.cpp" PROPERTIES
    COMPILE_OPTIONS "-include;${CMAKE_CURRENT_SOURCE_DIR}/duckstation/settings_android_fix.h"
)

set_source_files_properties("${DS_DIR}/src/common/file_system.cpp" PROPERTIES
    SKIP_PRECOMPILE_HEADERS ON
    COMPILE_OPTIONS "-U__ANDROID__;-include;${DS_DIR}/src/common/types.h"
)

set_source_files_properties("${DS_DIR}/src/common/memmap.cpp" PROPERTIES
    SKIP_PRECOMPILE_HEADERS ON
    COMPILE_OPTIONS "-U__ANDROID__;-include;${DS_DIR}/src/common/types.h;-include;${CMAKE_CURRENT_SOURCE_DIR}/duckstation/memmap_android_fix.h"
)

file(GLOB DS_RYML_SRC CONFIGURE_DEPENDS
    "${DS_DIR}/dep/rapidyaml/src/*.cpp"
    "${DS_DIR}/dep/rapidyaml/src/c4/*.cpp"
    "${DS_DIR}/dep/rapidyaml/src/c4/yml/*.cpp"
)
file(GLOB DS_VIXL_SRC CONFIGURE_DEPENDS "${DS_DIR}/dep/vixl/src/*.cc" "${DS_DIR}/dep/vixl/src/aarch64/*.cc")
file(GLOB DS_CHDR_SRC CONFIGURE_DEPENDS "${DS_DIR}/dep/libchdr/src/*.c")
file(GLOB DS_KISSFFT_SRC CONFIGURE_DEPENDS "${DS_DIR}/dep/kissfft/src/*.cpp")
set(DS_IMGUI_SRC
    "${DS_DIR}/dep/imgui/src/imgui.cpp"
    "${DS_DIR}/dep/imgui/src/imgui_draw.cpp"
    "${DS_DIR}/dep/imgui/src/imgui_tables.cpp"
    "${DS_DIR}/dep/imgui/src/imgui_widgets.cpp"
    "${DS_DIR}/dep/imgui/src/imgui_stdlib.cpp"
)
file(GLOB DS_ZSTD_SRC CONFIGURE_DEPENDS
    "${ZSTD_DIR}/lib/common/*.c"
    "${ZSTD_DIR}/lib/decompress/*.c"
    "${ZSTD_DIR}/lib/compress/*.c"
)

set(DS_DEP_SRC
    "${DS_DIR}/dep/fmt/src/format.cc"
    "${DS_DIR}/dep/fmt/src/os.cc"
    "${DS_DIR}/dep/xxhash/src/xxhash.c"
    "${DS_DIR}/dep/glad/src/gl.c"
    "${DS_DIR}/dep/glad/src/egl.c"
    "${DS_DIR}/dep/lzma/src/Alloc.c"
    "${DS_DIR}/dep/lzma/src/Bra86.c"
    "${DS_DIR}/dep/lzma/src/BraIA64.c"
    "${DS_DIR}/dep/lzma/src/CpuArch.c"
    "${DS_DIR}/dep/lzma/src/Delta.c"
    "${DS_DIR}/dep/lzma/src/LzFind.c"
    "${DS_DIR}/dep/lzma/src/Lzma86Dec.c"
    "${DS_DIR}/dep/lzma/src/Lzma86Enc.c"
    "${DS_DIR}/dep/lzma/src/LzmaDec.c"
    "${DS_DIR}/dep/lzma/src/LzmaEnc.c"
    "${DS_DIR}/dep/lzma/src/LzmaLib.c"
    "${DS_DIR}/dep/lzma/src/Sort.c"
    "${DS_DIR}/dep/minizip/src/ioapi.c"
    "${DS_DIR}/dep/minizip/src/mztools.c"
    "${DS_DIR}/dep/minizip/src/unzip.c"
    "${DS_DIR}/dep/minizip/src/zip.c"
    ${DS_CHDR_SRC}
    ${DS_RYML_SRC}
    ${DS_KISSFFT_SRC}
    ${DS_IMGUI_SRC}
    ${DS_VIXL_SRC}
    ${DS_ZSTD_SRC}
)

add_library(duckstation_android SHARED
    duckstation/duckstation_jni.cpp
    duckstation/duckstation_host.cpp
    duckstation/duckstation_stubs.cpp
    duckstation/AndroidPageFaultHandler.cpp
    duckstation/AndroidSoftwareGPUDevice.cpp
    duckstation/opengl_context_egl_android.cpp
    duckstation/AndroidAudioStream.cpp
    ${DS_COMMON_SRC}
    ${DS_UTIL_SRC}
    ${DS_CORE_SRC}
    ${DS_DEP_SRC}
)

set_target_properties(duckstation_android PROPERTIES
    CXX_STANDARD 20
    CXX_STANDARD_REQUIRED ON
    CXX_EXTENSIONS OFF
)

target_include_directories(duckstation_android PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/duckstation/stubs"
    "${CMAKE_CURRENT_SOURCE_DIR}/duckstation"
    "${DS_DIR}/src"
    "${DS_DIR}/dep/fmt/include"
    "${DS_DIR}/dep/fast_float/include"
    "${DS_DIR}/dep/simpleini/include"
    "${DS_DIR}/dep/xxhash/include"
    "${DS_DIR}/dep/lzma/include"
    "${DS_DIR}/dep/libchdr/include"
    "${DS_DIR}/dep/minizip/include"
    "${DS_DIR}/dep/rapidyaml/include"
    "${DS_DIR}/dep/rcheevos/include"
    "${DS_DIR}/dep/imgui/include"
    "${DS_DIR}/dep/kissfft/include"
    "${DS_DIR}/dep/vixl/include"
    "${DS_DIR}/dep/vixl/include/vixl"
    "${DS_DIR}/dep/vixl/include/vixl/aarch64"
    "${DS_DIR}/dep/vulkan/include"
    "${DS_DIR}/dep/glad/include"
    "${ZSTD_DIR}/lib"
)

target_compile_definitions(duckstation_android PRIVATE
    __ANDROID__
    ENABLE_OPENGL=1
    CPU_ARCH_ARM64=1
    CPU_ARCH_NEON=1
    ENABLE_RECOMPILER=1
    ENABLE_NEWREC=1
    ENABLE_MMAP_FASTMEM=1
    VIXL_CODE_BUFFER_MALLOC=1
    VIXL_INCLUDE_TARGET_A64=1
    FMT_EXCEPTIONS=0
    _7ZIP_ST=1
    HAVE_ZLIB=1
    ZSTD_DISABLE_ASM=1
)

target_compile_options(duckstation_android PRIVATE
    $<$<COMPILE_LANGUAGE:CXX>:-fno-exceptions -fno-rtti -Wno-switch -Wno-unused-value -Wno-missing-braces -Wno-invalid-offsetof -Wno-deprecated-declarations>
    $<$<COMPILE_LANGUAGE:C>:-Wno-switch -Wno-unused-value>
    $<$<CONFIG:Release>:-O3>
)

target_precompile_headers(duckstation_android PRIVATE
    $<$<COMPILE_LANGUAGE:CXX>:${DS_DIR}/src/util/pch.h>
)

target_link_libraries(duckstation_android PRIVATE
    ${ANDROID_LIB}
    ${AAUDIO_LIB}
    ${LOG_LIB}
    ${Z_LIB}
    dl
)
