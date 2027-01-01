#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef uint32_t SpvId;
typedef struct spvc_context_s* spvc_context;
typedef struct spvc_parsed_ir_s* spvc_parsed_ir;
typedef struct spvc_compiler_s* spvc_compiler;
typedef struct spvc_compiler_options_s* spvc_compiler_options;
typedef struct spvc_resources_s* spvc_resources;
typedef uint8_t spvc_bool;

typedef enum spvc_result {
  SPVC_SUCCESS = 0,
  SPVC_ERROR_INVALID_SPIRV = -1,
} spvc_result;

typedef enum spvc_backend {
  SPVC_BACKEND_NONE = 0,
  SPVC_BACKEND_GLSL = 1,
  SPVC_BACKEND_HLSL = 2,
  SPVC_BACKEND_MSL = 3,
} spvc_backend;

typedef enum spvc_capture_mode {
  SPVC_CAPTURE_MODE_COPY = 0,
  SPVC_CAPTURE_MODE_TAKE_OWNERSHIP = 1,
} spvc_capture_mode;

typedef enum spvc_compiler_option {
  SPVC_COMPILER_OPTION_UNKNOWN = 0,
  SPVC_COMPILER_OPTION_GLSL_VERSION = 1,
  SPVC_COMPILER_OPTION_GLSL_ES = 2,
  SPVC_COMPILER_OPTION_GLSL_ENABLE_420PACK_EXTENSION = 3,
  SPVC_COMPILER_OPTION_HLSL_SHADER_MODEL = 4,
  SPVC_COMPILER_OPTION_HLSL_SUPPORT_NONZERO_BASE_VERTEX_BASE_INSTANCE = 5,
  SPVC_COMPILER_OPTION_MSL_VERSION = 6,
  SPVC_COMPILER_OPTION_MSL_PAD_FRAGMENT_OUTPUT_COMPONENTS = 7,
  SPVC_COMPILER_OPTION_MSL_FRAMEBUFFER_FETCH_SUBPASS = 8,
} spvc_compiler_option;

typedef enum spvc_resource_type {
  SPVC_RESOURCE_TYPE_UNKNOWN = 0,
  SPVC_RESOURCE_TYPE_UNIFORM_BUFFER = 1,
  SPVC_RESOURCE_TYPE_SAMPLED_IMAGE = 2,
} spvc_resource_type;

typedef enum SpvExecutionModel {
  SpvExecutionModelVertex = 0,
  SpvExecutionModelFragment = 4,
  SpvExecutionModelGLCompute = 5,
} SpvExecutionModel;

typedef struct spvc_reflected_resource {
  SpvId id;
  SpvId base_type_id;
  SpvId type_id;
  const char* name;
} spvc_reflected_resource;

typedef struct spvc_hlsl_resource_binding {
  SpvExecutionModel stage;
  uint32_t desc_set;
  uint32_t binding;
  uint32_t cbv_reg;
  uint32_t srv_reg;
  uint32_t uav_reg;
  uint32_t sampler_reg;
} spvc_hlsl_resource_binding;

typedef struct spvc_msl_resource_binding {
  SpvExecutionModel stage;
  uint32_t desc_set;
  uint32_t binding;
  uint32_t msl_buffer;
  uint32_t msl_texture;
  uint32_t msl_sampler;
} spvc_msl_resource_binding;

typedef void (*spvc_error_callback)(void* userdata, const char* error);

#define SPVC_C_API_VERSION_MAJOR 0
#define SPVC_C_API_VERSION_MINOR 60
#define SPVC_C_API_VERSION_PATCH 0
#define SPVC_MAKE_MSL_VERSION(major, minor, patch) (((major) * 10000) + ((minor) * 100) + (patch))

static inline spvc_result spvc_context_create(spvc_context* c) { (void)c; return SPVC_ERROR_INVALID_SPIRV; }
static inline void spvc_context_destroy(spvc_context c) { (void)c; }
static inline void spvc_context_set_error_callback(spvc_context c, spvc_error_callback cb, void* u) { (void)c; (void)cb; (void)u; }
static inline spvc_result spvc_context_parse_spirv(spvc_context c, const SpvId* s, size_t w, spvc_parsed_ir* p) { (void)c; (void)s; (void)w; (void)p; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_context_create_compiler(spvc_context c, spvc_backend b, spvc_parsed_ir p, spvc_capture_mode m, spvc_compiler* out) { (void)c; (void)b; (void)p; (void)m; (void)out; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_compiler_create_compiler_options(spvc_compiler c, spvc_compiler_options* o) { (void)c; (void)o; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_compiler_create_shader_resources(spvc_compiler c, spvc_resources* r) { (void)c; (void)r; return SPVC_ERROR_INVALID_SPIRV; }
static inline SpvExecutionModel spvc_compiler_get_execution_model(spvc_compiler c) { (void)c; return SpvExecutionModelVertex; }
static inline spvc_result spvc_compiler_options_set_bool(spvc_compiler_options o, spvc_compiler_option opt, spvc_bool v) { (void)o; (void)opt; (void)v; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_compiler_options_set_uint(spvc_compiler_options o, spvc_compiler_option opt, unsigned v) { (void)o; (void)opt; (void)v; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_compiler_install_compiler_options(spvc_compiler c, spvc_compiler_options o) { (void)c; (void)o; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_compiler_require_extension(spvc_compiler c, const char* ext) { (void)c; (void)ext; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_compiler_compile(spvc_compiler c, const char** src) { (void)c; (void)src; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_resources_get_resource_list_for_type(spvc_resources r, spvc_resource_type t, const spvc_reflected_resource** list, size_t* count) { (void)r; (void)t; (void)list; (void)count; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_compiler_hlsl_add_resource_binding(spvc_compiler c, const spvc_hlsl_resource_binding* b) { (void)c; (void)b; return SPVC_ERROR_INVALID_SPIRV; }
static inline spvc_result spvc_compiler_msl_add_resource_binding(spvc_compiler c, const spvc_msl_resource_binding* b) { (void)c; (void)b; return SPVC_ERROR_INVALID_SPIRV; }

#ifdef __cplusplus
}
#endif
