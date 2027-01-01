#include "AndroidSoftwareGPUDevice.h"

#include "core/achievements.h"
#include "core/controller.h"
#include "core/fullscreen_ui.h"
#include "core/game_list.h"
#include "core/host.h"
#include "core/settings.h"
#include "core/system.h"

#include "scmversion/scmversion.h"

#include "util/audio_stream.h"
#include "util/gpu_device.h"
#include "util/imgui_fullscreen.h"
#include "util/imgui_manager.h"
#include "util/input_manager.h"
#include "util/platform_misc.h"

#include "common/file_system.h"
#include "common/log.h"
#include "common/memory_settings_interface.h"
#include "common/path.h"
#include "common/string_util.h"

#include <android/log.h>
#include <android/native_window.h>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstring>
#include <deque>
#include <functional>
#include <mutex>

Log_SetChannel(AndroidHost);

const char* g_scm_hash_str = "aa955b8ae28314ae061613f0ddf13183a98aca03";
const char* g_scm_branch_str = "gpl-3.0";
const char* g_scm_tag_str = "GPL-3.0 (aa955b8)";
const char* g_scm_date_str = "2024-09-01";

namespace AndroidDuckLog {
void WriteLine(int prio, const char* channelName, std::string_view message);
} // namespace AndroidDuckLog

namespace AndroidDuckHost {
static std::mutex s_cpuQueueMutex;
static std::condition_variable s_cpuQueueCv;
static std::deque<std::function<void()>> s_cpuQueue;
static std::mutex s_errorMutex;
static std::string s_lastError;
static std::mutex s_windowMutex;
static ANativeWindow* s_pendingWindow = nullptr;
static std::atomic<u32> s_pendingWindowWidth{0};
static std::atomic<u32> s_pendingWindowHeight{0};

void SetPendingWindow(ANativeWindow* window)
{
  std::lock_guard<std::mutex> lock(s_windowMutex);
  s_pendingWindow = window;
}

ANativeWindow* GetPendingWindow()
{
  std::lock_guard<std::mutex> lock(s_windowMutex);
  return s_pendingWindow;
}

void SetPendingWindowSize(u32 width, u32 height)
{
  s_pendingWindowWidth.store(width, std::memory_order_release);
  s_pendingWindowHeight.store(height, std::memory_order_release);
}

void GetPendingWindowSize(u32& width, u32& height)
{
  width = s_pendingWindowWidth.load(std::memory_order_acquire);
  height = s_pendingWindowHeight.load(std::memory_order_acquire);
}

void SetLastError(std::string msg)
{
  std::lock_guard<std::mutex> lock(s_errorMutex);
  s_lastError = std::move(msg);
  AndroidDuckLog::WriteLine(ANDROID_LOG_ERROR, "DuckStation", s_lastError);
}

std::string GetLastError()
{
  std::lock_guard<std::mutex> lock(s_errorMutex);
  return s_lastError;
}

void ClearCpuQueue()
{
  std::lock_guard<std::mutex> lock(s_cpuQueueMutex);
  s_cpuQueue.clear();
}

void WaitForCpuQueue(int timeoutMs)
{
  std::unique_lock<std::mutex> lock(s_cpuQueueMutex);
  if (s_cpuQueue.empty())
  {
    s_cpuQueueCv.wait_for(lock, std::chrono::milliseconds(timeoutMs), []() {
      return !s_cpuQueue.empty();
    });
  }
}

void RunOnCPUThreadBlocking(std::function<void()> function)
{
  std::mutex doneMutex;
  std::condition_variable doneCv;
  bool done = false;
  {
    std::lock_guard<std::mutex> lock(s_cpuQueueMutex);
    s_cpuQueue.push_back([&]() {
      function();
      {
        std::lock_guard<std::mutex> dl(doneMutex);
        done = true;
      }
      doneCv.notify_one();
    });
  }
  s_cpuQueueCv.notify_one();
  std::unique_lock<std::mutex> dl(doneMutex);
  doneCv.wait(dl, [&done]() { return done; });
}
} // namespace AndroidDuckHost

void Host::ReportFatalError(std::string_view title, std::string_view message)
{
  std::string combined;
  if (!title.empty())
  {
    combined.append(title);
    combined.append(": ");
  }
  combined.append(message);
  AndroidDuckHost::SetLastError(std::move(combined));
}

void Host::ReportErrorAsync(std::string_view title, std::string_view message)
{
  std::string combined;
  if (!title.empty())
  {
    combined.append(title);
    combined.append(": ");
  }
  combined.append(message);
  AndroidDuckHost::SetLastError(std::move(combined));
}

bool Host::ConfirmMessage(std::string_view title, std::string_view message)
{
  (void)title;
  (void)message;
  return true;
}

void Host::ReportDebuggerMessage(std::string_view message)
{
  __android_log_print(ANDROID_LOG_DEBUG, "DuckStation", "%.*s",
                      static_cast<int>(message.size()), message.data());
}

