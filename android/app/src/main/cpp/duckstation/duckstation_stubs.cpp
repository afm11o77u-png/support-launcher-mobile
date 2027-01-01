#include "common/crash_handler.h"
#include "common/error.h"
#include "core/host.h"
#include "fmt/format.h"
#include "common/log.h"
#include "imgui.h"
#include "imgui_internal.h"
#include "imgui_freetype.h"
#include <android/log.h>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <fcntl.h>
#include <mutex>
#include <signal.h>
#include <unistd.h>
#include "core/achievements.h"
#include "core/fullscreen_ui.h"
#include "core/gdb_server.h"
#include "core/gpu.h"
#include "core/imgui_overlays.h"
#include "core/pine_server.h"
#include "util/http_downloader.h"
#include "util/image.h"
#include "util/imgui_fullscreen.h"
#include "util/imgui_manager.h"
#include "util/input_source.h"
#include "util/media_capture.h"
#include "util/platform_misc.h"
#include "util/postprocessing.h"
#include "util/postprocessing_shader.h"
#include "util/sockets.h"

#include <memory>

// --- Minimal stubs for unused desktop/UI modules in Stage 1 Android build ---

namespace CrashHandler {
bool Install(CleanupHandler) { return false; }
void SetWriteDirectory(std::string_view) {}
void WriteDumpForCaller() {}
void CrashSignalHandler(int sig, siginfo_t*, void*)
{
  struct sigaction dfl {};
  dfl.sa_handler = SIG_DFL;
  sigemptyset(&dfl.sa_mask);
  sigaction(sig, &dfl, nullptr);
  raise(sig);
}
} // namespace CrashHandler

