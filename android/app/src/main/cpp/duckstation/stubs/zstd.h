#pragma once
#include <stddef.h>
#include "zstd_errors.h"

#ifdef __cplusplus
extern "C" {
#endif

#define ZSTD_CONTENTSIZE_UNKNOWN (0ULL - 1)
#define ZSTD_CONTENTSIZE_ERROR   (0ULL - 2)

static inline unsigned ZSTD_isError(size_t code) {
  return code == (size_t)-1;
}

static inline ZSTD_ErrorCode ZSTD_getErrorCode(size_t functionResult) {
  (void)functionResult;
  return ZSTD_error_GENERIC;
}

static inline unsigned long long ZSTD_getFrameContentSize(const void* src, size_t srcSize) {
  (void)src;
  (void)srcSize;
  return ZSTD_CONTENTSIZE_ERROR;
}

static inline size_t ZSTD_compressBound(size_t srcSize) {
  return srcSize + (srcSize >> 8) + 128;
}

static inline size_t ZSTD_compress(void* dst, size_t dstCapacity, const void* src, size_t srcSize, int compressionLevel) {
  (void)dst; (void)dstCapacity; (void)src; (void)srcSize; (void)compressionLevel;
  return (size_t)-1;
}

static inline size_t ZSTD_decompress(void* dst, size_t dstCapacity, const void* src, size_t compressedSize) {
  (void)dst; (void)dstCapacity; (void)src; (void)compressedSize;
  return (size_t)-1;
}

#ifdef __cplusplus
}
#endif
