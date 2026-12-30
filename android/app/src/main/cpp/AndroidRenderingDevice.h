#pragma once

#include <atomic>
#include <chrono>
#include <cstdint>
#include <deque>
#include <mutex>
#include <vector>
#include <android/native_window.h>
#include "Core/Shared/Interfaces/IRenderingDevice.h"
#include "Core/Shared/RenderedFrame.h"

class Emulator;

class AndroidRenderingDevice : public IRenderingDevice {
private:
    Emulator* _emu = nullptr;
    std::mutex _windowMutex;
    ANativeWindow* _window = nullptr;
    uint32_t _bufferWidth = 0;
    uint32_t _bufferHeight = 0;
    std::vector<uint32_t> _lastFramePixels;
    uint32_t _lastFrameWidth = 0;
    uint32_t _lastFrameHeight = 0;
    int64_t _lastErrorLogNs = 0;
    uint32_t _suppressedErrorLogs = 0;

    std::mutex _fpsMutex;
    std::deque<int64_t> _frameTimestampsNs;
    std::atomic<float> _actualFps{0.0f};

    void RecordFrameTimestamp();
    void LogWindowErrorThrottled(const char* op, int32_t result, uint32_t frameW, uint32_t frameH);
    void BlitToWindowLocked(const uint32_t* pixels, uint32_t width, uint32_t height);

public:
    explicit AndroidRenderingDevice(Emulator* emu);
    ~AndroidRenderingDevice() override;

    void SetWindow(ANativeWindow* window);
    float GetActualFps() const { return _actualFps.load(std::memory_order_relaxed); }

    void UpdateFrame(RenderedFrame& frame) override;
    void ClearFrame() override;
    void Render(RenderSurfaceInfo& emuHud, RenderSurfaceInfo& scriptHud) override;
    void Reset() override;
    void SetExclusiveFullscreenMode(bool fullscreen, void* windowHandle) override;
};