namespace AndroidDuckLog {
static std::mutex s_logFileMutex;
static std::string s_logFilePath;
static std::string s_bootLogFilePath;
static std::string s_discTrackWarning;
static std::string s_lastShaderError;
static char s_crashLogPathBuf[512] = {};
static std::string s_lastTag;
static std::string s_lastMessage;
static size_t s_repeatCount = 0;
static std::atomic<size_t> s_pendingRepeatCount{0};
static constexpr long MAX_NATIVE_LOG_BYTES = 512 * 1024;
static constexpr long KEEP_NATIVE_TAIL_BYTES = 192 * 1024;

static const char* LevelTag(int prio)
{
  switch (prio)
  {
    case ANDROID_LOG_ERROR:
      return "E";
    case ANDROID_LOG_WARN:
      return "W";
    case ANDROID_LOG_DEBUG:
      return "D";
    default:
      return "I";
  }
}

static void FormatTimestamp(char* buf, size_t bufSize)
{
  const auto now = std::chrono::system_clock::now();
  const auto nowMs = std::chrono::duration_cast<std::chrono::milliseconds>(now.time_since_epoch()).count();
  const std::time_t nowSec = static_cast<std::time_t>(nowMs / 1000);
  const int msPart = static_cast<int>(nowMs % 1000);
  std::tm tmBuf{};
  localtime_r(&nowSec, &tmBuf);
  std::snprintf(buf, bufSize, "%04d-%02d-%02d %02d:%02d:%02d.%03d",
                tmBuf.tm_year + 1900, tmBuf.tm_mon + 1, tmBuf.tm_mday,
                tmBuf.tm_hour, tmBuf.tm_min, tmBuf.tm_sec, msPart);
}

static void RotateLogPreservingBootStagesLocked()
{
  std::string preservedBootLines;
  std::string tailContent;
  if (FILE* readFp = std::fopen(s_logFilePath.c_str(), "rb"))
  {
    std::fseek(readFp, 0, SEEK_END);
    const long totalSize = std::ftell(readFp);
    std::fseek(readFp, 0, SEEK_SET);

    char lineBuf[1024];
    size_t bootCount = 0;
    while (std::fgets(lineBuf, sizeof(lineBuf), readFp) != nullptr)
    {
      if (std::strstr(lineBuf, "[BootStage]") != nullptr || std::strstr(lineBuf, "[NativeCrash]") != nullptr)
      {
        if (preservedBootLines.size() + std::strlen(lineBuf) < 16384 && bootCount < 80)
        {
          preservedBootLines.append(lineBuf);
          ++bootCount;
        }
      }
    }

    if (totalSize > KEEP_NATIVE_TAIL_BYTES)
    {
      const long tailOffset = totalSize - KEEP_NATIVE_TAIL_BYTES;
      std::fseek(readFp, tailOffset, SEEK_SET);
      std::fgets(lineBuf, sizeof(lineBuf), readFp);
      const long actualStart = std::ftell(readFp);
      if (actualStart >= 0 && actualStart < totalSize)
      {
        const size_t remaining = static_cast<size_t>(totalSize - actualStart);
        tailContent.resize(remaining);
        const size_t readBytes = std::fread(tailContent.data(), 1, remaining, readFp);
        tailContent.resize(readBytes);
      }
    }
    std::fclose(readFp);
  }

  if (FILE* fp = std::fopen(s_logFilePath.c_str(), "wb"))
  {
    if (!preservedBootLines.empty())
    {
      std::fwrite(preservedBootLines.data(), 1, preservedBootLines.size(), fp);
    }
    std::fprintf(fp, "... (older lines of this launch trimmed after exceeding %ld bytes) ...\n", MAX_NATIVE_LOG_BYTES);
    if (!tailContent.empty())
    {
      std::fwrite(tailContent.data(), 1, tailContent.size(), fp);
    }
    std::fflush(fp);
    std::fclose(fp);
  }
}

static void AppendFormattedLineLocked(int prio, const char* tag, std::string_view message)
{
  char ts[32];
  FormatTimestamp(ts, sizeof(ts));

  if (!s_logFilePath.empty())
  {
    FILE* fp = std::fopen(s_logFilePath.c_str(), "ab");
    if (fp)
    {
      std::fseek(fp, 0, SEEK_END);
      const long size = std::ftell(fp);
      if (size > MAX_NATIVE_LOG_BYTES)
      {
        std::fclose(fp);
        RotateLogPreservingBootStagesLocked();
        fp = std::fopen(s_logFilePath.c_str(), "ab");
      }
      if (fp)
      {
        std::fprintf(fp, "[%s] [%s] [%s] %.*s\n",
                     ts, LevelTag(prio), tag,
                     static_cast<int>(message.size()), message.data());
        std::fflush(fp);
        std::fclose(fp);
      }
    }
  }

  if (!s_bootLogFilePath.empty() &&
      (message.find("[BootStage]") != std::string_view::npos ||
       message.find("[NativeCrash]") != std::string_view::npos))
  {
    if (FILE* bootFp = std::fopen(s_bootLogFilePath.c_str(), "ab"))
    {
      std::fprintf(bootFp, "[%s] [%s] [%s] %.*s\n",
                   ts, LevelTag(prio), tag,
                   static_cast<int>(message.size()), message.data());
      std::fflush(bootFp);
      std::fclose(bootFp);
    }
  }
}

void SetLogFilePath(const std::string& path)
{
  std::lock_guard<std::mutex> lock(s_logFileMutex);
  s_logFilePath = path;
  s_bootLogFilePath.clear();
  s_discTrackWarning.clear();
  s_lastTag.clear();
  s_lastMessage.clear();
  s_repeatCount = 0;
  s_pendingRepeatCount.store(0, std::memory_order_relaxed);

  if (path.size() < sizeof(s_crashLogPathBuf))
  {
    std::memcpy(s_crashLogPathBuf, path.data(), path.size());
    s_crashLogPathBuf[path.size()] = '\0';
  }
  else
  {
    s_crashLogPathBuf[0] = '\0';
  }
}

static void WriteAllFd(int fd, const char* data, size_t len)
{
  size_t written = 0;
  while (written < len)
  {
    const ssize_t r = write(fd, data + written, len - written);
    if (r <= 0)
      break;
    written += static_cast<size_t>(r);
  }
}

void WriteCrashReportSignalSafe(const char* text, size_t len)
{
  if (!text || len == 0 || s_crashLogPathBuf[0] == '\0')
    return;
  const int fd = open(s_crashLogPathBuf, O_WRONLY | O_CREAT | O_APPEND, 0644);
  if (fd >= 0)
  {
    const size_t pending = s_pendingRepeatCount.exchange(0, std::memory_order_relaxed);
    if (pending > 0)
    {
      char digits[32];
      size_t num = pending + 1;
      size_t pos = 0;
      do
      {
        digits[pos++] = static_cast<char>('0' + (num % 10));
        num /= 10;
      } while (num > 0 && pos < sizeof(digits));

      static constexpr char kPrefix[] = "（同じ行が ";
      static constexpr char kSuffix[] = " 回続いた）\n";
      char msg[96];
      size_t outLen = 0;
      for (size_t i = 0; i < sizeof(kPrefix) - 1; ++i)
        msg[outLen++] = kPrefix[i];
      for (size_t i = pos; i > 0; --i)
        msg[outLen++] = digits[i - 1];
      for (size_t i = 0; i < sizeof(kSuffix) - 1; ++i)
        msg[outLen++] = kSuffix[i];
      WriteAllFd(fd, msg, outLen);
    }
    WriteAllFd(fd, text, len);
    close(fd);
  }
}

void WriteLine(int prio, const char* channelName, std::string_view message)
{
  const char* tag = (channelName && channelName[0] != '\0') ? channelName : "DuckStation";

  std::lock_guard<std::mutex> lock(s_logFileMutex);
  if (message.find("[CDImageWarn]") != std::string_view::npos && s_discTrackWarning.empty())
  {
    s_discTrackWarning.assign(message.data(), message.size());
  }
  if (prio == ANDROID_LOG_ERROR &&
      (message.find("Shader failed to compile") != std::string_view::npos ||
       message.find("Failed to compile pipelines") != std::string_view::npos))
  {
    if (!s_lastShaderError.empty())
      s_lastShaderError.append("\n");
    s_lastShaderError.append(message.data(), message.size());
  }
  if (s_lastTag == tag && s_lastMessage == message)
  {
    ++s_repeatCount;
    s_pendingRepeatCount.store(s_repeatCount, std::memory_order_relaxed);
    return;
  }

  if (s_repeatCount > 0)
  {
    char summary[96];
    std::snprintf(summary, sizeof(summary), "（同じ行が %zu 回続いた）", s_repeatCount + 1);
    const char* prevTag = s_lastTag.empty() ? "DuckStation" : s_lastTag.c_str();
    __android_log_print(ANDROID_LOG_INFO, prevTag, "%s", summary);
    AppendFormattedLineLocked(ANDROID_LOG_INFO, prevTag, summary);
  }

  s_lastTag = tag;
  s_lastMessage.assign(message);
  s_repeatCount = 0;
  s_pendingRepeatCount.store(0, std::memory_order_relaxed);

  __android_log_print(prio, tag, "%.*s", static_cast<int>(message.size()), message.data());
  AppendFormattedLineLocked(prio, tag, message);
}

std::string GetDiscTrackWarning()
{
  std::lock_guard<std::mutex> lock(s_logFileMutex);
  return s_discTrackWarning;
}

void ClearLastShaderError()
{
  std::lock_guard<std::mutex> lock(s_logFileMutex);
  s_lastShaderError.clear();
}

std::string GetLastShaderError()
{
  std::lock_guard<std::mutex> lock(s_logFileMutex);
  return s_lastShaderError;
}
} // namespace AndroidDuckLog

