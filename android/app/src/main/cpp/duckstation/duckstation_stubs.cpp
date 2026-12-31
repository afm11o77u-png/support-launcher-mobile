#include "common/crash_handler.h"
#include "common/error.h"
#include "core/achievements.h"
#include "core/fullscreen_ui.h"
#include "core/gpu.h"
#include "core/imgui_overlays.h"
#include "util/http_downloader.h"
#include "util/image.h"
#include "util/imgui_fullscreen.h"
#include "util/imgui_manager.h"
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
void CrashSignalHandler(int, siginfo_t*, void*) {}
} // namespace CrashHandler

void GPUDevice::RenderImGui() {}
bool GPUDevice::UpdateImGuiFontTexture() { return true; }
std::unique_ptr<GPUDevice> GPUDevice::CreateDeviceForAPI(RenderAPI api) { (void)api; return nullptr; }
bool GPUDevice::CompileGLSLShaderToVulkanSpv(GPUShaderStage, GPUShaderLanguage, std::string_view, const char*, bool, bool,
                                             DynamicHeapArray<u8>*, Error*) { return false; }

std::unique_ptr<GPU> GPU::CreateHardwareRenderer() { return nullptr; }

namespace ImGuiManager {
void Initialize(float) {}
void Shutdown(bool) {}
void NewFrame() {}
void RenderOSD() {}
void RenderTextOverlays() {}
void RenderDebugWindows() {}
void RenderOverlayWindows() {}
void DestroyOverlayTextures() {}
void AddTextContents(std::string_view, std::string_view) {}
void RequestFontReload() {}
void SetFontPathAndRange(std::string, std::vector<u32>) {}
float GetFontSize() { return 16.0f; }
} // namespace ImGuiManager

namespace ImGuiFullscreen {
bool UpdateLayoutScale() { return false; }
} // namespace ImGuiFullscreen

namespace FullscreenUI {
bool IsInitialized() { return false; }
bool HasActiveWindow() { return false; }
bool Initialize() { return false; }
void Shutdown(bool) {}
void Render() {}
bool ProcessKeyInput(u32, bool) { return false; }
void OnSystemStarted() {}
void OnSystemDestroyed() {}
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
Chain DisplayChain(Config::DISPLAY_CHAIN_SECTION);
Chain InternalChain(Config::INTERNAL_CHAIN_SECTION);
Chain::Chain(const char* section) : m_section(section) {}
Chain::~Chain() = default;
void Chain::UpdateSettings(std::unique_lock<std::mutex>&) {}
void Chain::LoadStages() {}
void Chain::ClearStages() {}
void Chain::DestroyTextures() {}
void Chain::Toggle() {}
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
} // namespace Achievements

std::unique_ptr<MediaCapture> MediaCapture::Create(MediaCaptureBackend, Error* error)
{
  Error::SetStringView(error, "Media capture not supported");
  return nullptr;
}

bool RGBA8Image::LoadFromFile(const char*) { return false; }
bool RGBA8Image::LoadFromBuffer(std::string_view, const void*, size_t) { return false; }
bool RGBA8Image::SaveToFile(const char*, u8) const { return false; }

namespace PlatformMisc {
void SuspendScreensaver(bool) {}
bool PlaySoundAsync(const char*) { return false; }
} // namespace PlatformMisc

std::unique_ptr<HTTPDownloader> HTTPDownloader::Create(std::string) { return nullptr; }
