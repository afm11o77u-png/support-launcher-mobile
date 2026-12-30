#include "AndroidRenderingDevice.h"
#include "Core/Shared/Emulator.h"
#include "Core/Shared/Video/VideoRenderer.h"
#include <cstring>

AndroidRenderingDevice::AndroidRenderingDevice(Emulator* emu) : _emu(emu) {
    if (_emu && _emu->GetVideoRenderer()) {
        _emu->GetVideoRenderer()->RegisterRenderingDevice(this);
    }
}

AndroidRenderingDevice::~AndroidRenderingDevice() {
    SetWindow(nullptr);
}

void AndroidRenderingDevice::SetWindow(ANativeWindow* window) {
    std::lock_guard<std::mutex> lock(_windowMutex);
    if (_window == window) {
        return;
    }
    if (_window != nullptr) {
        ANativeWindow_release(_window);
        _window = nullptr;
    }
    _bufferWidth = 0;
    _bufferHeight = 0;
    if (window != nullptr) {
        ANativeWindow_acquire(window);
        _window = window;
    }
}

void AndroidRenderingDevice::RecordFrameTimestamp() {
    const int64_t nowNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
        std::chrono::steady_clock::now().time_since_epoch()
    ).count();
    constexpr int64_t oneSecondNs = 1000000000LL;

    std::lock_guard<std::mutex> lock(_fpsMutex);
    _frameTimestampsNs.push_back(nowNs);
    while (!_frameTimestampsNs.empty() && (nowNs - _frameTimestampsNs.front()) > oneSecondNs) {
        _frameTimestampsNs.pop_front();
    }
    if (_frameTimestampsNs.size() >= 2) {
        const int64_t spanNs = _frameTimestampsNs.back() - _frameTimestampsNs.front();
        if (spanNs > 0) {
            const float fps = static_cast<float>(_frameTimestampsNs.size() - 1) * 1e9f / static_cast<float>(spanNs);
            _actualFps.store(fps, std::memory_order_relaxed);
        }
    }
}

void AndroidRenderingDevice::UpdateFrame(RenderedFrame& frame) {
    RecordFrameTimestamp();

    if (frame.FrameBuffer == nullptr || frame.Width == 0 || frame.Height == 0) {
        return;
    }

    std::lock_guard<std::mutex> lock(_windowMutex);
    if (_window == nullptr) {
        return;
    }

    if (_bufferWidth != frame.Width || _bufferHeight != frame.Height) {
        if (ANativeWindow_setBuffersGeometry(
                _window,
                static_cast<int32_t>(frame.Width),
                static_cast<int32_t>(frame.Height),
                WINDOW_FORMAT_RGBA_8888) != 0) {
            return;
        }
        _bufferWidth = frame.Width;
        _bufferHeight = frame.Height;
    }

    ANativeWindow_Buffer outBuffer{};
    if (ANativeWindow_lock(_window, &outBuffer, nullptr) != 0 || outBuffer.bits == nullptr) {
        return;
    }

    const uint32_t* src = static_cast<const uint32_t*>(frame.FrameBuffer);
    uint32_t* dst = static_cast<uint32_t*>(outBuffer.bits);
    const uint32_t copyWidth = (frame.Width < static_cast<uint32_t>(outBuffer.width))
        ? frame.Width
        : static_cast<uint32_t>(outBuffer.width);
    const uint32_t copyHeight = (frame.Height < static_cast<uint32_t>(outBuffer.height))
        ? frame.Height
        : static_cast<uint32_t>(outBuffer.height);

    for (uint32_t y = 0; y < copyHeight; ++y) {
        const uint32_t* srcRow = src + y * frame.Width;
        uint32_t* dstRow = dst + y * outBuffer.stride;
        for (uint32_t x = 0; x < copyWidth; ++x) {
            const uint32_t px = srcRow[x];
            // Mesen2 outputs 0xAARRGGBB; ANativeWindow RGBA_8888 expects [R, G, B, A] = 0xAABBGGRR on little-endian.
            dstRow[x] = (px & 0xFF00FF00u) | ((px & 0x00FF0000u) >> 16) | ((px & 0x000000FFu) << 16);
        }
    }

    ANativeWindow_unlockAndPost(_window);
}

void AndroidRenderingDevice::ClearFrame() {
    std::lock_guard<std::mutex> lock(_windowMutex);
    if (_window == nullptr) {
        return;
    }
    ANativeWindow_Buffer outBuffer{};
    if (ANativeWindow_lock(_window, &outBuffer, nullptr) != 0 || outBuffer.bits == nullptr) {
        return;
    }
    uint8_t* dst = static_cast<uint8_t*>(outBuffer.bits);
    const size_t rowBytes = static_cast<size_t>(outBuffer.stride) * 4;
    for (int32_t y = 0; y < outBuffer.height; ++y) {
        std::memset(dst + static_cast<size_t>(y) * rowBytes, 0, rowBytes);
    }
    ANativeWindow_unlockAndPost(_window);
}

void AndroidRenderingDevice::Render(RenderSurfaceInfo& /*emuHud*/, RenderSurfaceInfo& /*scriptHud*/) {
    // Rendering is posted directly in UpdateFrame() to minimize frame latency.
}

void AndroidRenderingDevice::Reset() {
    std::lock_guard<std::mutex> lock(_fpsMutex);
    _frameTimestampsNs.clear();
    _actualFps.store(0.0f, std::memory_order_relaxed);
}

void AndroidRenderingDevice::SetExclusiveFullscreenMode(bool /*fullscreen*/, void* /*windowHandle*/) {
}
