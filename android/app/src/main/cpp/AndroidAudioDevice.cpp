#include "AndroidAudioDevice.h"
#include "Core/Shared/Emulator.h"
#include "Core/Shared/Audio/SoundMixer.h"
#include <algorithm>
#include <cstring>

namespace {
constexpr size_t kRingCapacitySamples = 48000 * 2 / 2; // ~0.5s stereo at 48kHz
}

AndroidAudioDevice::AndroidAudioDevice(Emulator* emu)
    : _emu(emu), _ringBuffer(kRingCapacitySamples, 0) {
    if (_emu && _emu->GetSoundMixer()) {
        _emu->GetSoundMixer()->RegisterAudioDevice(this);
    }
}

AndroidAudioDevice::~AndroidAudioDevice() {
    CloseStream();
}

aaudio_data_callback_result_t AndroidAudioDevice::DataCallback(
    AAudioStream* /*stream*/,
    void* userData,
    void* audioData,
    int32_t numFrames
) {
    auto* self = static_cast<AndroidAudioDevice*>(userData);
    auto* out = static_cast<int16_t*>(audioData);
    const size_t channels = self->_isStereo ? 2 : 1;
    const size_t neededSamples = static_cast<size_t>(numFrames) * channels;

    if (self->_paused.load(std::memory_order_relaxed)) {
        std::memset(out, 0, neededSamples * sizeof(int16_t));
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    std::lock_guard<std::mutex> lock(self->_ringMutex);
    const size_t toCopy = std::min(neededSamples, self->_availableSamples);
    const size_t cap = self->_ringBuffer.size();

    for (size_t i = 0; i < toCopy; ++i) {
        out[i] = self->_ringBuffer[self->_readPos];
        self->_readPos = (self->_readPos + 1) % cap;
    }
    self->_availableSamples -= toCopy;

    if (toCopy < neededSamples) {
        std::memset(out + toCopy, 0, (neededSamples - toCopy) * sizeof(int16_t));
    }

    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

bool AndroidAudioDevice::EnsureStream(uint32_t sampleRate, bool isStereo) {
    if (_stream != nullptr && _sampleRate == sampleRate && _isStereo == isStereo) {
        return true;
    }

    CloseStream();

    _sampleRate = sampleRate;
    _isStereo = isStereo;

    AAudioStreamBuilder* builder = nullptr;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK || builder == nullptr) {
        return false;
    }

    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSampleRate(builder, static_cast<int32_t>(sampleRate));
    AAudioStreamBuilder_setChannelCount(builder, isStereo ? 2 : 1);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setDataCallback(builder, DataCallback, this);

    aaudio_result_t result = AAudioStreamBuilder_openStream(builder, &_stream);
    AAudioStreamBuilder_delete(builder);
    if (result != AAUDIO_OK || _stream == nullptr) {
        _stream = nullptr;
        return false;
    }

    if (AAudioStream_requestStart(_stream) != AAUDIO_OK) {
        CloseStream();
        return false;
    }

    return true;
}

void AndroidAudioDevice::CloseStream() {
    if (_stream != nullptr) {
        AAudioStream_requestStop(_stream);
        AAudioStream_close(_stream);
        _stream = nullptr;
    }
    std::lock_guard<std::mutex> lock(_ringMutex);
    _readPos = 0;
    _writePos = 0;
    _availableSamples = 0;
}

void AndroidAudioDevice::PlayBuffer(int16_t* soundBuffer, uint32_t bufferSize, uint32_t sampleRate, bool isStereo) {
    if (soundBuffer == nullptr || bufferSize == 0 || sampleRate == 0) {
        return;
    }

    _paused.store(false, std::memory_order_relaxed);
    if (!EnsureStream(sampleRate, isStereo)) {
        return;
    }

    const size_t channels = isStereo ? 2 : 1;
    const size_t incomingSamples = static_cast<size_t>(bufferSize) * channels;

    std::lock_guard<std::mutex> lock(_ringMutex);
    const size_t cap = _ringBuffer.size();
    if (incomingSamples >= cap) {
        // Keep only the most recent samples if a single push exceeds ring capacity.
        const size_t offset = incomingSamples - cap;
        std::memcpy(_ringBuffer.data(), soundBuffer + offset, cap * sizeof(int16_t));
        _readPos = 0;
        _writePos = 0;
        _availableSamples = cap;
        return;
    }

    // Drop oldest samples if buffer would overflow to prevent audio latency buildup.
    const size_t overflow = (_availableSamples + incomingSamples > cap)
        ? (_availableSamples + incomingSamples - cap)
        : 0;
    if (overflow > 0) {
        _readPos = (_readPos + overflow) % cap;
        _availableSamples -= overflow;
    }

    for (size_t i = 0; i < incomingSamples; ++i) {
        _ringBuffer[_writePos] = soundBuffer[i];
        _writePos = (_writePos + 1) % cap;
    }
    _availableSamples += incomingSamples;
}

void AndroidAudioDevice::Stop() {
    CloseStream();
}

void AndroidAudioDevice::Pause() {
    _paused.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(_ringMutex);
    _readPos = 0;
    _writePos = 0;
    _availableSamples = 0;
}

void AndroidAudioDevice::ProcessEndOfFrame() {
}

string AndroidAudioDevice::GetAvailableDevices() {
    return "Android AAudio";
}

void AndroidAudioDevice::SetAudioDevice(string /*deviceName*/) {
}

AudioStatistics AndroidAudioDevice::GetStatistics() {
    return AudioStatistics{};
}
