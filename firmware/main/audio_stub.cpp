// Placeholder until the ES8311 recording lands (phase 10, dictation step).
#include "audio.h"

namespace audio {
bool start() { return false; }
void stop() {}
void cancel() {}
uint32_t elapsedMs() { return 0; }
int level() { return 0; }
const uint8_t* wav(size_t& size) {
    size = 0;
    return nullptr;
}
}  // namespace audio
