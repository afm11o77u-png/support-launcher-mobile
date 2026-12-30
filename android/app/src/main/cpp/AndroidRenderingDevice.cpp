#include "AndroidRenderingDevice.h"
#include "Core/Shared/Emulator.h"
#include "Core/Shared/Video/VideoRenderer.h"
#include <android/log.h>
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
    if (_window != window) {
        if (_window != nullptr) {
            ANativeWindow_release(_window);
            _window = nullptr;
        }
        if (window != nullptr) {
            ANativeWindow_acquire(window);
            _window = window;
        }
    }
    _bufferWidth = 0;
    _bufferHeight = 0;
    if (_window != nullptr && _lastFrameWidth > 0 && _lastFrameHeight > 0 && !_lastFramePixels.empty()) {
        BlitToWindowLocked(_lastFramePixels.data(), _lastFrameWidth, _lastFrameHeight);
    }
}

void AndroidRenderingDevice::LogWindowErrorThrottled(
    const char* op,
    int32_t result,
    uint32_t frameW,
    uint32_t frameH
) {
    const int64_t nowNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
        std::chrono::steady_clock::now().time_since_epoch()
    ).count();
    constexpr int64_t oneSecondNs = 1000000000LL;
    if (_lastErrorLogNs != 0 && (nowNs - _lastErrorLogNs) < oneSecondNs) {
        ++_suppressedErrorLogs;
        return;
    }
    const int32_t winW = (_window != nullptr) ? ANativeWindow_getWidth(_window) : -1;
    const int32_t winH = (_window != nullptr) ? ANativeWindow_getHeight(_window) : -1;
    __android_log_print(
        ANDROID_LOG_ERROR,
        "Mesen2",
        "%s failed (ret=%d, frame=%ux%u, window=%dx%d, suppressed=%u)",
        op,
        result,
        frameW,
        frameH,
        winW,
        winH,
        _suppressedErrorLogs
    );
    _lastErrorLogNs = nowNs;
    _suppressedErrorLogs = 0;
}

void AndroidRenderingDevice::BlitToWindowLocked(const uint32_t* pixels, uint32_t width, uint32_t height) {
    if (_window == nullptr || pixels == nullptr || width == 0 || height == 0) {
        return;
    }

    if (_bufferWidth != width || _bufferHeight != height) {
        const int32_t geomRet = ANativeWindow_setBuffersGeometry(
            _window,
            static_cast<int32_t>(width),
            static_cast<int32_t>(height),
            WINDOW_FORMAT_RGBA_8888
        );
        if (geomRet != 0) {
            LogWindowErrorThrottled("ANativeWindow_setBuffersGeometry", geomRet, width, height);
            return;
        }
        _bufferWidth = width;
        _bufferHeight = height;
    }

    ANativeWindow_Buffer outBuffer{};
    const int32_t lockRet = ANativeWindow_lock(_window, &outBuffer, nullptr);
    if (lockRet != 0 || outBuffer.bits == nullptr) {
        LogWindowErrorThrottled("ANativeWindow_lock", lockRet, width, height);
        return;
    }

    uint32_t* dst = static_cast<uint32_t*>(outBuffer.bits);
    const uint32_t copyWidth = (width < static_cast<uint32_t>(outBuffer.width))
        ? width
        : static_cast<uint32_t>(outBuffer.width);
    const uint32_t copyHeight = (height < static_cast<uint32_t>(outBuffer.height))
        ? height
        : static_cast<uint32_t>(outBuffer.height);

    for (uint32_t y = 0; y < copyHeight; ++y) {
        const uint32_t* srcRow = pixels + y * width;
        uint32_t* dstRow = dst + y * outBuffer.stride;
        for (uint32_t x = 0; x < copyWidth; ++x) {
            const uint32_t px = srcRow[x];
            // Mesen2 outputs 0xAARRGGBB; ANativeWindow RGBA_8888 expects [R, G, B, A] = 0xAABBGGRR on little-endian.
            // Force alpha to 0xFF so frames are never transparent.
            dstRow[x] = 0xFF000000u | (px & 0x0000FF00u) | ((px & 0x00FF0000u) >> 16) | ((px & 0x000000FFu) << 16);
        }
    }

    const int32_t postRet = ANativeWindow_unlockAndPost(_window);
    if (postRet != 0) {
        LogWindowErrorThrottled("ANativeWindow_unlockAndPost", postRet, width, height);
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

    const size_t pixelCount = static_cast<size_t>(frame.Width) * static_cast<size_t>(frame.Height);
    const uint32_t* src = static_cast<const uint32_t*>(frame.FrameBuffer);

    std::lock_guard<std::mutex> lock(_windowMutex);
    _lastFramePixels.assign(src, src + pixelCount);
    _lastFrameWidth = frame.Width;
    _lastFrameHeight = frame.Height;

    BlitToWindowLocked(_lastFramePixels.data(), _lastFrameWidth, _lastFrameHeight);
}

void AndroidRenderingDevice::ClearFrame() {
    std::lock_guard<std::mutex> lock(_windowMutex);
    _lastFramePixels.clear();
    _lastFrameWidth = 0;
    _lastFrameHeight = 0;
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
