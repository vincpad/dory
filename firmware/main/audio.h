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
}  // namespace audio