std::span<const std::pair<const char*, const char*>> Host::GetAvailableLanguageList()
{
  return {};
}

bool Host::ChangeLanguage(const char* new_language)
{
  (void)new_language;
  return false;
}

s32 Host::Internal::GetTranslatedStringImpl(std::string_view context, std::string_view msg, char* tbuf,
                                            size_t tbuf_space)
{
  (void)context;
  if (msg.size() > tbuf_space)
    return -1;
  if (msg.empty())
    return 0;
  std::memcpy(tbuf, msg.data(), msg.size());
  return static_cast<s32>(msg.size());
}

std::string Host::TranslatePluralToString(const char* context, const char* msg, const char* disambiguation, int count)
{
  (void)context;
  (void)disambiguation;
  TinyString count_str = TinyString::from_format("{}", count);
  std::string ret(msg);
  for (;;)
  {
    const std::string::size_type pos = ret.find("%n");
    if (pos == std::string::npos)
      break;
    ret.replace(pos, 2, count_str.view());
  }
  return ret;
}

SmallString Host::TranslatePluralToSmallString(const char* context, const char* msg, const char* disambiguation,
                                               int count)
{
  (void)context;
  (void)disambiguation;
  SmallString ret(msg);
  ret.replace("%n", TinyString::from_format("{}", count));
  return ret;
}

void Host::LoadSettings(SettingsInterface& si, std::unique_lock<std::mutex>& lock)
{
  (void)si;
  (void)lock;
}

void Host::CheckForSettingsChanges(const Settings& old_settings)
{
  (void)old_settings;
}

void Host::CommitBaseSettingChanges()
{
}

bool Host::ResourceFileExists(std::string_view filename, bool allow_override)
{
  (void)allow_override;
  const std::string path(Path::Combine(EmuFolders::Resources, filename));
  return FileSystem::FileExists(path.c_str());
}

std::optional<DynamicHeapArray<u8>> Host::ReadResourceFile(std::string_view filename, bool allow_override)
{
  (void)allow_override;
  const std::string path(Path::Combine(EmuFolders::Resources, filename));
  return FileSystem::ReadBinaryFile(path.c_str());
}

std::optional<std::string> Host::ReadResourceFileToString(std::string_view filename, bool allow_override)
{
  (void)allow_override;
  const std::string path(Path::Combine(EmuFolders::Resources, filename));
  return FileSystem::ReadFileToString(path.c_str());
}

std::optional<std::time_t> Host::GetResourceFileTimestamp(std::string_view filename, bool allow_override)
{
  (void)allow_override;
  const std::string path(Path::Combine(EmuFolders::Resources, filename));
  FILESYSTEM_STAT_DATA sd;
  if (!FileSystem::StatFile(path.c_str(), &sd))
    return std::nullopt;
  return sd.ModificationTime;
}

void Host::OnSystemStarting()
{
  INFO_LOG("[BootStage] Host::OnSystemStarting (cpuMode={} fastmem={})",
           Settings::GetCPUExecutionModeName(g_settings.cpu_execution_mode),
           Settings::GetCPUFastmemModeName(g_settings.cpu_fastmem_mode));
}
void Host::OnSystemStarted()
{
  INFO_LOG("[BootStage] Host::OnSystemStarted (cpuMode={} fastmem={})",
           Settings::GetCPUExecutionModeName(g_settings.cpu_execution_mode),
           Settings::GetCPUFastmemModeName(g_settings.cpu_fastmem_mode));
}
void Host::OnSystemDestroyed() {}
void Host::OnSystemPaused() {}
void Host::OnSystemResumed() {}
void Host::OnIdleStateChanged() {}
void Host::OnPerformanceCountersUpdated() {}
void Host::OnGameChanged(const std::string& disc_path, const std::string& game_serial, const std::string& game_name)
{
  __android_log_print(ANDROID_LOG_INFO, "DuckStation", "Game: %s (%s) [%s]",
                      game_name.c_str(), game_serial.c_str(), disc_path.c_str());
}
void Host::OnMediaCaptureStarted() {}
void Host::OnMediaCaptureStopped() {}

void Host::PumpMessagesOnCPUThread()
{
  std::deque<std::function<void()>> localQueue;
  {
    std::lock_guard<std::mutex> lock(AndroidDuckHost::s_cpuQueueMutex);
    localQueue.swap(AndroidDuckHost::s_cpuQueue);
  }
  while (!localQueue.empty())
  {
    auto fn = std::move(localQueue.front());
    localQueue.pop_front();
    if (fn)
      fn();
  }
}

