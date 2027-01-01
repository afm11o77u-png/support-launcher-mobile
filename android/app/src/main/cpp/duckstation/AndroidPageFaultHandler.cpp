#include "util/page_fault_handler.h"

#include "core/cpu_code_cache.h"
#include "core/settings.h"

#include "common/error.h"

#include <atomic>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <mutex>
#include <signal.h>
#include <sys/prctl.h>
#include <ucontext.h>
#include <unistd.h>

namespace AndroidDuckLog {
void WriteCrashReportSignalSafe(const char* text, size_t len);
} // namespace AndroidDuckLog

namespace PageFaultHandler {

static std::recursive_mutex s_exception_handler_mutex;
static bool s_in_exception_handler = false;
static std::atomic<bool> s_installed{false};
static std::atomic<bool> s_handling_crash{false};
static std::atomic<uintptr_t> s_last_fault_addr{0};
static std::atomic<uintptr_t> s_last_fault_pc{0};
static std::atomic<uint32_t> s_unhandled_count{0};

static struct sigaction s_old_sigsegv {};
static struct sigaction s_old_sigbus {};

static uintptr_t ExtractPC(const void* ctx)
{
  if (!ctx)
    return 0;
  const ucontext_t* uc = static_cast<const ucontext_t*>(ctx);
#if defined(CPU_ARCH_ARM64) || defined(__aarch64__)
  return static_cast<uintptr_t>(uc->uc_mcontext.pc);
#elif defined(CPU_ARCH_ARM32) || defined(__arm__)
  return static_cast<uintptr_t>(uc->uc_mcontext.arm_pc);
#elif defined(CPU_ARCH_X64) || defined(__x86_64__)
  return static_cast<uintptr_t>(uc->uc_mcontext.gregs[REG_RIP]);
#else
  (void)uc;
  return 0;
#endif
}

static bool IsStoreInstruction(const void* ptr)
{
  if (!ptr)
    return false;
#if defined(CPU_ARCH_ARM64) || defined(__aarch64__)
  u32 bits = 0;
  std::memcpy(&bits, ptr, sizeof(bits));
  if ((bits & 0x0a000000) != 0x08000000)
    return false;
  if ((bits & 0x3a000000) == 0x28000000)
    return (bits & (1 << 22)) == 0;
  switch (bits & 0xC4C00000)
  {
    case 0x00000000:
    case 0x40000000:
    case 0x80000000:
    case 0xC0000000:
    case 0x04000000:
    case 0x44000000:
    case 0x84000000:
    case 0xC4000000:
    case 0x04800000:
      return true;
    default:
      return false;
  }
#else
  return false;
#endif
}

static void RestoreDefaultAndRaise(int sig)
{
  struct sigaction dfl {};
  dfl.sa_handler = SIG_DFL;
  sigemptyset(&dfl.sa_mask);
  sigaction(sig, &dfl, nullptr);
  raise(sig);
}

static void SignalHandler(int sig, siginfo_t* info, void* ctx)
{
  void* const fault_address = info ? info->si_addr : nullptr;
  const uintptr_t fault_addr_u = reinterpret_cast<uintptr_t>(fault_address);
  const uintptr_t pc_u = ExtractPC(ctx);
  void* const exception_pc = reinterpret_cast<void*>(pc_u);

  // Always let DuckStation's PageFaultHandler inspect the fault first:
  // even in CachedInterpreter with fastmem Disabled, DuckStation write-protects
  // RAM code pages (mprotect PROT_READ) and relies on SIGSEGV/SEGV_ACCERR to
  // invalidate self-modifying / overwritten code blocks and continue execution.
  if (!s_handling_crash.load(std::memory_order_acquire))
  {
    const bool is_write = IsStoreInstruction(exception_pc);
    HandlerResult result = HandlerResult::ExecuteNextHandler;
    {
      std::unique_lock<std::recursive_mutex> lock(s_exception_handler_mutex);
      if (!s_in_exception_handler)
      {
        s_in_exception_handler = true;
        result = HandlePageFault(exception_pc, fault_address, is_write);
        s_in_exception_handler = false;
      }
    }
    if (result == HandlerResult::ContinueExecution)
      return;
  }

  // Prevent recursive faults or infinite retry loops on the same faulting address/PC.
  const uint32_t prev_count = s_unhandled_count.fetch_add(1, std::memory_order_acq_rel);
  const uintptr_t prev_addr = s_last_fault_addr.exchange(fault_addr_u, std::memory_order_acq_rel);
  const uintptr_t prev_pc = s_last_fault_pc.exchange(pc_u, std::memory_order_acq_rel);

  if (s_handling_crash.exchange(true, std::memory_order_acq_rel) ||
      (prev_count >= 1 && prev_addr == fault_addr_u && prev_pc == pc_u) ||
      prev_count >= 2)
  {
    RestoreDefaultAndRaise(sig);
    return;
  }

  char thread_name[32] = "unknown";
  prctl(PR_GET_NAME, thread_name, 0, 0, 0);
  thread_name[sizeof(thread_name) - 1] = '\0';

  Dl_info dli{};
  const char* so_name = "(unknown)";
  uintptr_t so_offset = 0;
  const char* sym_name = "(unknown)";
  if (exception_pc && dladdr(exception_pc, &dli) != 0)
  {
    if (dli.dli_fname && dli.dli_fname[0] != '\0')
      so_name = dli.dli_fname;
    if (dli.dli_fbase)
      so_offset = pc_u - reinterpret_cast<uintptr_t>(dli.dli_fbase);
    if (dli.dli_sname && dli.dli_sname[0] != '\0')
      sym_name = dli.dli_sname;
  }

  const char* sig_name = (sig == SIGSEGV) ? "SIGSEGV" : ((sig == SIGBUS) ? "SIGBUS" : "SIGNAL");
  const int si_code = info ? info->si_code : 0;

  char report[1024];
  const int n = std::snprintf(
    report, sizeof(report),
    "[NativeCrash] signal=%s(%d) si_code=%d fault_addr=0x%llx pc=0x%llx "
    "so=%s offset=0x%llx sym=%s thread=%s cpuMode=%s fastmem=%s\n",
    sig_name, sig, si_code,
    static_cast<unsigned long long>(fault_addr_u),
    static_cast<unsigned long long>(pc_u),
    so_name,
    static_cast<unsigned long long>(so_offset),
    sym_name,
    thread_name,
    Settings::GetCPUExecutionModeName(g_settings.cpu_execution_mode),
    Settings::GetCPUFastmemModeName(g_settings.cpu_fastmem_mode));

  if (n > 0)
  {
    const size_t len = (static_cast<size_t>(n) < sizeof(report)) ? static_cast<size_t>(n) : (sizeof(report) - 1);
    AndroidDuckLog::WriteCrashReportSignalSafe(report, len);
  }

  const struct sigaction& old_act = (sig == SIGBUS) ? s_old_sigbus : s_old_sigsegv;
  sigaction(sig, &old_act, nullptr);
  s_handling_crash.store(false, std::memory_order_release);

  if ((old_act.sa_flags & SA_SIGINFO) && old_act.sa_sigaction != nullptr &&
      reinterpret_cast<const void*>(old_act.sa_sigaction) != reinterpret_cast<const void*>(&SignalHandler))
  {
    old_act.sa_sigaction(sig, info, ctx);
    return;
  }

  if (old_act.sa_handler != SIG_DFL && old_act.sa_handler != SIG_IGN && old_act.sa_handler != nullptr &&
      reinterpret_cast<const void*>(old_act.sa_handler) != reinterpret_cast<const void*>(&SignalHandler))
  {
    old_act.sa_handler(sig);
    return;
  }

  RestoreDefaultAndRaise(sig);
}

bool Install(Error* error)
{
  if (s_installed.exchange(true, std::memory_order_acq_rel))
    return true;

  struct sigaction sa {};
  sigemptyset(&sa.sa_mask);
  sa.sa_flags = SA_SIGINFO | SA_ONSTACK | SA_NODEFER;
  sa.sa_sigaction = SignalHandler;

  if (sigaction(SIGSEGV, &sa, &s_old_sigsegv) != 0)
  {
    s_installed.store(false, std::memory_order_release);
    Error::SetErrno(error, "sigaction() for SIGSEGV failed: ", errno);
    return false;
  }

#if defined(__APPLE__) || defined(__aarch64__) || defined(CPU_ARCH_ARM64)
  if (sigaction(SIGBUS, &sa, &s_old_sigbus) != 0)
  {
    s_installed.store(false, std::memory_order_release);
    Error::SetErrno(error, "sigaction() for SIGBUS failed: ", errno);
    return false;
  }
#endif

  return true;
}

} // namespace PageFaultHandler
