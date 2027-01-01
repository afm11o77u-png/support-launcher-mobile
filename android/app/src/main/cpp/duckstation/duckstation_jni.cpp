#include "AndroidSoftwareGPUDevice.h"

#include "core/controller.h"
#include "core/gpu.h"
#include "core/host.h"
#include "core/settings.h"
#include "core/system.h"

#include "util/audio_stream.h"
#include "util/gpu_device.h"
#include "util/imgui_manager.h"
#include "util/input_manager.h"

#include "common/error.h"
#include "common/file_system.h"
#include "common/log.h"
#include "common/memory_settings_interface.h"
#include "common/path.h"
#include "fmt/format.h"

#include <android/log.h>
#include <android/native_window_jni.h>
#include <atomic>
#include <condition_variable>
#include <cstdlib>
#include <functional>
#include <jni.h>
#include <memory>
#include <mutex>
#include <signal.h>
#include <string>
#include <thread>
#include <vector>

Log_SetChannel(DuckStationJNI);

namespace AndroidDuckHost {
void SetLastError(std::string msg);
std::string GetLastError();
void ClearCpuQueue();
void WaitForCpuQueue(int timeoutMs);
void RunOnCPUThreadBlocking(std::function<void()> function);
void SetPendingWindow(ANativeWindow* window);
ANativeWindow* GetPendingWindow();
void SetPendingWindowSize(u32 width, u32 height);
void GetPendingWindowSize(u32& width, u32& height);
} // namespace AndroidDuckHost

namespace AndroidDuckLog {
void SetLogFilePath(const std::string& path);
std::string GetDiscTrackWarning();
void ClearLastShaderError();
std::string GetLastShaderError();
} // namespace AndroidDuckLog