void Host::RunOnCPUThread(std::function<void()> function, bool block)
{
  if (block)
  {
    AndroidDuckHost::RunOnCPUThreadBlocking(std::move(function));
    return;
  }
  {
    std::lock_guard<std::mutex> lock(AndroidDuckHost::s_cpuQueueMutex);
    AndroidDuckHost::s_cpuQueue.push_back(std::move(function));
  }
  AndroidDuckHost::s_cpuQueueCv.notify_one();
}

void Host::RequestResizeHostDisplay(s32 width, s32 height)
{
  (void)width;
  (void)height;
}

void Host::RequestExitApplication(bool allow_confirm) { (void)allow_confirm; }
void Host::RequestExitBigPicture() {}
void Host::RequestSystemShutdown(bool allow_confirm, bool save_state)
{
  (void)allow_confirm;
  (void)save_state;
}

bool Host::IsFullscreen() { return false; }
void Host::SetFullscreen(bool enabled) { (void)enabled; }

std::optional<WindowInfo> Host::AcquireRenderWindow(bool recreate_window)
{
  (void)recreate_window;
  WindowInfo wi;
  ANativeWindow* win = AndroidDuckHost::GetPendingWindow();
  u32 w = 0;
  u32 h = 0;
  AndroidDuckHost::GetPendingWindowSize(w, h);
  if (win != nullptr)
  {
    const int32_t nw = ANativeWindow_getWidth(win);
    const int32_t nh = ANativeWindow_getHeight(win);
    wi.type = WindowInfo::Type::Android;
    wi.window_handle = win;
    wi.surface_width = (w > 0) ? w : ((nw > 0) ? static_cast<u32>(nw) : 0u);
    wi.surface_height = (h > 0) ? h : ((nh > 0) ? static_cast<u32>(nh) : 0u);
    wi.surface_format = GPUTexture::Format::RGBA8;
    wi.surface_scale = 1.0f;
    INFO_LOG("[DisplayRect] AcquireRenderWindow: pending={}x{} nativeWindow={}x{} -> windowInfo={}x{}",
             w, h, nw, nh, wi.surface_width, wi.surface_height);
  }
  else
  {
    wi.SetSurfaceless();
    if (w > 0 && h > 0)
    {
      wi.surface_width = w;
      wi.surface_height = h;
    }
  }
  return wi;
}

void Host::ReleaseRenderWindow() {}
void Host::FrameDone() {}
void Host::DisplayLoadingScreen(const char*, int, int, int) {}
void Host::AddIconOSDMessage(std::string, const char*, std::string, float) {}
void Host::AddKeyedOSDMessage(std::string, std::string, float) {}
void Host::RemoveKeyedOSDMessage(std::string) {}
void Host::AddOSDMessage(std::string, float) {}
void Host::ClearOSDMessages() {}
void Host::OpenURL(std::string_view url) { (void)url; }
bool Host::CopyTextToClipboard(std::string_view text) { (void)text; return false; }
void Host::SetMouseMode(bool relative, bool hide_cursor) { (void)relative; (void)hide_cursor; }

void Host::OnAchievementsLoginRequested(Achievements::LoginRequestReason reason) { (void)reason; }
void Host::OnAchievementsLoginSuccess(const char* username, u32 points, u32 sc_points, u32 unread_messages)
{
  (void)username; (void)points; (void)sc_points; (void)unread_messages;
}
void Host::OnAchievementsRefreshed() {}
void Host::OnAchievementsHardcoreModeChanged(bool enabled) { (void)enabled; }
void Host::OnCoverDownloaderOpenRequested() {}
bool Host::ShouldPreferHostFileSelector() { return false; }
void Host::OpenHostFileSelectorAsync(std::string_view title, bool select_directory, FileSelectorCallback callback,
                                     FileSelectorFilters filters, std::string_view initial_directory)
{
  (void)title; (void)select_directory; (void)filters; (void)initial_directory;
  callback(std::string());
}

std::optional<u32> InputManager::ConvertHostKeyboardStringToCode(std::string_view str)
{
  (void)str;
  return std::nullopt;
}
std::optional<std::string> InputManager::ConvertHostKeyboardCodeToString(u32 code)
{
  (void)code;
  return std::nullopt;
}
const char* InputManager::ConvertHostKeyboardCodeToIcon(u32 code)
{
  (void)code;
  return nullptr;
}

void Host::AddFixedInputBindings(SettingsInterface& si) { (void)si; }
void Host::OnInputDeviceConnected(std::string_view identifier, std::string_view device_name)
{
  (void)identifier; (void)device_name;
}
void Host::OnInputDeviceDisconnected(InputBindingKey key, std::string_view identifier)
{
  (void)key; (void)identifier;
}
std::optional<WindowInfo> Host::GetTopLevelWindowInfo() { return std::nullopt; }
void Host::RefreshGameListAsync(bool invalidate_cache) { (void)invalidate_cache; }
void Host::CancelGameListRefresh() {}

BEGIN_HOTKEY_LIST(g_host_hotkeys)
END_HOTKEY_LIST()
