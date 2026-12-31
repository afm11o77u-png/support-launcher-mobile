#include "AndroidSoftwareGPUDevice.h"

#include "core/controller.h"
#include "core/host.h"
#include "core/settings.h"
#include "core/system.h"

#include "util/audio_stream.h"
#include "util/gpu_device.h"
#include "util/input_manager.h"

#include "common/error.h"
#include "common/file_system.h"
#include "common/log.h"
#include "common/memory_settings_interface.h"

#include <android/log.h>
#include <android/native_window_jni.h>
#include <atomic>
#include <condition_variable>
#include <jni.h>
#include <memory>
#include <mutex>
#include <string>
#include <thread>

namespace AndroidDuckHost {
void SetLastError(std::string msg);
std::string GetLastError();
void ClearCpuQueue();
} // namespace AndroidDuckHost

namespace {
std::mutex s_stateMutex;
std::unique_ptr<MemorySettingsInterface> s_settingsInterface;
AndroidSoftwareGPUDevice* s_gpuDeviceRaw = nullptr; // Owned by g_gpu_device while alive
ANativeWindow* s_pendingWindow = nullptr;

std::thread s_emuThread;
std::atomic<bool> s_running{false};

std::string JStringToStd(JNIEnv* env, jstring str)
{
  if (!str)
    return {};
  const char* chars = env->GetStringUTFChars(str, nullptr);
  if (!chars)
    return {};
  std::string out(chars);
  env->ReleaseStringUTFChars(str, chars);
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
    jstring resourcesDir)
{
  std::lock_guard<std::mutex> lock(s_stateMutex);

  const std::string home = JStringToStd(env, homeDir);
  const std::string bios = JStringToStd(env, biosDir);
  const std::string saves = JStringToStd(env, savesDir);
  const std::string resources = JStringToStd(env, resourcesDir);

  if (home.empty() || bios.empty() || saves.empty() || resources.empty())
  {
    AndroidDuckHost::SetLastError("DuckStation initialization directories are invalid.");
    return JNI_FALSE;
  }

  EmuFolders::AppRoot = home;
  EmuFolders::DataRoot = home;
  EmuFolders::Resources = resources;
  EmuFolders::Bios = bios;
  EmuFolders::MemoryCards = saves;

  s_settingsInterface = std::make_unique<MemorySettingsInterface>();
  Host::Internal::SetBaseSettingsLayer(s_settingsInterface.get());

  SettingsInterface& si = *s_settingsInterface;
  g_settings.Save(si, false);

  // Stage 1: Software renderer, AAudio, PerGameTitle memory card matching PC DuckStation defaults.
  si.SetStringValue("GPU", "Renderer", Settings::GetRendererName(GPURenderer::Software));
  si.SetBoolValue("GPU", "DisableShaderCache", true);
  si.SetBoolValue("Display", "VSync", true);
  si.SetBoolValue("Display", "ShowOSDMessages", false);
  si.SetStringValue("CPU", "ExecutionMode", Settings::GetCPUExecutionModeName(CPUExecutionMode::Recompiler));

  si.SetStringValue("Pad1", "Type", Controller::GetControllerInfo(ControllerType::DigitalController)->name);
  si.SetStringValue("Pad2", "Type", Controller::GetControllerInfo(ControllerType::None)->name);

  si.SetStringValue("MemoryCards", "Card1Type", Settings::GetMemoryCardTypeName(MemoryCardType::PerGameTitle));
  si.SetStringValue("MemoryCards", "Card2Type", Settings::GetMemoryCardTypeName(MemoryCardType::None));
  si.SetBoolValue("MemoryCards", "UsePlaylistTitle", true);

  si.SetStringValue("ControllerPorts", "MultitapMode", Settings::GetMultitapModeName(MultitapMode::Disabled));
  si.SetStringValue("Audio", "Backend", AudioStream::GetBackendName(AudioBackend::AAudio));
  si.SetStringValue("Audio", "StretchMode", AudioStream::GetStretchModeName(AudioStretchMode::Off));
  si.SetBoolValue("BIOS", "PatchFastBoot", false);

  si.SetStringValue("BIOS", "SearchDirectory", bios.c_str());
  si.SetStringValue("Folders", "MemoryCards", saves.c_str());

  for (u32 i = 0; i < static_cast<u32>(InputSourceType::Count); i++)
    si.SetBoolValue("InputSources", InputManager::InputSourceToString(static_cast<InputSourceType>(i)), false);

  EmuFolders::LoadConfig(si);
  EmuFolders::Bios = bios;
  EmuFolders::MemoryCards = saves;
  EmuFolders::Resources = resources;
  EmuFolders::EnsureFoldersExist();

  g_settings.Load(si);
  g_settings.bios_search_directory = bios;
  g_settings.memory_card_types[0] = MemoryCardType::PerGameTitle;
  g_settings.memory_card_types[1] = MemoryCardType::None;
  g_settings.memory_card_use_playlist_title = true;

  __android_log_print(ANDROID_LOG_INFO, "DuckStation", "Initialized: bios=%s saves=%s", bios.c_str(), saves.c_str());
  return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeSetSurface(
    JNIEnv* env,
    jobject /* thiz */,
    jobject surface)
{
  std::lock_guard<std::mutex> lock(s_stateMutex);
  if (s_pendingWindow != nullptr)
  {
    ANativeWindow_release(s_pendingWindow);
    s_pendingWindow = nullptr;
  }
  if (surface != nullptr)
  {
    s_pendingWindow = ANativeWindow_fromSurface(env, surface);
  }
  if (s_gpuDeviceRaw != nullptr)
  {
    s_gpuDeviceRaw->SetWindow(s_pendingWindow);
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
    {
      std::lock_guard<std::mutex> lock(s_stateMutex);
      auto dev = std::make_unique<AndroidSoftwareGPUDevice>();
      Error devErr;
      if (!dev->Create("", "", 0, false, GPUVSyncMode::FIFO, true, false, std::nullopt, {}, &devErr))
      {
        AndroidDuckHost::SetLastError(std::string("GPU device init failed: ") + devErr.GetDescription());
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
    }

    SystemBootParameters params(path);
    params.force_software_renderer = true;
    params.load_image_to_ram = false;

    Error bootErr;
    const bool ok = System::BootSystem(std::move(params), &bootErr);
    if (!ok)
    {
      AndroidDuckHost::SetLastError(std::string(bootErr.GetDescription()));
      {
        std::lock_guard<std::mutex> lock(s_stateMutex);
        s_gpuDeviceRaw = nullptr;
        g_gpu_device.reset();
      }
      {
        std::lock_guard<std::mutex> bl(bootMutex);
        bootDone = true;
        bootSuccess = false;
        bootCv.notify_one();
      }
      return;
    }

    s_running.store(true, std::memory_order_release);
    {
      std::lock_guard<std::mutex> bl(bootMutex);
      bootDone = true;
      bootSuccess = true;
      bootCv.notify_one();
    }

    System::Execute();

    s_running.store(false, std::memory_order_release);
    {
      std::lock_guard<std::mutex> lock(s_stateMutex);
      s_gpuDeviceRaw = nullptr;
      g_gpu_device.reset();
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
  return 0.0f;
}

JNIEXPORT jstring JNICALL
Java_com_supportlauncher_mobile_emulator_DuckStationNative_nativeGetLastError(
    JNIEnv* env,
    jobject /* thiz */)
{
  const std::string err = AndroidDuckHost::GetLastError();
  return env->NewStringUTF(err.c_str());
}

} // extern "C"
