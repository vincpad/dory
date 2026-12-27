// Microphone (ES8311): recording to a WAV in PSRAM for the dictation.
#pragma once
#include <cstddef>
#include <cstdint>

namespace audio {
bool start();
void stop();
void cancel();
uint32_t elapsedMs();
int level();  // 0..100
// The last finished recording (WAV, 16 kHz mono 16-bit), nullptr if none.
const uint8_t* wav(size_t& size);
// Continuous dictation: the next passage of the current recording, cut at a
// pause (core/segmenter.h), then the rest once stopped. [from, to) are byte
// offsets into pcm(). False when none is ready yet.
bool nextPassage(size_t& from, size_t& to);
// Stopped (or cancelled) and every passage taken.
bool passagesDone();
const uint8_t* pcm();
constexpr int kSampleRate = 16000;

// Sounds (core/sounds.h presets) on the speaker, until stopped.
bool play(int preset, int volume);
// A 16-bit PCM WAV file (microSD), looped: data at [offset, offset + size).
bool playFile(const char* path, long offset, long size, int rate, int channels, int volume);
void stopPlay();  // short fade-out
int playing();    // preset, -1 when silent
void setVolume(int volume);  // 0..100
}  // namespace audio
