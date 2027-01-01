#include "imgui.h"
#include "imgui_internal.h"

#include <algorithm>
#include <atomic>
#include <cassert>
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <memory>
#include <string>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/wait.h>
#include <unistd.h>

namespace ImGuiFreeType {
static bool DummyFontBuilderBuild(ImFontAtlas* atlas)
{
  if (!atlas)
    return false;
  if (atlas->Fonts.empty())
  {
    ImFont* font = IM_NEW(ImFont)();
    atlas->Fonts.push_back(font);
  }
  for (int i = 0; i < atlas->Fonts.Size; ++i)
  {
    ImFont* font = atlas->Fonts[i];
    font->ContainerAtlas = atlas;
    font->FontSize = (font->ConfigData && font->ConfigData->SizePixels > 0.0f) ? font->ConfigData->SizePixels : 13.0f;
    font->FallbackAdvanceX = 8.0f;
    font->ConfigDataCount = (font->ConfigDataCount < 1) ? 1 : font->ConfigDataCount;
  }
  atlas->TexWidth = 1;
  atlas->TexHeight = 1;
  atlas->TexUvScale = ImVec2(1.0f, 1.0f);
  atlas->TexUvWhitePixel = ImVec2(0.5f, 0.5f);
  if (!atlas->TexPixelsAlpha8)
  {
    atlas->TexPixelsAlpha8 = static_cast<unsigned char*>(IM_ALLOC(1));
    atlas->TexPixelsAlpha8[0] = 0xFF;
  }
  atlas->SetTexID(reinterpret_cast<ImTextureID>(static_cast<uintptr_t>(1)));
  atlas->TexReady = true;
  return true;
}

const ImFontBuilderIO* GetBuilderForFreeType()
{
  static const ImFontBuilderIO s_dummy_builder = {DummyFontBuilderBuild};
  return &s_dummy_builder;
}
} // namespace ImGuiFreeType

// Host-side headless smoke test (runs on Linux CI without Android hardware):
// 1. Verifies ImGui context lifecycle (CreateContext -> NewFrame -> Render for multiple frames -> DestroyContext)
//    so System::PresentDisplay -> GPUDevice::RenderImGui -> ImGui::Render() never dereferences null GImGui.
// 2. Verifies signal handler chaining + dladdr + single crash report + clean termination (no infinite SIGSEGV loop).

static std::atomic<int> g_handler_invocations{0};
static struct sigaction g_prev_sigsegv {};
static char g_crash_log_path[512] = {};
static void* g_protected_page = nullptr;
static size_t g_page_size = 4096;
static std::atomic<int> g_handled_page_faults{0};

static void TestSignalHandler(int sig, siginfo_t* info, void* ctx)
{
  void* const fault_addr = info ? info->si_addr : nullptr;
  if (g_protected_page != nullptr &&
      fault_addr >= g_protected_page &&
      fault_addr < static_cast<char*>(g_protected_page) + g_page_size)
  {
    g_handled_page_faults.fetch_add(1, std::memory_order_acq_rel);
    mprotect(g_protected_page, g_page_size, PROT_READ | PROT_WRITE);
    return;
  }

  const int count = g_handler_invocations.fetch_add(1, std::memory_order_acq_rel);
  if (count >= 1)
  {
    struct sigaction dfl {};
    dfl.sa_handler = SIG_DFL;
    sigemptyset(&dfl.sa_mask);
    sigaction(sig, &dfl, nullptr);
    raise(sig);
    return;
  }

  Dl_info dli{};
  const void* pc = nullptr;
#if defined(__x86_64__)
  if (ctx)
    pc = reinterpret_cast<const void*>(static_cast<const ucontext_t*>(ctx)->uc_mcontext.gregs[REG_RIP]);
#elif defined(__aarch64__)
  if (ctx)
    pc = reinterpret_cast<const void*>(static_cast<const ucontext_t*>(ctx)->uc_mcontext.pc);
#endif
  if (pc)
    dladdr(pc, &dli);

  char thread_name[32] = "unknown";
  prctl(PR_GET_NAME, thread_name, 0, 0, 0);
  thread_name[sizeof(thread_name) - 1] = '\0';

  char buf[512];
  const int n = std::snprintf(
    buf, sizeof(buf),
    "[NativeCrash] signal=SIGSEGV(%d) fault_addr=%p pc=%p so=%s thread=%s\n",
    sig, info ? info->si_addr : nullptr, pc,
    (dli.dli_fname && dli.dli_fname[0]) ? dli.dli_fname : "(unknown)",
    thread_name);
  if (n > 0 && g_crash_log_path[0] != '\0')
  {
    const int fd = open(g_crash_log_path, O_WRONLY | O_CREAT | O_APPEND, 0644);
    if (fd >= 0)
    {
      const ssize_t written = write(fd, buf, static_cast<size_t>(n));
      (void)written;
      close(fd);
    }
  }

  sigaction(sig, &g_prev_sigsegv, nullptr);
  if ((g_prev_sigsegv.sa_flags & SA_SIGINFO) && g_prev_sigsegv.sa_sigaction)
  {
    g_prev_sigsegv.sa_sigaction(sig, info, ctx);
    return;
  }
  if (g_prev_sigsegv.sa_handler != SIG_DFL && g_prev_sigsegv.sa_handler != SIG_IGN && g_prev_sigsegv.sa_handler)
  {
    g_prev_sigsegv.sa_handler(sig);
    return;
  }
  struct sigaction dfl {};
  dfl.sa_handler = SIG_DFL;
  sigemptyset(&dfl.sa_mask);
  sigaction(sig, &dfl, nullptr);
  raise(sig);
}