namespace {
std::mutex s_stateMutex;
std::unique_ptr<MemorySettingsInterface> s_settingsInterface;
AndroidSoftwareGPUDevice* s_gpuDeviceRaw = nullptr; // Owned by g_gpu_device while alive
ANativeWindow* s_pendingWindow = nullptr;
ANativeWindow* s_activeHardwareWindow = nullptr;
bool s_processStarted = false;
bool s_requestedHardwareRenderer = true;
int s_resolutionScale = 2;
std::atomic<bool> s_usingHardwareRenderer{false};
std::string s_fallbackReason;

int ClampResolutionScale(int scale)
{
  if (scale < 1)
    return 1;
  if (scale > 4)
    return 4;
  return scale;
}

std::string NormalizeTextureFilterName(const std::string& raw)
{
  if (auto parsed = Settings::ParseTextureFilterName(raw.c_str()); parsed.has_value())
    return Settings::GetTextureFilterName(*parsed);
  return Settings::GetTextureFilterName(Settings::DEFAULT_GPU_TEXTURE_FILTER);
}

std::string NormalizeAspectRatioName(const std::string& raw)
{
  if (auto parsed = Settings::ParseDisplayAspectRatio(raw.c_str()); parsed.has_value())
    return Settings::GetDisplayAspectRatioName(*parsed);
  return Settings::GetDisplayAspectRatioName(Settings::DEFAULT_DISPLAY_ASPECT_RATIO);
}

void ApplyQualitySettingsToInterface(
    SettingsInterface& si,
    bool useHardware,
    int resolutionScale,
    bool pgxpEnabled,
    const std::string& textureFilter,
    bool trueColorEnabled,
    bool widescreenHackEnabled,
    const std::string& aspectRatio)
{
  if (useHardware)
  {
    si.SetIntValue("GPU", "ResolutionScale", ClampResolutionScale(resolutionScale));
    si.SetBoolValue("GPU", "PGXPEnable", pgxpEnabled);
    si.SetStringValue("GPU", "TextureFilter", NormalizeTextureFilterName(textureFilter).c_str());
    si.SetBoolValue("GPU", "TrueColor", trueColorEnabled);
    si.SetBoolValue("GPU", "WidescreenHack", widescreenHackEnabled);
    si.SetStringValue("Display", "AspectRatio", NormalizeAspectRatioName(aspectRatio).c_str());
    si.SetStringValue("Display", "Alignment", "Center");
  }
  else
  {
    si.SetIntValue("GPU", "ResolutionScale", 1);
    si.SetBoolValue("GPU", "PGXPEnable", false);
    si.SetStringValue("GPU", "TextureFilter", Settings::GetTextureFilterName(GPUTextureFilter::Nearest));
    si.SetBoolValue("GPU", "TrueColor", false);
    si.SetBoolValue("GPU", "WidescreenHack", false);
    si.SetStringValue("Display", "AspectRatio", Settings::GetDisplayAspectRatioName(DisplayAspectRatio::Auto));
    si.SetStringValue("Display", "Alignment", "Center");
  }
}

void LogDisplayGeometry(const char* stage, u32 surfaceW, u32 surfaceH)
{
  const u32 winW = g_gpu_device ? g_gpu_device->GetWindowWidth() : 0u;
  const u32 winH = g_gpu_device ? g_gpu_device->GetWindowHeight() : 0u;
  int32_t nw = 0;
  int32_t nh = 0;
  if (ANativeWindow* pending = AndroidDuckHost::GetPendingWindow())
  {
    nw = ANativeWindow_getWidth(pending);
    nh = ANativeWindow_getHeight(pending);
  }
  if (g_gpu && g_gpu_device && winW > 0 && winH > 0)
  {
    GSVector4i displayRect(0, 0, 0, 0);
    GSVector4i drawRect(0, 0, 0, 0);
    g_gpu->CalculateDrawRect(
        static_cast<s32>(winW),
        static_cast<s32>(winH),
        !g_settings.debugging.show_vram,
        true,
        &displayRect,
        &drawRect);
    INFO_LOG("[DisplayRect] {}: surface={}x{} nativeWindow={}x{} duckWindow={}x{} displayRect=({},{},{},{}) drawRect=({},{},{},{}) resScale={}x",
             stage, surfaceW, surfaceH, nw, nh, winW, winH,
             displayRect.left, displayRect.top, displayRect.width(), displayRect.height(),
             drawRect.left, drawRect.top, drawRect.width(), drawRect.height(),
             g_settings.gpu_resolution_scale);
  }
  else
  {
    INFO_LOG("[DisplayRect] {}: surface={}x{} nativeWindow={}x{} duckWindow={}x{} (gpu={})",
             stage, surfaceW, surfaceH, nw, nh, winW, winH, g_gpu ? "ready" : "null");
  }
}

std::thread s_emuThread;
std::atomic<bool> s_running{false};

// Convert Java UTF-16 jstring to standard UTF-8 (avoiding JNI Modified UTF-8 / CESU-8 issues
// for supplementary characters and ensuring clean UTF-8 paths for Japanese/Unicode filenames).
std::string JStringToStd(JNIEnv* env, jstring str)
{
  if (!str)
    return {};
  const jsize len = env->GetStringLength(str);
  if (len <= 0)
    return {};
  const jchar* chars = env->GetStringChars(str, nullptr);
  if (!chars)
    return {};

  std::string out;
  out.reserve(static_cast<size_t>(len) * 3);
  for (jsize i = 0; i < len; ++i)
  {
    uint32_t cp = chars[i];
    if (cp >= 0xD800 && cp <= 0xDBFF && (i + 1) < len)
    {
      const uint32_t low = chars[i + 1];
      if (low >= 0xDC00 && low <= 0xDFFF)
      {
        cp = 0x10000 + (((cp - 0xD800) << 10) | (low - 0xDC00));
        ++i;
      }
    }
    if (cp <= 0x7F)
    {
      out.push_back(static_cast<char>(cp));
    }
    else if (cp <= 0x7FF)
    {
      out.push_back(static_cast<char>(0xC0 | ((cp >> 6) & 0x1F)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
    else if (cp <= 0xFFFF)
    {
      out.push_back(static_cast<char>(0xE0 | ((cp >> 12) & 0x0F)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
    else
    {
      out.push_back(static_cast<char>(0xF0 | ((cp >> 18) & 0x07)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
  }
  env->ReleaseStringChars(str, chars);
  return out;
}
} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeInit(
    JNIEnv* env,
    jobject /* thiz */,
    jstring homeDir,
    jstring biosDir,
    jstring savesDir,
    jstring statesDir,
    jstring resourcesDir,
    jstring logFilePath,
    jboolean fastCpuEnabled,
    jboolean useHardwareRenderer,
    jint resolutionScale,
    jboolean pgxpEnabled,
    jstring textureFilter,
    jboolean trueColorEnabled,
    jboolean widescreenHackEnabled,
    jstring aspectRatio)
{
  std::lock_guard<std::mutex> lock(s_stateMutex);

  // Enable ARM64 NEON SIMD software rasterizer instead of upstream's Scalar default.
  setenv("SW_USE_ISA", "SIMD", 1);

  const std::string logPath = JStringToStd(env, logFilePath);
  if (!logPath.empty())
  {
    AndroidDuckLog::SetLogFilePath(logPath);
  }

  const std::string home = JStringToStd(env, homeDir);
  const std::string bios = JStringToStd(env, biosDir);
  const std::string saves = JStringToStd(env, savesDir);
  const std::string states = JStringToStd(env, statesDir);
  const std::string resources = JStringToStd(env, resourcesDir);

  if (home.empty() || bios.empty() || saves.empty() || states.empty() || resources.empty())
  {
    AndroidDuckHost::SetLastError("DuckStation initialization directories are invalid.");
    return JNI_FALSE;
  }

  s_requestedHardwareRenderer = (useHardwareRenderer == JNI_TRUE);
  s_resolutionScale = ClampResolutionScale(static_cast<int>(resolutionScale));
  const bool reqPgxp = (pgxpEnabled == JNI_TRUE);
  const std::string reqTexFilter = JStringToStd(env, textureFilter);
  const bool reqTrueColor = (trueColorEnabled == JNI_TRUE);
  const bool reqWidescreen = (widescreenHackEnabled == JNI_TRUE);
  const std::string reqAspectRatio = JStringToStd(env, aspectRatio);
  s_fallbackReason.clear();
  s_usingHardwareRenderer.store(false, std::memory_order_release);

  INFO_LOG("[BootStage] nativeInit: fastCpuEnabled={} renderer={} resScale={}x home={} bios={} saves={} states={}",
           fastCpuEnabled == JNI_TRUE ? "true" : "false",
           s_requestedHardwareRenderer ? "OpenGL" : "Software",
           s_resolutionScale, home, bios, saves, states);

  if (!s_processStarted)
  {
    INFO_LOG("[BootStage] Calling System::Internal::ProcessStartup");
    Error startupErr;
    if (!System::Internal::ProcessStartup(&startupErr))
    {
      AndroidDuckHost::SetLastError(std::string("DuckStation process startup failed: ") + startupErr.GetDescription());
      return JNI_FALSE;
    }
    s_processStarted = true;
    INFO_LOG("[BootStage] System::Internal::ProcessStartup succeeded");
  }

  EmuFolders::AppRoot = home;
  EmuFolders::DataRoot = home;
  EmuFolders::Resources = resources;
  EmuFolders::Bios = bios;
  EmuFolders::MemoryCards = saves;
  EmuFolders::SaveStates = states;

  if (!s_settingsInterface)
  {
    s_settingsInterface = std::make_unique<MemorySettingsInterface>();
    Host::Internal::SetBaseSettingsLayer(s_settingsInterface.get());
  }
  else
  {
    s_settingsInterface->Clear();
  }

  SettingsInterface& si = *s_settingsInterface;
  g_settings.Save(si, false);

  const CPUExecutionMode cpuMode =
    (fastCpuEnabled == JNI_TRUE) ? CPUExecutionMode::Recompiler : CPUExecutionMode::CachedInterpreter;
  const CPUFastmemMode fastmemMode =
    (fastCpuEnabled == JNI_TRUE) ? CPUFastmemMode::MMap : CPUFastmemMode::Disabled;

  const GPURenderer targetRenderer = s_requestedHardwareRenderer ? GPURenderer::HardwareOpenGL : GPURenderer::Software;
  si.SetStringValue("GPU", "Renderer", Settings::GetRendererName(targetRenderer));
  ApplyQualitySettingsToInterface(
      si,
      s_requestedHardwareRenderer,
      s_resolutionScale,
      reqPgxp,
      reqTexFilter,
      reqTrueColor,
      reqWidescreen,
      reqAspectRatio);
  si.SetBoolValue("GPU", "DisableShaderCache", true);
  si.SetBoolValue("Display", "VSync", true);
  si.SetBoolValue("Display", "ShowOSDMessages", false);
  si.SetStringValue("CPU", "ExecutionMode", Settings::GetCPUExecutionModeName(cpuMode));
  si.SetStringValue("CPU", "FastmemMode", Settings::GetCPUFastmemModeName(fastmemMode));

  si.SetStringValue("Pad1", "Type", Controller::GetControllerInfo(ControllerType::DigitalController)->name);
  si.SetStringValue("Pad2", "Type", Controller::GetControllerInfo(ControllerType::None)->name);

  si.SetStringValue("MemoryCards", "Card1Type", Settings::GetMemoryCardTypeName(MemoryCardType::PerGameTitle));
  si.SetStringValue("MemoryCards", "Card2Type", Settings::GetMemoryCardTypeName(MemoryCardType::None));
  si.SetBoolValue("MemoryCards", "UsePlaylistTitle", true);

  si.SetStringValue("ControllerPorts", "MultitapMode", Settings::GetMultitapModeName(MultitapMode::Disabled));
  si.SetStringValue("Audio", "Backend", AudioStream::GetBackendName(AudioBackend::AAudio));
  si.SetStringValue("Audio", "StretchMode", AudioStream::GetStretchModeName(AudioStretchMode::Resample));
  si.SetIntValue("Audio", "FastForwardVolume", 100);
  si.SetBoolValue("BIOS", "PatchFastBoot", false);

  si.SetStringValue("BIOS", "SearchDirectory", bios.c_str());
  si.SetStringValue("Folders", "MemoryCards", saves.c_str());
  si.SetStringValue("Folders", "SaveStates", states.c_str());

  for (u32 i = 0; i < static_cast<u32>(InputSourceType::Count); i++)
    si.SetBoolValue("InputSources", InputManager::InputSourceToString(static_cast<InputSourceType>(i)), false);

  EmuFolders::LoadConfig(si);
  EmuFolders::Bios = bios;
  EmuFolders::MemoryCards = saves;
  EmuFolders::SaveStates = states;
  EmuFolders::Resources = resources;
  EmuFolders::EnsureFoldersExist();

  g_settings.Load(si, si);
  if (s_requestedHardwareRenderer)
  {
    g_settings.gpu_resolution_scale = static_cast<u32>(s_resolutionScale);
  }
  g_settings.memory_card_types[0] = MemoryCardType::PerGameTitle;
  g_settings.memory_card_types[1] = MemoryCardType::None;
  g_settings.memory_card_use_playlist_title = true;

  INFO_LOG("[BootStage] Initialized: cpuMode={} fastmem={} bios={} saves={}",
           Settings::GetCPUExecutionModeName(g_settings.cpu_execution_mode),
           Settings::GetCPUFastmemModeName(g_settings.cpu_fastmem_mode),
           bios, saves);
  return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeUpdateQualitySettings(
    JNIEnv* env,
    jobject /* thiz */,
    jint resolutionScale,
    jboolean pgxpEnabled,
    jstring textureFilter,
    jboolean trueColorEnabled,
    jboolean widescreenHackEnabled,
    jstring aspectRatio)
{
  if (!s_running.load(std::memory_order_acquire) ||
      !s_usingHardwareRenderer.load(std::memory_order_acquire))
  {
    return JNI_FALSE;
  }

  const int clampedScale = ClampResolutionScale(static_cast<int>(resolutionScale));
  const bool reqPgxp = (pgxpEnabled == JNI_TRUE);
  const std::string reqTexFilter = JStringToStd(env, textureFilter);
  const bool reqTrueColor = (trueColorEnabled == JNI_TRUE);
  const bool reqWidescreen = (widescreenHackEnabled == JNI_TRUE);
  const std::string reqAspectRatio = JStringToStd(env, aspectRatio);

  bool applied = false;
  AndroidDuckHost::RunOnCPUThreadBlocking([&]() {
    if (!s_settingsInterface || System::GetState() == System::State::Shutdown)
      return;

    s_resolutionScale = clampedScale;
    ApplyQualitySettingsToInterface(
        *s_settingsInterface,
        true,
        clampedScale,
        reqPgxp,
        reqTexFilter,
        reqTrueColor,
        reqWidescreen,
        reqAspectRatio);
    System::ApplySettings(false);
    u32 pw = 0;
    u32 ph = 0;
    AndroidDuckHost::GetPendingWindowSize(pw, ph);
    if (g_gpu_device && pw > 0 && ph > 0 &&
        (g_gpu_device->GetWindowWidth() != pw || g_gpu_device->GetWindowHeight() != ph))
    {
      Host::ResizeDisplayWindow(static_cast<s32>(pw), static_cast<s32>(ph), 1.0f);
    }
    if (System::IsValid() && System::IsPaused())
      System::InvalidateDisplay();
    LogDisplayGeometry("updateQualitySettings", pw, ph);
    applied = true;
  });
  return applied ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeSetSurface(
    JNIEnv* env,
    jobject /* thiz */,
    jobject surface,
    jint width,
    jint height)
{
  ANativeWindow* oldWindow = nullptr;
  ANativeWindow* newWindow = nullptr;
  u32 w = (width > 0) ? static_cast<u32>(width) : 0u;
  u32 h = (height > 0) ? static_cast<u32>(height) : 0u;
  bool isHwRunning = false;
  bool isSameHwWindow = false;
  bool isSwRunning = false;

  if (surface != nullptr)
  {
    newWindow = ANativeWindow_fromSurface(env, surface);
    if (newWindow != nullptr)
    {
      const int32_t nw = ANativeWindow_getWidth(newWindow);
      const int32_t nh = ANativeWindow_getHeight(newWindow);
      if (w == 0 && nw > 0)
        w = static_cast<u32>(nw);
      if (h == 0 && nh > 0)
        h = static_cast<u32>(nh);
    }
  }

  {
    std::lock_guard<std::mutex> lock(s_stateMutex);
    oldWindow = s_pendingWindow;
    s_pendingWindow = newWindow;
    AndroidDuckHost::SetPendingWindow(newWindow);
    AndroidDuckHost::SetPendingWindowSize(w, h);

    if (s_gpuDeviceRaw != nullptr)
    {
      s_gpuDeviceRaw->SetWindow(newWindow);
      if (w > 0 && h > 0)
        s_gpuDeviceRaw->ResizeWindow(static_cast<s32>(w), static_cast<s32>(h), 1.0f);
      isSwRunning = true;
    }
    else if (s_usingHardwareRenderer.load(std::memory_order_acquire))
    {
      isHwRunning = true;
      isSameHwWindow = (newWindow != nullptr && newWindow == s_activeHardwareWindow);
      if (newWindow != nullptr)
        s_activeHardwareWindow = newWindow;
      else
        s_activeHardwareWindow = nullptr;
    }
  }

  if (isSwRunning)
  {
    INFO_LOG("[DisplayRect] surfaceChanged(software): surface={}x{}", w, h);
  }

  if (isHwRunning)
  {
    if (newWindow == nullptr)
    {
      AndroidDuckHost::RunOnCPUThreadBlocking([]() {
        if (g_gpu_device)
          g_gpu_device->DestroySurface();
      });
    }
    else if (isSameHwWindow)
    {
      Host::RunOnCPUThread([w, h]() {
        if (!g_gpu_device)
          return;
        if (g_gpu_device->HasSurface())
        {
          if (w > 0 && h > 0)
            Host::ResizeDisplayWindow(static_cast<s32>(w), static_cast<s32>(h), 1.0f);
          if (g_gpu && System::IsValid())
            System::InvalidateDisplay();
        }
        else
        {
          Host::UpdateDisplayWindow();
          if (w > 0 && h > 0 &&
              (g_gpu_device->GetWindowWidth() != w || g_gpu_device->GetWindowHeight() != h))
          {
            Host::ResizeDisplayWindow(static_cast<s32>(w), static_cast<s32>(h), 1.0f);
          }
        }
        LogDisplayGeometry("surfaceChanged(sameWindow)", w, h);
      });
    }
    else
    {
      Host::RunOnCPUThread([w, h]() {
        if (!g_gpu_device)
          return;
        Host::UpdateDisplayWindow();
        if (w > 0 && h > 0 &&
            (g_gpu_device->GetWindowWidth() != w || g_gpu_device->GetWindowHeight() != h))
        {
          Host::ResizeDisplayWindow(static_cast<s32>(w), static_cast<s32>(h), 1.0f);
        }
        LogDisplayGeometry("surfaceChanged(newWindow)", w, h);
      });
    }
  }

  if (oldWindow != nullptr)
  {
    ANativeWindow_release(oldWindow);
  }
}

JNIEXPORT jboolean JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeStart(
    JNIEnv* env,
    jobject /* thiz */,
    jstring romPath)
{
  const std::string path = JStringToStd(env, romPath);
  if (path.empty())
  {
    AndroidDuckHost::SetLastError("ROM path is empty.");
    return JNI_FALSE;
  }

  INFO_LOG("[BootStage] nativeStart: romPath={}", path);
  AndroidDuckLog::ClearLastShaderError();
  if (!FileSystem::FileExists(path.c_str()))
  {
    AndroidDuckHost::SetLastError(std::string("ROM file not found: ") + path);
    return JNI_FALSE;
  }

  if (s_emuThread.joinable())
  {
    System::ShutdownSystem(false);
    s_emuThread.join();
  }
  AndroidDuckHost::ClearCpuQueue();

  std::mutex bootMutex;
  std::condition_variable bootCv;
  bool bootDone = false;
  bool bootSuccess = false;

  s_emuThread = std::thread([path, &bootMutex, &bootCv, &bootDone, &bootSuccess]() {
    // Configure an alternate signal stack for the CPU thread so SA_ONSTACK
    // SIGSEGV/SIGBUS handlers (PageFaultHandler and chained crash handlers)
    // always have dedicated stack space even if the thread stack is deep.
    constexpr size_t kAltStackSize = 64 * 1024;
    auto altStackBuf = std::make_unique<u8[]>(kAltStackSize);
    stack_t altStack{};
    stack_t prevAltStack{};
    altStack.ss_sp = altStackBuf.get();
    altStack.ss_size = kAltStackSize;
    altStack.ss_flags = 0;
    const bool altStackInstalled = (sigaltstack(&altStack, &prevAltStack) == 0);
    struct AltStackGuard
    {
      bool active;
      stack_t prev;
      ~AltStackGuard()
      {
        if (!active)
          return;
        if (sigaltstack(&prev, nullptr) != 0)
        {
          stack_t disable{};
          disable.ss_flags = SS_DISABLE;
          sigaltstack(&disable, nullptr);
        }
      }
    } altStackGuard{altStackInstalled, prevAltStack};

    bool useHardware = false;
    {
      std::lock_guard<std::mutex> lock(s_stateMutex);
      Error devErr;
      if (s_requestedHardwareRenderer)
      {
        INFO_LOG("[BootStage] Creating GPU device (OpenGL ES 3)");
        if (Host::CreateGPUDevice(RenderAPI::OpenGL, &devErr))
        {
          useHardware = true;
          s_usingHardwareRenderer.store(true, std::memory_order_release);
          s_activeHardwareWindow = AndroidDuckHost::GetPendingWindow();
          INFO_LOG("[BootStage] OpenGL ES 3 initialized: {}", g_gpu_device->GetDriverInfo());
        }
        else
        {
          s_fallbackReason = fmt::format("OpenGL ES 3 初期化失敗: {}", devErr.GetDescription());
          ERROR_LOG("[BootStage] {}, falling back to AndroidSoftwareGPUDevice", s_fallbackReason);
          devErr.Clear();
          g_settings.gpu_renderer = GPURenderer::Software;
        }
      }

      if (!useHardware)
      {
        INFO_LOG("[BootStage] Creating GPU device (AndroidSoftwareGPUDevice)");
        auto dev = std::make_unique<AndroidSoftwareGPUDevice>();
        if (!dev->Create("", "", 0, false, GPUVSyncMode::FIFO, true, false, std::nullopt, {}, &devErr))
        {
          AndroidDuckHost::SetLastError(std::string("描画の準備に失敗しました: ") + devErr.GetDescription());
          std::lock_guard<std::mutex> bl(bootMutex);
          bootDone = true;
          bootSuccess = false;
          bootCv.notify_one();
          return;
        }
        if (s_pendingWindow != nullptr)
          dev->SetWindow(s_pendingWindow);
        s_gpuDeviceRaw = dev.get();
        g_gpu_device = std::move(dev);

        if (!ImGuiManager::Initialize(1.0f, false, &devErr))
        {
          AndroidDuckHost::SetLastError(std::string("ImGui の初期化に失敗しました: ") + devErr.GetDescription());
          s_gpuDeviceRaw = nullptr;
          g_gpu_device.reset();
          std::lock_guard<std::mutex> bl(bootMutex);
          bootDone = true;
          bootSuccess = false;
          bootCv.notify_one();
          return;
        }
      }
    }

    INFO_LOG("[BootStage] Calling System::Internal::CPUThreadInitialize");
    Error threadErr;
    if (!System::Internal::CPUThreadInitialize(&threadErr))
    {
      AndroidDuckHost::SetLastError(std::string("CPU スレッドの初期化に失敗しました: ") + threadErr.GetDescription());
      {
        std::lock_guard<std::mutex> lock(s_stateMutex);
        if (s_gpuDeviceRaw != nullptr)
        {
          ImGuiManager::Shutdown();
          s_gpuDeviceRaw = nullptr;
          g_gpu_device.reset();
        }
        else
        {
          Host::ReleaseGPUDevice();
        }
        s_usingHardwareRenderer.store(false, std::memory_order_release);
        s_activeHardwareWindow = nullptr;
      }
      {
        std::lock_guard<std::mutex> bl(bootMutex);
        bootDone = true;
        bootSuccess = false;
        bootCv.notify_one();
      }
      return;
    }

    INFO_LOG("[BootStage] System::Internal::CPUThreadInitialize succeeded");
    INFO_LOG("[BootStage] Calling System::BootSystem (BIOS / Disc / Audio)");
    SystemBootParameters params(path);
    params.force_software_renderer = !useHardware;
    params.load_image_to_ram = false;

    Error bootErr;
    const bool ok = System::BootSystem(std::move(params), &bootErr);
    if (!ok)
    {
      AndroidDuckHost::SetLastError(std::string(bootErr.GetDescription()));
      System::Internal::CPUThreadShutdown();
      {
        std::lock_guard<std::mutex> lock(s_stateMutex);
        if (s_gpuDeviceRaw != nullptr)
        {
          ImGuiManager::Shutdown();
          s_gpuDeviceRaw = nullptr;
          g_gpu_device.reset();
        }
        else
        {
          Host::ReleaseGPUDevice();
        }
        s_usingHardwareRenderer.store(false, std::memory_order_release);
        s_activeHardwareWindow = nullptr;
      }
      {
        std::lock_guard<std::mutex> bl(bootMutex);
        bootDone = true;
        bootSuccess = false;
        bootCv.notify_one();
      }
      return;
    }

    if (useHardware && (!g_gpu || !g_gpu->IsHardwareRenderer()))
    {
      std::lock_guard<std::mutex> lock(s_stateMutex);
      s_usingHardwareRenderer.store(false, std::memory_order_release);
      if (s_fallbackReason.empty())
      {
        const std::string shaderErr = AndroidDuckLog::GetLastShaderError();
        if (!shaderErr.empty())
        {
          s_fallbackReason = fmt::format(
              "Hardware GPU renderer failed during System::BootSystem; fell back to Software renderer:\n{}",
              shaderErr);
        }
        else
        {
          s_fallbackReason = "Hardware GPU renderer failed during System::BootSystem; fell back to Software renderer";
        }
      }
      ERROR_LOG("[BootStage] {}", s_fallbackReason);
    }

    INFO_LOG("[BootStage] System::BootSystem succeeded, entering System::Execute (cpuMode={} fastmem={} renderer={} resScale={}x)",
             Settings::GetCPUExecutionModeName(g_settings.cpu_execution_mode),
             Settings::GetCPUFastmemModeName(g_settings.cpu_fastmem_mode),
             (g_gpu && g_gpu->IsHardwareRenderer()) ? "Hardware(OpenGLES3)" : "Software",
             g_settings.gpu_resolution_scale);
    {
      u32 pw = 0;
      u32 ph = 0;
      AndroidDuckHost::GetPendingWindowSize(pw, ph);
      if (g_gpu_device && pw > 0 && ph > 0 &&
          (g_gpu_device->GetWindowWidth() != pw || g_gpu_device->GetWindowHeight() != ph))
      {
        Host::ResizeDisplayWindow(static_cast<s32>(pw), static_cast<s32>(ph), 1.0f);
      }
      LogDisplayGeometry("boot", pw, ph);
    }
    s_running.store(true, std::memory_order_release);
    {
      std::lock_guard<std::mutex> bl(bootMutex);
      bootDone = true;
      bootSuccess = true;
      bootCv.notify_one();
    }

    while (System::GetState() != System::State::Shutdown)
    {
      const System::State st = System::GetState();
      if (st == System::State::Running || st == System::State::Stopping)
      {
        System::Execute();
      }
      else
      {
        AndroidDuckHost::WaitForCpuQueue(16);
        Host::PumpMessagesOnCPUThread();
      }
    }

    INFO_LOG("[BootStage] System loop finished, shutting down");
    s_running.store(false, std::memory_order_release);
    System::Internal::CPUThreadShutdown();
    {
      std::lock_guard<std::mutex> lock(s_stateMutex);
      if (s_gpuDeviceRaw != nullptr)
      {
        ImGuiManager::Shutdown();
        s_gpuDeviceRaw = nullptr;
        g_gpu_device.reset();
      }
      else
      {
        Host::ReleaseGPUDevice();
      }
      s_usingHardwareRenderer.store(false, std::memory_order_release);
      s_activeHardwareWindow = nullptr;
    }
  });

  {
    std::unique_lock<std::mutex> bl(bootMutex);
    bootCv.wait(bl, [&bootDone]() { return bootDone; });
  }

  if (!bootSuccess && s_emuThread.joinable())
  {
    s_emuThread.join();
  }
  return bootSuccess ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeStop(
    JNIEnv* /* env */,
    jobject /* thiz */)
{
  if (s_running.load(std::memory_order_acquire))
  {
    Host::RunOnCPUThread([]() {
      System::ShutdownSystem(false);
    });
  }
  if (s_emuThread.joinable())
  {
    s_emuThread.join();
  }
  AndroidDuckHost::ClearCpuQueue();
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeReset(
    JNIEnv* /* env */,
    jobject /* thiz */)
{
  if (!s_running.load(std::memory_order_acquire))
    return;
  Host::RunOnCPUThread([]() {
    if (System::IsValid())
      System::ResetSystem();
  });
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativePause(
    JNIEnv* /* env */,
    jobject /* thiz */)
{
  if (!s_running.load(std::memory_order_acquire))
    return;
  Host::RunOnCPUThread([]() {
    if (System::IsValid())
      System::PauseSystem(true);
  });
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeResume(
    JNIEnv* /* env */,
    jobject /* thiz */)
{
  if (!s_running.load(std::memory_order_acquire))
    return;
  Host::RunOnCPUThread([]() {
    if (System::IsValid())
      System::PauseSystem(false);
  });
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeSetKeyState(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint port,
    jint buttonIndex,
    jboolean pressed)
{
  if (!s_running.load(std::memory_order_acquire) || port < 0 || port >= 2 || buttonIndex < 0)
    return;
  const float val = pressed ? 1.0f : 0.0f;
  Host::RunOnCPUThread([port, buttonIndex, val]() {
    if (!System::IsValid())
      return;
    if (Controller* ctrl = System::GetController(static_cast<u32>(port)))
      ctrl->SetBindState(static_cast<u32>(buttonIndex), val);
  });
}

JNIEXPORT jfloat JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetActualFps(
    JNIEnv* /* env */,
    jobject /* thiz */)
{
  std::lock_guard<std::mutex> lock(s_stateMutex);
  if (s_gpuDeviceRaw != nullptr)
    return s_gpuDeviceRaw->GetActualFps();
  if (s_running.load(std::memory_order_acquire))
    return System::GetVPS();
  return 0.0f;
}

JNIEXPORT jfloat JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetEmulationSpeed(
    JNIEnv* /* env */,
    jobject /* thiz */)
{
  if (s_running.load(std::memory_order_acquire))
    return System::GetEmulationSpeed();
  return 0.0f;
}

JNIEXPORT jstring JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetRendererFallbackReason(
    JNIEnv* env,
    jobject /* thiz */)
{
  std::lock_guard<std::mutex> lock(s_stateMutex);
  return env->NewStringUTF(s_fallbackReason.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeIsUsingHardwareRenderer(
    JNIEnv* /* env */,
    jobject /* thiz */)
{
  return s_usingHardwareRenderer.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetLastError(
    JNIEnv* env,
    jobject /* thiz */)
{
  const std::string err = AndroidDuckHost::GetLastError();
  return env->NewStringUTF(err.c_str());
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeSetSpeed(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint multiplier)
{
  if (!s_running.load(std::memory_order_acquire))
    return;
  const int clamped = (multiplier <= 1) ? 1 : (multiplier > 8 ? 8 : multiplier);
  Host::RunOnCPUThread([clamped]() {
    if (!System::IsValid())
      return;
    if (clamped <= 1)
    {
      g_settings.fast_forward_speed = 0.0f;
      System::SetFastForwardEnabled(false);
    }
    else
    {
      g_settings.fast_forward_speed = static_cast<float>(clamped);
      System::SetFastForwardEnabled(true);
    }
  });
}

JNIEXPORT jstring JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetStatePath(
    JNIEnv* env,
    jobject /* thiz */,
    jint slot)
{
  if (!s_running.load(std::memory_order_acquire) || slot < 1 || slot > 10)
    return nullptr;

  std::string outPath;
  AndroidDuckHost::RunOnCPUThreadBlocking([&]() {
    if (!System::IsValid())
      return;
    const std::string& serial = System::GetGameSerial();
    if (!serial.empty())
    {
      outPath = System::GetGameSaveStateFileName(serial, static_cast<s32>(slot));
      return;
    }
    const std::string& discPath = System::GetDiscPath();
    if (!discPath.empty())
    {
      const std::string stem = Path::SanitizeFileName(Path::GetFileTitle(discPath));
      if (!stem.empty())
      {
        outPath = Path::Combine(EmuFolders::SaveStates, fmt::format("{}_{}.sav", stem, slot));
        return;
      }
    }
    outPath = System::GetGlobalSaveStateFileName(static_cast<s32>(slot));
  });

  if (outPath.empty())
    return nullptr;
  return env->NewStringUTF(outPath.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeSaveState(
    JNIEnv* env,
    jobject /* thiz */,
    jstring statePath)
{
  if (!s_running.load(std::memory_order_acquire))
    return JNI_FALSE;
  const std::string path = JStringToStd(env, statePath);
  if (path.empty())
    return JNI_FALSE;

  bool ok = false;
  std::string errMsg;
  AndroidDuckHost::RunOnCPUThreadBlocking([&]() {
    if (!System::IsValid())
    {
      errMsg = "System is not running.";
      return;
    }
    const bool wasPaused = System::IsPaused();
    if (!wasPaused)
      System::PauseSystem(true);

    Error err;
    ok = System::SaveState(path.c_str(), &err, false);
    if (!ok)
      errMsg = err.GetDescription();

    if (!wasPaused)
      System::PauseSystem(false);
  });

  if (!ok && !errMsg.empty())
    AndroidDuckHost::SetLastError(std::move(errMsg));
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeLoadState(
    JNIEnv* env,
    jobject /* thiz */,
    jstring statePath)
{
  if (!s_running.load(std::memory_order_acquire))
    return JNI_FALSE;
  const std::string path = JStringToStd(env, statePath);
  if (path.empty())
    return JNI_FALSE;

  bool ok = false;
  std::string errMsg;
  AndroidDuckHost::RunOnCPUThreadBlocking([&]() {
    if (!System::IsValid())
    {
      errMsg = "System is not running.";
      return;
    }
    const bool wasPaused = System::IsPaused();
    if (!wasPaused)
      System::PauseSystem(true);

    Error err;
    ok = System::LoadState(path.c_str(), &err, false);
    if (!ok)
      errMsg = err.GetDescription();

    if (!wasPaused)
      System::PauseSystem(false);
  });

  if (!ok && !errMsg.empty())
    AndroidDuckHost::SetLastError(std::move(errMsg));
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jintArray JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetStateThumbnail(
    JNIEnv* env,
    jobject /* thiz */,
    jstring statePath)
{
  const std::string path = JStringToStd(env, statePath);
  if (path.empty() || !FileSystem::FileExists(path.c_str()))
    return nullptr;

  auto info = System::GetExtendedSaveStateInfo(path.c_str());
  if (!info.has_value())
    return nullptr;

  const u32 w = info->screenshot.GetWidth();
  const u32 h = info->screenshot.GetHeight();
  const u32* pixels = info->screenshot.GetPixels();
  if (w == 0 || h == 0 || !pixels)
    return nullptr;

  const size_t pixelCount = static_cast<size_t>(w) * static_cast<size_t>(h);
  std::vector<jint> out(2 + pixelCount);
  out[0] = static_cast<jint>(w);
  out[1] = static_cast<jint>(h);
  for (size_t i = 0; i < pixelCount; ++i)
  {
    const u32 rgba = pixels[i];
    const u32 argb = (rgba & 0xFF00FF00u) | ((rgba & 0x00FF0000u) >> 16) | ((rgba & 0x000000FFu) << 16);
    out[2 + i] = static_cast<jint>(argb);
  }

  jintArray arr = env->NewIntArray(static_cast<jsize>(out.size()));
  if (!arr)
    return nullptr;
  env->SetIntArrayRegion(arr, 0, static_cast<jsize>(out.size()), out.data());
  return arr;
}

JNIEXPORT jint JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetDiscCount(
    JNIEnv* /* env */,
    jobject /* thiz */)
{
  if (!s_running.load(std::memory_order_acquire))
    return 0;
  jint count = 0;
  AndroidDuckHost::RunOnCPUThreadBlocking([&]() {
    if (System::IsValid() && System::HasMediaSubImages())
      count = static_cast<jint>(System::GetMediaSubImageCount());
    else if (System::IsValid() && System::HasMedia())
      count = 1;
  });
  return count;
}

JNIEXPORT jint JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetCurrentDiscIndex(
    JNIEnv* /* env */,
    jobject /* thiz */)
{
  if (!s_running.load(std::memory_order_acquire))
    return 0;
  jint index = 0;
  AndroidDuckHost::RunOnCPUThreadBlocking([&]() {
    if (System::IsValid() && System::HasMediaSubImages())
      index = static_cast<jint>(System::GetMediaSubImageIndex());
  });
  return index;
}

JNIEXPORT jstring JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetDiscTitle(
    JNIEnv* env,
    jobject /* thiz */,
    jint index)
{
  if (!s_running.load(std::memory_order_acquire) || index < 0)
    return nullptr;
  std::string title;
  AndroidDuckHost::RunOnCPUThreadBlocking([&]() {
    if (System::IsValid() && System::HasMediaSubImages())
      title = System::GetMediaSubImageTitle(static_cast<u32>(index));
  });
  if (title.empty())
    return nullptr;
  return env->NewStringUTF(title.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeSwitchDisc(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint index)
{
  if (!s_running.load(std::memory_order_acquire) || index < 0)
    return JNI_FALSE;
  bool ok = false;
  AndroidDuckHost::RunOnCPUThreadBlocking([&]() {
    if (System::IsValid() && System::HasMediaSubImages())
      ok = System::SwitchMediaSubImage(static_cast<u32>(index));
  });
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetDiscTrackWarning(
    JNIEnv* env,
    jobject /* thiz */)
{
  return env->NewStringUTF(AndroidDuckLog::GetDiscTrackWarning().c_str());
}

} // extern "C"
