#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct shaderc_compiler* shaderc_compiler_t;
typedef struct shaderc_compile_options* shaderc_compile_options_t;
typedef struct shaderc_compilation_result* shaderc_compilation_result_t;

typedef enum {
  shaderc_glsl_vertex_shader = 0,
  shaderc_glsl_fragment_shader = 1,
  shaderc_glsl_compute_shader = 2,
  shaderc_glsl_geometry_shader = 3,
} shaderc_shader_kind;

typedef enum {
  shaderc_source_language_glsl = 0,
  shaderc_source_language_hlsl = 1,
} shaderc_source_language;

typedef enum {
  shaderc_optimization_level_zero = 0,
  shaderc_optimization_level_size = 1,
  shaderc_optimization_level_performance = 2,
} shaderc_optimization_level;

typedef enum {
  shaderc_target_env_vulkan = 0,
  shaderc_target_env_opengl = 1,
} shaderc_target_env;

typedef enum {
  shaderc_env_version_vulkan_1_0 = 1,
  shaderc_env_version_vulkan_1_1 = 2,
  shaderc_env_version_opengl_4_5 = 3,
} shaderc_env_version;

typedef enum {
  shaderc_compilation_status_success = 0,
  shaderc_compilation_status_internal_error = 4,
} shaderc_compilation_status;

shaderc_compiler_t shaderc_compiler_initialize(void);
void shaderc_compiler_release(shaderc_compiler_t);
shaderc_compile_options_t shaderc_compile_options_initialize(void);
void shaderc_compile_options_release(shaderc_compile_options_t);
void shaderc_compile_options_set_source_language(shaderc_compile_options_t, shaderc_source_language);
void shaderc_compile_options_set_generate_debug_info(shaderc_compile_options_t, bool, bool);
void shaderc_compile_options_set_optimization_level(shaderc_compile_options_t, shaderc_optimization_level);
void shaderc_compile_options_set_target_env(shaderc_compile_options_t, shaderc_target_env, uint32_t);
const char* shaderc_compilation_status_to_string(shaderc_compilation_status);
shaderc_compilation_result_t shaderc_compile_into_spv(
    const shaderc_compiler_t, const char*, size_t, shaderc_shader_kind, const char*, const char*, const shaderc_compile_options_t);
void shaderc_result_release(shaderc_compilation_result_t);
size_t shaderc_result_get_length(const shaderc_compilation_result_t);
size_t shaderc_result_get_num_warnings(const shaderc_compilation_result_t);
const char* shaderc_result_get_bytes(const shaderc_compilation_result_t);
shaderc_compilation_status shaderc_result_get_compilation_status(const shaderc_compilation_result_t);
const char* shaderc_result_get_error_message(const shaderc_compilation_result_t);

#ifdef __cplusplus
}
#endif
