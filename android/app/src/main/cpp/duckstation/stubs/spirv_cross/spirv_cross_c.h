#pragma once
#include <stddef.h>
#include <stdint.h>

#define SPVC_C_API_VERSION_MAJOR 0

#ifdef __cplusplus
extern "C" {
#endif

typedef struct spvc_context_s* spvc_context;
typedef struct spvc_parsed_ir_s* spvc_parsed_ir;
typedef struct spvc_compiler_s* spvc_compiler;
typedef struct spvc_compiler_options_s* spvc_compiler_options;
typedef struct spvc_resources_s* spvc_resources;
typedef uint32_t SpvId;
typedef int spvc_bool;

typedef enum {
  SPVC_SUCCESS = 0,
  SPVC_ERROR_INVALID_ARGUMENT = -1,
} spvc_result;

typedef enum {
  SPVC_BACKEND_NONE = 0,
  SPVC_BACKEND_GLSL = 1,
  SPVC_BACKEND_HLSL = 2,
  SPVC_BACKEND_MSL = 3,
} spvc_backend;

typedef enum {
  SPVC_CAPTURE_MODE_TAKE_OWNERSHIP = 0,
  SPVC_CAPTURE_MODE_COPY = 1,
} spvc_capture_mode;

typedef enum {
  SPVC_COMPILER_OPTION_GLSL_VERSION = 1,
  SPVC_COMPILER_OPTION_GLSL_ES = 2,
  SPVC_COMPILER_OPTION_GLSL_VULKAN_SEMANTICS = 3,
  SPVC_COMPILER_OPTION_HLSL_SHADER_MODEL = 4,
  SPVC_COMPILER_OPTION_HLSL_POINT_SIZE_COMPAT = 5,
  SPVC_COMPILER_OPTION_MSL_PLATFORM = 6,
  SPVC_COMPILER_OPTION_MSL_VERSION = 7,
  SPVC_COMPILER_OPTION_GLSL_ENABLE_420PACK_EXTENSION = 8,
} spvc_compiler_option;

typedef enum {
  SPVC_RESOURCE_TYPE_UNIFORM_BUFFER = 1,
  SPVC_RESOURCE_TYPE_SAMPLED_IMAGE = 2,
  SPVC_RESOURCE_TYPE_SEPARATE_IMAGE = 3,
  SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS = 4,
  SPVC_RESOURCE_TYPE_STORAGE_IMAGE = 5,
  SPVC_RESOURCE_TYPE_STORAGE_BUFFER = 6,
} spvc_resource_type;

typedef enum {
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
  uint32_t cbv_register_space;
  uint32_t cbv_register_binding;
  uint32_t uav_register_space;
  uint32_t uav_register_binding;
  uint32_t srv_register_space;
  uint32_t srv_register_binding;
  uint32_t sampler_register_space;
  uint32_t sampler_register_binding;
} spvc_hlsl_resource_binding;

typedef struct spvc_msl_resource_binding {
  SpvExecutionModel stage;
  uint32_t desc_set;
  uint32_t binding;
  uint32_t msl_buffer;
  uint32_t msl_texture;
  uint32_t msl_sampler;
} spvc_msl_resource_binding;

typedef void (*spvc_error_callback)(void*, const char*);

spvc_result spvc_context_create(spvc_context*);
void spvc_context_destroy(spvc_context);
void spvc_context_set_error_callback(spvc_context, spvc_error_callback, void*);
spvc_result spvc_context_parse_spirv(spvc_context, const SpvId*, size_t, spvc_parsed_ir*);
spvc_result spvc_context_create_compiler(spvc_context, spvc_backend, spvc_parsed_ir, spvc_capture_mode, spvc_compiler*);
spvc_result spvc_compiler_create_compiler_options(spvc_compiler, spvc_compiler_options*);
spvc_result spvc_compiler_create_shader_resources(spvc_compiler, spvc_resources*);
SpvExecutionModel spvc_compiler_get_execution_model(spvc_compiler);
spvc_result spvc_compiler_options_set_bool(spvc_compiler_options, spvc_compiler_option, spvc_bool);
spvc_result spvc_compiler_options_set_uint(spvc_compiler_options, spvc_compiler_option, unsigned);
spvc_result spvc_compiler_install_compiler_options(spvc_compiler, spvc_compiler_options);
spvc_result spvc_compiler_require_extension(spvc_compiler, const char*);
spvc_result spvc_compiler_compile(spvc_compiler, const char**);
spvc_result spvc_resources_get_resource_list_for_type(spvc_resources, spvc_resource_type, const spvc_reflected_resource**, size_t*);
spvc_result spvc_compiler_hlsl_add_resource_binding(spvc_compiler, const spvc_hlsl_resource_binding*);
spvc_result spvc_compiler_msl_add_resource_binding(spvc_compiler, const spvc_msl_resource_binding*);

#ifdef __cplusplus
}
#endif
