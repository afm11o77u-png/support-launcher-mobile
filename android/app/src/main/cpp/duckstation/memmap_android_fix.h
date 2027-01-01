#pragma once

#include <fcntl.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifndef MFD_CLOEXEC
#define MFD_CLOEXEC 0x0001U
#endif

// Android NDK API 26 libc does not expose memfd_create/shm_open/shm_unlink.
static inline int memfd_create(const char* name, unsigned int flags)
{
  return static_cast<int>(syscall(__NR_memfd_create, name ? name : "", flags));
}

static inline int shm_open(const char* name, int oflag, mode_t mode)
{
  (void)oflag;
  (void)mode;
  return memfd_create(name ? name : "duckstation_shm", MFD_CLOEXEC);
}

static inline int shm_unlink(const char* name)
{
  (void)name;
  return 0;
}
