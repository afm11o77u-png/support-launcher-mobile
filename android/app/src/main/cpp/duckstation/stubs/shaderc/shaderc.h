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
  shaderc_env_version_vulkan_1_0 = 1 << 22,
  shaderc_env_version_vulkan_1_1 = (1 << 22) | (1 << 12),
} shaderc_env_version;

typedef enum {
  shaderc_compilation_status_success = 0,
  shaderc_compilation_status_invalid_stage = 1,
  shaderc_compilation_status_compilation_error = 2,
  shaderc_compilation_status_internal_error = 3,
} shaderc_compilation_status;

static inline shaderc_compiler_t shaderc_compiler_initialize(void) { return NULL; }
static inline void shaderc_compiler_release(shaderc_compiler_t c) { (void)c; }
static inline shaderc_compile_options_t shaderc_compile_options_initialize(void) { return NULL; }
static inline void shaderc_compile_options_release(shaderc_compile_options_t o) { (void)o; }
static inline void shaderc_compile_options_set_source_language(shaderc_compile_options_t o, shaderc_source_language l) { (void)o; (void)l; }
static inline void shaderc_compile_options_set_generate_debug_info(shaderc_compile_options_t o, int d, int n) { (void)o; (void)d; (void)n; }
static inline void shaderc_compile_options_set_optimization_level(shaderc_compile_options_t o, shaderc_optimization_level l) { (void)o; (void)l; }
static inline void shaderc_compile_options_set_target_env(shaderc_compile_options_t o, shaderc_target_env e, uint32_t v) { (void)o; (void)e; (void)v; }
static inline const char* shaderc_compilation_status_to_string(shaderc_compilation_status s) { (void)s; return ""; }
static inline shaderc_compilation_result_t shaderc_compile_into_spv(
    const shaderc_compiler_t c, const char* s, size_t l, shaderc_shader_kind k,
    const char* f, const char* e, const shaderc_compile_options_t o) {
  (void)c; (void)s; (void)l; (void)k; (void)f; (void)e; (void)o;
  return NULL;
}
static inline void shaderc_result_release(shaderc_compilation_result_t r) { (void)r; }
static inline size_t shaderc_result_get_length(const shaderc_compilation_result_t r) { (void)r; return 0; }
static inline size_t shaderc_result_get_num_warnings(const shaderc_compilation_result_t r) { (void)r; return 0; }
static inline const char* shaderc_result_get_bytes(const shaderc_compilation_result_t r) { (void)r; return NULL; }
static inline shaderc_compilation_status shaderc_result_get_compilation_status(const shaderc_compilation_result_t r) { (void)r; return shaderc_compilation_status_success; }
static inline const char* shaderc_result_get_error_message(const shaderc_compilation_result_t r) { (void)r; return ""; }

#ifdef __cplusplus
}
#endif
