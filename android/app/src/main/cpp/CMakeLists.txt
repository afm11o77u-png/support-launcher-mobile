cmake_minimum_required(VERSION 3.22.1)
project(mesen2_android LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

get_filename_component(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.." ABSOLUTE)
set(MESEN2_DIR "${REPO_ROOT}/third_party/mesen2")

if(NOT EXISTS "${MESEN2_DIR}/Core/Shared/Emulator.cpp")
    message(FATAL_ERROR "Mesen2 source not found at ${MESEN2_DIR}. Run scripts/fetch-mesen2.sh first.")
endif()

file(GLOB_RECURSE MESEN2_CORE_SRC CONFIGURE_DEPENDS
    "${MESEN2_DIR}/Core/*.cpp"
)
file(GLOB_RECURSE MESEN2_UTIL_CPP CONFIGURE_DEPENDS
    "${MESEN2_DIR}/Utilities/*.cpp"
)
file(GLOB_RECURSE MESEN2_UTIL_C CONFIGURE_DEPENDS
    "${MESEN2_DIR}/Utilities/*.c"
)
file(GLOB_RECURSE MESEN2_SEVENZIP_SRC CONFIGURE_DEPENDS
    "${MESEN2_DIR}/SevenZip/*.c"
)
file(GLOB_RECURSE MESEN2_LUA_SRC CONFIGURE_DEPENDS
    "${MESEN2_DIR}/Lua/*.c"
)

add_library(mesen2_android SHARED
    mesen2_jni.cpp
    AndroidRenderingDevice.cpp
    AndroidAudioDevice.cpp
    AndroidKeyManager.cpp
    ${MESEN2_CORE_SRC}
    ${MESEN2_UTIL_CPP}
    ${MESEN2_UTIL_C}
    ${MESEN2_SEVENZIP_SRC}
    ${MESEN2_LUA_SRC}
)

target_include_directories(mesen2_android PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${MESEN2_DIR}"
    "${MESEN2_DIR}/Core"
    "${MESEN2_DIR}/Utilities"
)

target_compile_definitions(mesen2_android PRIVATE
    __ANDROID__
)

target_compile_options(mesen2_android PRIVATE
    $<$<COMPILE_LANGUAGE:CXX>:-Wno-switch -Wno-unused-value -Wno-missing-braces>
    $<$<CONFIG:Release>:-O3>
)

find_library(ANDROID_LIB android)
find_library(AAUDIO_LIB aaudio)
find_library(LOG_LIB log)
find_library(Z_LIB z)

target_link_libraries(mesen2_android PRIVATE
    ${ANDROID_LIB}
    ${AAUDIO_LIB}
    ${LOG_LIB}
    ${Z_LIB}
)

include(duckstation_build.cmake)