namespace Log {
static LOGLEVEL s_log_level = LOGLEVEL_INFO;
static bool s_debug_output = false;

void RegisterCallback(CallbackFunctionType, void*) {}
void UnregisterCallback(CallbackFunctionType, void*) {}
float GetCurrentMessageTime() { return 0.0f; }
bool IsConsoleOutputEnabled() { return false; }
void SetConsoleOutputParams(bool, bool) {}
bool IsDebugOutputEnabled() { return s_debug_output; }
void SetDebugOutputParams(bool enabled) { s_debug_output = enabled; }
void SetFileOutputParams(bool, const char*, bool) {}
LOGLEVEL GetLogLevel() { return s_log_level; }
bool IsLogVisible(LOGLEVEL level, const char*) { return level <= s_log_level; }
void SetLogLevel(LOGLEVEL level) { s_log_level = level; }
void SetLogFilter(std::string_view) {}

void Write(const char* channelName, LOGLEVEL level, std::string_view message)
{
  if (level > s_log_level)
    return;
  const int prio = (level == LOGLEVEL_ERROR) ? ANDROID_LOG_ERROR :
                   (level == LOGLEVEL_WARNING) ? ANDROID_LOG_WARN : ANDROID_LOG_INFO;
  AndroidDuckLog::WriteLine(prio, channelName, message);
}

void Write(const char* channelName, const char*, LOGLEVEL level, std::string_view message)
{
  Write(channelName, level, message);
}

void WriteFmtArgs(const char* channelName, LOGLEVEL level, fmt::string_view fmt, fmt::format_args args)
{
  if (level > s_log_level)
    return;
  const std::string formatted = fmt::vformat(fmt, args);
  Write(channelName, level, formatted);
}

void WriteFmtArgs(const char* channelName, const char* functionName, LOGLEVEL level, fmt::string_view fmt,
                  fmt::format_args args)
{
  (void)functionName;
  WriteFmtArgs(channelName, level, fmt, args);
}
} // namespace Log