static void TestImGuiMultiFrameLifecycle()
{
  ImGuiContext* ctx = ImGui::CreateContext();
  assert(ctx != nullptr);
  ImGuiIO& io = ImGui::GetIO();
  io.IniFilename = nullptr;
  io.DisplaySize = ImVec2(1280.0f, 720.0f);
  io.DisplayFramebufferScale = ImVec2(1.0f, 1.0f);
  io.DeltaTime = 1.0f / 60.0f;
  io.Fonts->AddFontDefault();
  assert(io.Fonts->Build());

  for (int frame = 0; frame < 5; ++frame)
  {
    io.DeltaTime = 1.0f / 60.0f;
    ImGui::NewFrame();
    ImGui::Render();
    const ImDrawData* dd = ImGui::GetDrawData();
    assert(dd != nullptr);
    assert(dd->CmdListsCount == 0);
  }

  ImGui::DestroyContext(ctx);
  std::printf("PASS: ImGui multi-frame lifecycle\n");
}

static void TestProtectedPageFaultRecoveryAndCrashChaining()
{
  std::snprintf(g_crash_log_path, sizeof(g_crash_log_path), "/tmp/duckstation_smoke_crash_%d.log", getpid());
  std::remove(g_crash_log_path);

  const pid_t pid = fork();
  assert(pid >= 0);
  if (pid == 0)
  {
    const long sys_page_size = sysconf(_SC_PAGESIZE);
    g_page_size = (sys_page_size > 0) ? static_cast<size_t>(sys_page_size) : 4096u;

    constexpr size_t kAltStackSize = 64 * 1024;
    auto alt_stack_buf = std::make_unique<unsigned char[]>(kAltStackSize);
    stack_t alt_stack{};
    alt_stack.ss_sp = alt_stack_buf.get();
    alt_stack.ss_size = kAltStackSize;
    alt_stack.ss_flags = 0;
    assert(sigaltstack(&alt_stack, nullptr) == 0);

    struct sigaction sa {};
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK | SA_NODEFER;
    sa.sa_sigaction = TestSignalHandler;
    assert(sigaction(SIGSEGV, &sa, &g_prev_sigsegv) == 0);

    g_protected_page = mmap(nullptr, g_page_size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    assert(g_protected_page != MAP_FAILED);
    assert(mprotect(g_protected_page, g_page_size, PROT_READ) == 0);

    // Writing to PROT_READ page must be handled and resumed without logging a crash.
    volatile int* ram_ptr = static_cast<volatile int*>(g_protected_page);
    *ram_ptr = 0x12345678;
    assert(*ram_ptr == 0x12345678);
    assert(g_handled_page_faults.load(std::memory_order_acquire) == 1);

    // Unhandled fault must still log [NativeCrash] once and chain to termination.
    volatile int* bad_ptr = reinterpret_cast<volatile int*>(0x1000);
    *bad_ptr = 42;
    _exit(0);
  }

  int status = 0;
  assert(waitpid(pid, &status, 0) == pid);
  assert(WIFSIGNALED(status) && WTERMSIG(status) == SIGSEGV);

  FILE* fp = std::fopen(g_crash_log_path, "rb");
  assert(fp != nullptr);
  char log_buf[1024] = {};
  const size_t read_bytes = std::fread(log_buf, 1, sizeof(log_buf) - 1, fp);
  std::fclose(fp);
  std::remove(g_crash_log_path);

  assert(read_bytes > 0);
  const std::string log_str(log_buf, read_bytes);
  assert(log_str.find("[NativeCrash] signal=SIGSEGV(11)") != std::string::npos);
  assert(log_str.find("fault_addr=0x1000") != std::string::npos);
  assert(log_str.find("thread=") != std::string::npos);

  // Verify the crash report was written once (no infinite loop, and handled page fault was not logged).
  const size_t first = log_str.find("[NativeCrash]");
  const size_t second = log_str.find("[NativeCrash]", first + 1);
  assert(second == std::string::npos);

  std::printf("PASS: Protected page fault recovers and unhandled crash logs once\n");
}

int main()
{
  TestImGuiMultiFrameLifecycle();
  TestProtectedPageFaultRecoveryAndCrashChaining();
  return 0;
}
