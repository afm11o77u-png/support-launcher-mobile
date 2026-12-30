#pragma once

#include <atomic>
#include <cstdint>
#include <mutex>
#include <vector>
#include <aaudio/AAudio.h>
#include "Core/Shared/Interfaces/IAudioDevice.h"

class Emulator;

class AndroidAudioDevice : public IAudioDevice {
private:
    Emulator* _emu = nullptr;
    AAudioStream* _stream = nullptr;
    uint32_t _sampleRate = 48000;
    bool _isStereo = true;

    std::mutex _ringMutex;
    std::vector<int16_t> _ringBuffer;
    size_t _readPos = 0;
    size_t _writePos = 0;
    size_t _availableSamples = 0;
    std::atomic<bool> _paused{false};

    bool EnsureStream(uint32_t sampleRate, bool isStereo);
    void CloseStream();

    static aaudio_data_callback_result_t DataCallback(
        AAudioStream* stream,
        void* userData,
        void* audioData,
        int32_t numFrames
    );

public:
    explicit AndroidAudioDevice(Emulator* emu);
    ~AndroidAudioDevice() override;

    void PlayBuffer(int16_t* soundBuffer, uint32_t bufferSize, uint32_t sampleRate, bool isStereo) override;
    void Stop() override;
    void Pause() override;
    void ProcessEndOfFrame() override;

    string GetAvailableDevices() override;
    void SetAudioDevice(string deviceName) override;
    AudioStatistics GetStatistics() override;
};