// GPU::CreateHardwareRenderer is provided by core/gpu_hw.cpp

namespace ImGuiManager {
void Initialize(float scale)
{
  Initialize(scale, false, nullptr);
}

bool Initialize(float, bool, Error*)
{
  if (!ImGui::GetCurrentContext())
    ImGui::CreateContext();

  ImGuiIO& io = ImGui::GetIO();
  io.IniFilename = nullptr;
  io.DisplaySize = ImVec2(1280.0f, 720.0f);
  io.DisplayFramebufferScale = ImVec2(1.0f, 1.0f);
  io.DeltaTime = 1.0f / 60.0f;
  if (io.Fonts && io.Fonts->Fonts.empty())
  {
    io.Fonts->AddFontDefault();
    io.Fonts->Build();
  }
  NewFrame();
  return true;
}

void Shutdown()
{
  if (ImGui::GetCurrentContext())
    ImGui::DestroyContext();
}

void Shutdown(bool) { Shutdown(); }

void WindowResized(float width, float height)
{
  if (!ImGui::GetCurrentContext())
    return;
  ImGuiIO& io = ImGui::GetIO();
  io.DisplaySize = ImVec2(width > 1.0f ? width : 1.0f, height > 1.0f ? height : 1.0f);
}

void SetSoftwareCursor(u32, std::string, float, u32) {}

void NewFrame()
{
  if (!ImGui::GetCurrentContext())
    return;
  ImGuiIO& io = ImGui::GetIO();
  if (io.DisplaySize.x <= 0.0f || io.DisplaySize.y <= 0.0f)
    io.DisplaySize = ImVec2(1280.0f, 720.0f);
  io.DeltaTime = 1.0f / 60.0f;
  ImGui::NewFrame();
}
void RenderOSD() {}
void RenderTextOverlays() {}
void RenderDebugWindows() {}
void RenderOverlayWindows() {}
void DestroyOverlayTextures() {}
void AddTextContents(std::string_view, std::string_view) {}
void RequestFontReload() {}
void SetFontPathAndRange(std::string, std::vector<u32>) {}
float GetFontSize() { return 16.0f; }
float GetGlobalScale() { return 1.0f; }
void SetGlobalScale(float) {}
void SetShowOSDMessages(bool) {}
void RenderOSDMessages() {}
void RenderSoftwareCursors() {}
void ClearSoftwareCursor(u32) {}
float GetWindowWidth() { return 1280.0f; }
float GetWindowHeight() { return 720.0f; }
void SetSoftwareCursorPosition(u32, float, float) {}
void UpdateMousePosition(float, float) {}
bool ProcessPointerButtonEvent(InputBindingKey, float) { return false; }
bool ProcessPointerAxisEvent(InputBindingKey, float) { return false; }
bool ProcessHostKeyEvent(InputBindingKey, float) { return false; }
bool ProcessGenericInputEvent(GenericInputBinding, float) { return false; }
bool HasSoftwareCursor(u32) { return false; }
} // namespace ImGuiManager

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

