#pragma once

#include <zlib.h>

// Android NDK API 26 zlib.h does not declare uncompress2().
static inline int uncompress2(Bytef* dest, uLongf* destLen, const Bytef* source, uLong* sourceLen)
{
  return uncompress(dest, destLen, source, *sourceLen);
}
