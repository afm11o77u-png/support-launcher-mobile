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
#include "util/sockets.h"
#include "common/error.h"

#include <memory>

// --- Minimal stubs for unused desktop/UI modules in Stage 1 Android build ---

void GPUDevice::RenderImGui() {}
bool GPUDevice::UpdateImGuiFontTexture() { return true; }
std::unique_ptr<GPUDevice> GPUDevice::CreateDeviceForAPI(RenderAPI api) { (void)api; return nullptr; }
bool GPUDevice::CompileGLSLShaderToVulkanSpv(GPUShaderStage, GPUShaderLanguage, std::string_view, const char*, bool, bool,
                                             DynamicHeapArray<u8>*, Error*) { return false; }

std::unique_ptr<GPU> GPU::CreateHardwareOpenGLRenderer() { return nullptr; }
std::unique_ptr<GPU> GPU::CreateHardwareVulkanRenderer() { return nullptr; }
void GPU::BuildCommonShaderHeader(std::string*, GPUShaderLanguage, bool, bool, bool) {}

namespace ImGuiManager {
void Initialize(float) {}
void Shutdown(bool) {}
void NewFrame() {}
void RenderOSD() {}
void AddTextContents(std::string_view, std::string_view) {}
void RequestFontReload() {}
void SetFontPathAndRange(std::string, std::vector<u32>) {}
float GetFontSize() { return 16.0f; }
} // namespace ImGuiManager

namespace ImGuiFullscreen {
void UpdateLayoutScale() {}
bool IsInitialized() { return false; }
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

void ImGuiOverlays::Render() {}

namespace PostProcessing {
Chain DisplayChain;
bool Chain::Initialize(std::string_view, Error*) { return false; }
void Chain::Shutdown() {}
void Chain::CheckTargets(GPUTexture::Format, u32, u32) {}
void Chain::Apply(GPUTexture*, u32, u32, GSVector4i, u32, u32) {}
} // namespace PostProcessing

namespace Achievements {
bool IsActive() { return false; }
bool IsHardcoreModeActive() { return false; }
bool HasActiveGame() { return false; }
void Initialize() {}
void Shutdown(bool) {}
void Update() {}
void Reset() {}
void OnFrame() {}
void GameChanged(CDImage*) {}
bool DoState(StateWrapper&) { return true; }
void ProcessIdle() {}
} // namespace Achievements

std::unique_ptr<MediaCapture> MediaCapture::Create(std::string_view, Error* error)
{
  Error::SetStringView(error, "Media capture not supported");
  return nullptr;
}

bool RGBA8Image::LoadFromFile(const char*, Error* error)
{
  Error::SetStringView(error, "Image loading disabled");
  return false;
}
bool RGBA8Image::LoadFromBuffer(const void*, size_t, Error* error)
{
  Error::SetStringView(error, "Image loading disabled");
  return false;
}
bool RGBA8Image::SaveToFile(const char*, Error* error, u8) const
{
  Error::SetStringView(error, "Image saving disabled");
  return false;
}

namespace PlatformMisc {
void SuspendScreensaver(bool) {}
bool PlaySoundAsync(const char*) { return false; }
} // namespace PlatformMisc

std::unique_ptr<HTTPDownloader> HTTPDownloader::Create(std::string) { return nullptr; }
