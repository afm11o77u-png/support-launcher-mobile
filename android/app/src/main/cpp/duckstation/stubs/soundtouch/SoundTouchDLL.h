#pragma once
#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstring>
#include <vector>

#ifndef SETTING_USE_QUICKSEEK
#define SETTING_USE_QUICKSEEK 2
#define SETTING_USE_AA_FILTER 0
#define SETTING_SEQUENCE_MS 3
#define SETTING_SEEKWINDOW_MS 4
#define SETTING_OVERLAP_MS 5
#endif

struct AndroidLinearResampler
{
  unsigned int sampleRate = 44100;
  unsigned int channels = 2;
  double rate = 1.0;
  double pos = 0.0;
  std::vector<float> inBuf;
  std::vector<float> outBuf;
  size_t outReadFrame = 0;
};

static inline void* soundtouch_createInstance(void)
{
  return new AndroidLinearResampler();
}

static inline void soundtouch_destroyInstance(void* h)
{
  delete static_cast<AndroidLinearResampler*>(h);
}

static inline void soundtouch_setSampleRate(void* h, unsigned int srate)
{
  if (auto* r = static_cast<AndroidLinearResampler*>(h))
    r->sampleRate = srate > 0 ? srate : 44100;
}

static inline void soundtouch_setChannels(void* h, unsigned int numChannels)
{
  if (auto* r = static_cast<AndroidLinearResampler*>(h))
    r->channels = numChannels > 0 ? numChannels : 2;
}

static inline void soundtouch_setRate(void* h, float newRate)
{
  if (auto* r = static_cast<AndroidLinearResampler*>(h))
  {
    if (std::isfinite(newRate) && newRate > 0.0f)
      r->rate = std::clamp(static_cast<double>(newRate), 0.25, 10.0);
    else
      r->rate = 1.0;
  }
}

static inline void soundtouch_setTempo(void* h, float newTempo)
{
  soundtouch_setRate(h, newTempo);
}

static inline void soundtouch_setSetting(void* h, int settingId, int value)
{
  (void)h;
  (void)settingId;
  (void)value;
}

static inline void soundtouch_clear(void* h)
{
  if (auto* r = static_cast<AndroidLinearResampler*>(h))
  {
    r->inBuf.clear();
    r->outBuf.clear();
    r->outReadFrame = 0;
    r->pos = 0.0;
  }
}

static inline void soundtouch_putSamples(void* h, const float* samples, unsigned int numSamples)
{
  auto* r = static_cast<AndroidLinearResampler*>(h);
  if (!r || !samples || numSamples == 0)
    return;

  const unsigned int ch = r->channels;
  r->inBuf.insert(r->inBuf.end(), samples, samples + static_cast<size_t>(numSamples) * ch);
  const size_t inFrames = r->inBuf.size() / ch;
  if (inFrames == 0)
    return;

  if (std::abs(r->rate - 1.0) < 1e-6)
  {
    const size_t startFrame = static_cast<size_t>(r->pos);
    if (startFrame < inFrames)
    {
      const size_t copyFrames = inFrames - startFrame;
      const size_t prevOutSize = r->outBuf.size();
      r->outBuf.resize(prevOutSize + copyFrames * ch);
      std::memcpy(r->outBuf.data() + prevOutSize,
                  r->inBuf.data() + startFrame * ch,
                  copyFrames * ch * sizeof(float));
      r->pos += static_cast<double>(copyFrames);
    }
  }
  else
  {
    while (r->pos + 1.0 < static_cast<double>(inFrames))
    {
      const size_t idx0 = static_cast<size_t>(r->pos);
      const size_t idx1 = std::min(idx0 + 1, inFrames - 1);
      const double frac = r->pos - static_cast<double>(idx0);
      const double invFrac = 1.0 - frac;
      for (unsigned int c = 0; c < ch; ++c)
      {
        const float s0 = r->inBuf[idx0 * ch + c];
        const float s1 = r->inBuf[idx1 * ch + c];
        r->outBuf.push_back(static_cast<float>(s0 * invFrac + s1 * frac));
      }
      r->pos += r->rate;
    }
  }

  const size_t consumedFrames = std::min(static_cast<size_t>(r->pos), inFrames);
  if (consumedFrames > 0)
  {
    r->inBuf.erase(r->inBuf.begin(), r->inBuf.begin() + static_cast<ptrdiff_t>(consumedFrames * ch));
    r->pos -= static_cast<double>(consumedFrames);
  }
}

static inline unsigned int soundtouch_receiveSamples(void* h, float* outBuffer, unsigned int maxSamples)
{
  auto* r = static_cast<AndroidLinearResampler*>(h);
  if (!r || !outBuffer || maxSamples == 0)
    return 0;

  const unsigned int ch = r->channels;
  const size_t totalOutFrames = r->outBuf.size() / ch;
  if (r->outReadFrame >= totalOutFrames)
  {
    r->outBuf.clear();
    r->outReadFrame = 0;
    return 0;
  }

  const size_t availFrames = totalOutFrames - r->outReadFrame;
  const size_t toRead = std::min(static_cast<size_t>(maxSamples), availFrames);
  std::memcpy(outBuffer,
              r->outBuf.data() + r->outReadFrame * ch,
              toRead * ch * sizeof(float));
  r->outReadFrame += toRead;

  if (r->outReadFrame >= totalOutFrames)
  {
    r->outBuf.clear();
    r->outReadFrame = 0;
  }
  return static_cast<unsigned int>(toRead);
}