namespace ImGuiFullscreen {
bool UpdateLayoutScale() { return false; }
} // namespace ImGuiFullscreen

namespace FullscreenUI {
bool IsInitialized() { return false; }
bool HasActiveWindow() { return false; }
bool Initialize() { return false; }
void Shutdown() {}
void Shutdown(bool) {}
void Render() {}
bool ProcessKeyInput(u32, bool) { return false; }
void OnSystemStarted() {}
void OnSystemDestroyed() {}
void OnSystemPaused() {}
void OnSystemResumed() {}
void CheckForConfigChanges(const Settings&) {}
} // namespace FullscreenUI

namespace SaveStateSelectorUI {
bool IsOpen() { return false; }
void Open(float) {}
void RefreshList(const std::string&) {}
void Clear() {}
void ClearList() {}
void Close() {}
void SelectNextSlot(bool) {}
void SelectPreviousSlot(bool) {}
s32 GetCurrentSlot() { return 0; }
bool IsCurrentSlotGlobal() { return false; }
void LoadCurrentSlot() {}
void SaveCurrentSlot() {}
} // namespace SaveStateSelectorUI

namespace PostProcessing {
Shader::Shader() = default;
Shader::~Shader() = default;
void Shader::OnOptionChanged(const ShaderOption&) {}
Chain DisplayChain(Config::DISPLAY_CHAIN_SECTION);
Chain InternalChain(Config::INTERNAL_CHAIN_SECTION);
Chain::Chain(const char* section) : m_section(section) {}
Chain::~Chain() = default;
void Chain::UpdateSettings(std::unique_lock<std::mutex>&) {}
void Chain::LoadStages() {}
void Chain::ClearStages() {}
void Chain::DestroyTextures() {}
void Chain::Toggle() {}
bool Chain::IsActive() const { return false; }
bool Chain::CheckTargets(GPUTexture::Format, u32, u32, ProgressCallback*) { return false; }
bool Chain::Apply(GPUTexture*, GPUTexture*, GPUTexture*, const GSVector4i, s32, s32, s32, s32) { return false; }
void Initialize() {}
void UpdateSettings() {}
bool ReloadShaders() { return false; }
void Shutdown() {}
} // namespace PostProcessing

namespace Achievements {
bool IsActive() { return false; }
bool IsHardcoreModeActive() { return false; }
bool HasActiveGame() { return false; }
bool Initialize() { return false; }
void UpdateSettings(const Settings&) {}
void ResetClient() {}
bool ConfirmSystemReset() { return true; }
bool Shutdown(bool) { return true; }
void FrameUpdate() {}
void IdleUpdate() {}
bool NeedsIdleUpdate() { return false; }
bool DoState(StateWrapper&) { return true; }
bool ResetHardcoreMode(bool) { return false; }
void OnSystemPaused(bool) {}
void DisableHardcoreMode() {}
void ConfirmHardcoreModeDisableAsync(const char*, std::function<void(bool)> callback) { if (callback) callback(true); }
bool ConfirmHardcoreModeDisable(const char*) { return true; }
void GameChanged(const std::string&, CDImage*) {}
bool IsUsingRAIntegration() { return false; }
u32 GetGameID() { return 0; }
} // namespace Achievements

