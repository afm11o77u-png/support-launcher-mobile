#pragma once

// Workaround for upstream DuckStation aa955b8 settings.cpp:450 referencing
// removed AudioExpansionMode/audio_expansion_mode inside #ifdef __ANDROID__.
namespace {
enum class AudioExpansionMode { Disabled };
[[maybe_unused]] AudioExpansionMode audio_expansion_mode = AudioExpansionMode::Disabled;
} // namespace
