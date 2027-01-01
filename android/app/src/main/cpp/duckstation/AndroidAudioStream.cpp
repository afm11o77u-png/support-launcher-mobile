#include "util/audio_stream.h"
#include "common/error.h"
#include "common/log.h"

#include <aaudio/AAudio.h>

Log_SetChannel(AAudioStream);

namespace {
class AndroidAAudioStream final : public AudioStream
{
public:
  AndroidAAudioStream(u32 sample_rate, const AudioStreamParameters& parameters)
    : AudioStream(sample_rate, parameters)
  {
  }

  ~AndroidAAudioStream() override
  {
    Shutdown();
  }

  bool Initialize(Error* error)
  {
    INFO_LOG("[BootStage] Audio stream initialization started (sample_rate={})", m_sample_rate);
    BaseInitialize();

    AAudioStreamBuilder* builder = nullptr;
    aaudio_result_t res = AAudio_createStreamBuilder(&builder);
    if (res != AAUDIO_OK || !builder)
    {
      ERROR_LOG("AAudio_createStreamBuilder failed: {}", AAudio_convertResultToText(res));
      Error::SetStringFmt(error, "AAudio_createStreamBuilder failed: {}", AAudio_convertResultToText(res));
      return false;
    }

    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setSampleRate(builder, static_cast<int32_t>(m_sample_rate));
    AAudioStreamBuilder_setChannelCount(builder, NUM_CHANNELS);
    AAudioStreamBuilder_setDataCallback(builder, &DataCallback, this);

    res = AAudioStreamBuilder_openStream(builder, &_stream);
    AAudioStreamBuilder_delete(builder);

    if (res != AAUDIO_OK || !_stream)
    {
      ERROR_LOG("AAudioStreamBuilder_openStream failed: {}", AAudio_convertResultToText(res));
      Error::SetStringFmt(error, "AAudioStreamBuilder_openStream failed: {}", AAudio_convertResultToText(res));
      _stream = nullptr;
      return false;
    }

    res = AAudioStream_requestStart(_stream);
    if (res != AAUDIO_OK)
    {
      ERROR_LOG("AAudioStream_requestStart failed: {}", AAudio_convertResultToText(res));
      Error::SetStringFmt(error, "AAudioStream_requestStart failed: {}", AAudio_convertResultToText(res));
      AAudioStream_close(_stream);
      _stream = nullptr;
      return false;
    }

    INFO_LOG("[BootStage] Audio stream started successfully (AAudio)");
    return true;
  }

  void SetPaused(bool paused) override
  {
    if (m_paused == paused)
      return;

    AudioStream::SetPaused(paused);
    if (_stream)
    {
      if (paused)
        AAudioStream_requestPause(_stream);
      else
        AAudioStream_requestStart(_stream);
    }
  }

private:
  void Shutdown()
  {
    if (_stream)
    {
      AAudioStream_requestStop(_stream);
      AAudioStream_close(_stream);
      _stream = nullptr;
    }
  }

  static aaudio_data_callback_result_t DataCallback(AAudioStream* stream, void* userData, void* audioData,
                                                    int32_t numFrames)
  {
    (void)stream;
    auto* self = static_cast<AndroidAAudioStream*>(userData);
    self->ReadFrames(static_cast<SampleType*>(audioData), static_cast<u32>(numFrames));
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
  }

  AAudioStream* _stream = nullptr;
};
} // namespace

std::unique_ptr<AudioStream> AudioStream::CreateAAudioAudioStream(u32 sample_rate,
                                                                  const AudioStreamParameters& parameters,
                                                                  Error* error)
{
  auto stream = std::make_unique<AndroidAAudioStream>(sample_rate, parameters);
  if (!stream->Initialize(error))
    return nullptr;
  return stream;
}

std::unique_ptr<AudioStream> AudioStream::CreateOpenSLESAudioStream(u32 sample_rate,
                                                                    const AudioStreamParameters& parameters,
                                                                    Error* error)
{
  (void)sample_rate;
  (void)parameters;
  Error::SetStringView(error, "OpenSL ES backend is not used; use AAudio.");
  return nullptr;
}
