#pragma once
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
  ZSTD_error_no_error = 0,
  ZSTD_error_GENERIC = 1
} ZSTD_ErrorCode;

static inline const char* ZSTD_getErrorString(ZSTD_ErrorCode code) {
  (void)code;
  return "ZSTD disabled in Android Stage 1 build";
}

#ifdef __cplusplus
}
#endif
