// Continuous dictation: cuts the recording into passages at pauses, so each
// passage is sent to the server while the user keeps talking.
#pragma once
#include <cstdint>
#include <string>

#include "model.h"

namespace farouk {

// Fed one level (dBFS) per audio chunk; says when a passage just ended.
// Speech is a chunk well above the noise floor, which follows the quietest
// recent chunks. A passage ends after a pause, once it held some speech.
class Segmenter {
public:
    static constexpr int kChunkMs = 32;
    static constexpr int kMinSpeechMs = 200;   // a passage needs this much speech
    static constexpr int kPauseMs = 800;       // silence that ends a passage
    static constexpr int kShortPauseMs = 250;  // enough once the passage is long
    static constexpr int kLongMs = 20000;
    static constexpr int kMaxMs = 50000;  // hard cut (the server takes 60 s)

    // True when the passage ends with this chunk.
    bool feed(double db);
    // Speech heard since the last cut (the tail is worth sending).
    bool hasSpeech() const { return speechMs_ >= kMinSpeechMs; }
    int cuts() const { return cuts_; }
    double noiseFloor() const { return floor_; }

private:
    void cut();

    bool started_ = false;
    double floor_ = -60;
    int speechMs_ = 0, silenceMs_ = 0, lengthMs_ = 0, cuts_ = 0;
};

// The passages of one dictation, merged as they come back.
struct Dictation {
    int pending = 0;  // passages sent or waiting, without an answer yet
    int analyzed = 0;
    int lost = 0;     // passages the server could not analyze
    bool done = false;  // recording stopped and every passage answered
    std::string failure;  // last failure: "" (no network) or the error
    bool offline = false;
    VoiceResult result;   // drafts in dictation order, transcripts joined
};

// Adds the answer to one passage (status "" = no network).
void addPassage(Dictation& d, const VoiceResult& r);
// What the validation screen shows once done: status "ok" when something was
// analyzed, else the failure ("" offline, "to_parse" otherwise).
VoiceResult finalResult(const Dictation& d);

}  // namespace farouk
