#include <jni.h>
#include <android/native_window_jni.h>
#include <memory>
#include <mutex>
#include <string>

#include "Core/Shared/Emulator.h"
#include "Core/Shared/EmuSettings.h"
#include "Core/Shared/KeyManager.h"
#include "Core/Shared/SettingTypes.h"
#include "Utilities/FolderUtilities.h"
#include "Utilities/VirtualFile.h"

#include "AndroidRenderingDevice.h"
#include "AndroidAudioDevice.h"
#include "AndroidKeyManager.h"

namespace {
std::mutex g_emuMutex;
std::unique_ptr<Emulator> g_emu;
std::unique_ptr<AndroidRenderingDevice> g_renderer;
std::unique_ptr<AndroidAudioDevice> g_audio;
std::unique_ptr<AndroidKeyManager> g_keyManager;

KeyMapping BuildPortMapping(int port) {
    KeyMapping km{};
    km.A = AndroidKeyManager::EncodeScanCode(port, AndroidKeyManager::BTN_A);
    km.B = AndroidKeyManager::EncodeScanCode(port, AndroidKeyManager::BTN_B);
    km.Select = AndroidKeyManager::EncodeScanCode(port, AndroidKeyManager::BTN_SELECT);
    km.Start = AndroidKeyManager::EncodeScanCode(port, AndroidKeyManager::BTN_START);
    km.Up = AndroidKeyManager::EncodeScanCode(port, AndroidKeyManager::BTN_UP);
    km.Down = AndroidKeyManager::EncodeScanCode(port, AndroidKeyManager::BTN_DOWN);
    km.Left = AndroidKeyManager::EncodeScanCode(port, AndroidKeyManager::BTN_LEFT);
    km.Right = AndroidKeyManager::EncodeScanCode(port, AndroidKeyManager::BTN_RIGHT);
    return km;
}

void ConfigureDefaultSettings(Emulator* emu) {
    EmuSettings* settings = emu->GetSettings();

    VideoConfig videoCfg = settings->GetVideoConfig();
    videoCfg.VideoFilter = VideoFilterType::None;
    videoCfg.AspectRatio = VideoAspectRatio::NoStretching;
    videoCfg.UseBilinearInterpolation = false;
    settings->SetVideoConfig(videoCfg);

    AudioConfig audioCfg = settings->GetAudioConfig();
    audioCfg.EnableAudio = true;
    audioCfg.MasterVolume = 100;
    audioCfg.SampleRate = 48000;
    settings->SetAudioConfig(audioCfg);

    EmulationConfig emuCfg = settings->GetEmulationConfig();
    emuCfg.EmulationSpeed = 100;
    emuCfg.RunAheadFrames = 0;
    settings->SetEmulationConfig(emuCfg);

    NesConfig nesCfg = settings->GetNesConfig();
    nesCfg.AutoConfigureInput = false;
    nesCfg.EnableHdPacks = false;
    nesCfg.Port1.Type = ControllerType::NesController;
    nesCfg.Port1.Keys.Mapping1 = BuildPortMapping(0);
    nesCfg.Port2.Type = ControllerType::NesController;
    nesCfg.Port2.Keys.Mapping1 = BuildPortMapping(1);
    settings->SetNesConfig(nesCfg);
}
} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeInit(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring homeDir,
    jstring saveDir
) {
    std::lock_guard<std::mutex> lock(g_emuMutex);

    if (homeDir != nullptr) {
        const char* homeChars = env->GetStringUTFChars(homeDir, nullptr);
        if (homeChars != nullptr) {
            FolderUtilities::SetHomeFolder(homeChars);
            env->ReleaseStringUTFChars(homeDir, homeChars);
        }
    }
    if (saveDir != nullptr) {
        const char* saveChars = env->GetStringUTFChars(saveDir, nullptr);
        if (saveChars != nullptr) {
            FolderUtilities::SetFolderOverrides(saveChars, "", "", "");
            env->ReleaseStringUTFChars(saveDir, saveChars);
        }
    }

    if (!g_emu) {
        g_emu = std::make_unique<Emulator>();
        g_emu->Initialize(false);
        KeyManager::SetSettings(g_emu->GetSettings());
    }
    if (!g_renderer) {
        g_renderer = std::make_unique<AndroidRenderingDevice>(g_emu.get());
    }
    if (!g_audio) {
        g_audio = std::make_unique<AndroidAudioDevice>(g_emu.get());
    }
    if (!g_keyManager) {
        g_keyManager = std::make_unique<AndroidKeyManager>();
        KeyManager::RegisterKeyManager(g_keyManager.get());
    }

    ConfigureDefaultSettings(g_emu.get());
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeLoadRom(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring romPath
) {
    std::lock_guard<std::mutex> lock(g_emuMutex);
    if (!g_emu || romPath == nullptr) {
        return JNI_FALSE;
    }

    const char* pathChars = env->GetStringUTFChars(romPath, nullptr);
    if (pathChars == nullptr) {
        return JNI_FALSE;
    }
    std::string pathStr(pathChars);
    env->ReleaseStringUTFChars(romPath, pathChars);

    bool ok = g_emu->LoadRom(VirtualFile(pathStr), VirtualFile());
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeSetSurface(
    JNIEnv* env,
    jobject /*thiz*/,
    jobject surface
) {
    if (!g_renderer) {
        return;
    }
    if (surface == nullptr) {
        g_renderer->SetWindow(nullptr);
        return;
    }
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    g_renderer->SetWindow(window);
    if (window != nullptr) {
        ANativeWindow_release(window);
    }
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeSetKeyState(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jint port,
    jint buttonIndex,
    jboolean pressed
) {
    if (!g_keyManager) {
        return;
    }
    uint16_t scanCode = AndroidKeyManager::EncodeScanCode(port, buttonIndex);
    g_keyManager->SetKeyState(scanCode, pressed == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativePause(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_emuMutex);
    if (g_emu) {
        g_emu->Pause();
    }
    if (g_audio) {
        g_audio->Pause();
    }
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeResume(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_emuMutex);
    if (g_emu) {
        g_emu->Resume();
    }
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeReset(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_emuMutex);
    if (g_emu) {
        g_emu->Reset();
    }
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeSetSpeed(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jint multiplier
) {
    std::lock_guard<std::mutex> lock(g_emuMutex);
    if (!g_emu) {
        return;
    }
    EmulationConfig cfg = g_emu->GetSettings()->GetEmulationConfig();
    cfg.EmulationSpeed = (multiplier <= 1) ? 100 : static_cast<uint32_t>(multiplier * 100);
    g_emu->GetSettings()->SetEmulationConfig(cfg);
}

JNIEXPORT jfloat JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeGetActualFps(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    if (!g_renderer) {
        return 0.0f;
    }
    return g_renderer->GetActualFps();
}

JNIEXPORT jint JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeGetMesenVersion(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_emuMutex);
    if (!g_emu) {
        return 0;
    }
    return static_cast<jint>(g_emu->GetSettings()->GetVersion());
}

JNIEXPORT void JNICALL
Java_com_supportlauncher_mobile_emulator_Mesen2Native_nativeStop(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_emuMutex);
    if (g_renderer) {
        g_renderer->SetWindow(nullptr);
    }
    if (g_emu) {
        g_emu->Stop(false, true, false);
        g_emu->Release();
    }
    KeyManager::RegisterKeyManager(nullptr);
    g_keyManager.reset();
    g_audio.reset();
    g_renderer.reset();
    g_emu.reset();
}

} // extern "C"
