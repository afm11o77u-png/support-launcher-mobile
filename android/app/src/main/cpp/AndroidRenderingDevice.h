#pragma once

#include <atomic>
#include <chrono>
#include <deque>
#include <mutex>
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

    std::mutex _fpsMutex;
    std::deque<int64_t> _frameTimestampsNs;
    std::atomic<float> _actualFps{0.0f};

    void RecordFrameTimestamp();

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
