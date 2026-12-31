#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

struct backtrace_state;
typedef void (*backtrace_error_callback)(void* data, const char* msg, int errnum);
typedef int (*backtrace_full_callback)(void* data, uintptr_t pc, const char* filename, int lineno, const char* function);

static inline struct backtrace_state* backtrace_create_state(
    const char* filename, int threaded, backtrace_error_callback error_callback, void* data) {
  (void)filename; (void)threaded; (void)error_callback; (void)data;
  return NULL;
}

static inline int backtrace_full(
    struct backtrace_state* state, int skip, backtrace_full_callback callback,
    backtrace_error_callback error_callback, void* data) {
  (void)state; (void)skip; (void)callback; (void)error_callback; (void)data;
  return -1;
}

#ifdef __cplusplus
}
#endif
