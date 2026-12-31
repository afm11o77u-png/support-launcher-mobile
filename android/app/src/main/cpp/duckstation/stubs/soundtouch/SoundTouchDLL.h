#pragma once

#define SETTING_USE_QUICKSEEK 0
#define SETTING_USE_AA_FILTER 1
#define SETTING_SEQUENCE_MS 2
#define SETTING_SEEKWINDOW_MS 3
#define SETTING_OVERLAP_MS 4

static inline void* soundtouch_createInstance(void) { return nullptr; }
static inline void soundtouch_destroyInstance(void* h) { (void)h; }
static inline void soundtouch_setSampleRate(void* h, unsigned int srate) { (void)h; (void)srate; }
static inline void soundtouch_setChannels(void* h, unsigned int numChannels) { (void)h; (void)numChannels; }
static inline void soundtouch_setRate(void* h, float newRate) { (void)h; (void)newRate; }
static inline void soundtouch_setTempo(void* h, float newTempo) { (void)h; (void)newTempo; }
static inline void soundtouch_setSetting(void* h, int settingId, int value) { (void)h; (void)settingId; (void)value; }
static inline void soundtouch_clear(void* h) { (void)h; }
static inline void soundtouch_putSamples(void* h, const float* samples, unsigned int numSamples) { (void)h; (void)samples; (void)numSamples; }
static inline unsigned int soundtouch_receiveSamples(void* h, float* outBuffer, unsigned int maxSamples) { (void)h; (void)outBuffer; (void)maxSamples; return 0; }