namespace GDBServer {
bool Initialize(u16) { return false; }
void Shutdown() {}
void OnSystemPaused() {}
void OnSystemResumed() {}
} // namespace GDBServer

namespace PINEServer {
bool Initialize(u16) { return false; }
void Shutdown() {}
} // namespace PINEServer

std::unique_ptr<MediaCapture> MediaCapture::Create(MediaCaptureBackend, Error* error)
{
  Error::SetStringView(error, "Media capture not supported");
  return nullptr;
}

namespace PlatformMisc {
void SuspendScreensaver() {}
void ResumeScreensaver() {}
bool PlaySoundAsync(const char*) { return false; }
size_t GetRuntimePageSize() { return static_cast<size_t>(sysconf(_SC_PAGESIZE)); }
} // namespace PlatformMisc

namespace {
// Android gamepad and virtual-pad inputs are delivered from Kotlin via JNI
// (DuckStationNative.nativeSetKeyState -> Controller::SetBindState), so DuckStation's
// InputSource polling layer is unused. Provide a valid no-op InputSource so
// InputManager::ReloadSources() never dereferences a null factory result.
class AndroidNullInputSource final : public InputSource
{
public:
  bool Initialize(SettingsInterface&, std::unique_lock<std::mutex>&) override { return true; }
  void UpdateSettings(SettingsInterface&, std::unique_lock<std::mutex>&) override {}
  bool ReloadDevices() override { return false; }
  void Shutdown() override {}
  void PollEvents() override {}
  std::optional<InputBindingKey> ParseKeyString(std::string_view, std::string_view) override { return std::nullopt; }
  TinyString ConvertKeyToString(InputBindingKey) override { return {}; }
  TinyString ConvertKeyToIcon(InputBindingKey) override { return {}; }
  std::vector<std::pair<std::string, std::string>> EnumerateDevices() override { return {}; }
  std::vector<InputBindingKey> EnumerateMotors() override { return {}; }
  bool GetGenericBindingMapping(std::string_view, GenericInputBindingMapping*) override { return false; }
  void UpdateMotorState(InputBindingKey, float) override {}
};
} // namespace

std::unique_ptr<InputSource> InputSource::CreateAndroidSource()
{
  return std::make_unique<AndroidNullInputSource>();
}

std::unique_ptr<HTTPDownloader> HTTPDownloader::Create(std::string) { return nullptr; }
void HTTPDownloader::CreateRequest(std::string, Request::Callback, ProgressCallback*) {}
void HTTPDownloader::WaitForAllRequests() {}
std::string HTTPDownloader::GetExtensionForContentType(const std::string&) { return {}; }

RGBA8Image::RGBA8Image() = default;
RGBA8Image::RGBA8Image(u32 width, u32 height) : Image(width, height) {}
RGBA8Image::RGBA8Image(u32 width, u32 height, const u32* pixels) : Image(width, height, pixels) {}
RGBA8Image::RGBA8Image(u32 width, u32 height, std::vector<u32> pixels) : Image(width, height, std::move(pixels)) {}
RGBA8Image::RGBA8Image(const RGBA8Image& copy) = default;
RGBA8Image::RGBA8Image(RGBA8Image&& move) = default;
RGBA8Image& RGBA8Image::operator=(const RGBA8Image& copy) = default;
RGBA8Image& RGBA8Image::operator=(RGBA8Image&& move) = default;
bool RGBA8Image::LoadFromFile(const char*) { return false; }
bool RGBA8Image::LoadFromFile(std::string_view, std::FILE*) { return false; }
bool RGBA8Image::LoadFromBuffer(std::string_view, const void*, size_t) { return false; }
bool RGBA8Image::SaveToFile(const char*, u8) const { return false; }
bool RGBA8Image::SaveToFile(std::string_view, std::FILE*, u8) const { return false; }
std::optional<std::vector<u8>> RGBA8Image::SaveToBuffer(std::string_view, u8) const { return std::nullopt; }
