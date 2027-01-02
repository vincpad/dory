#include "segmenter.h"

#include <algorithm>

namespace farouk {

namespace {
constexpr double kAboveFloorDb = 10;  // speech: this far above the noise
constexpr double kMinSpeechDb = -50;  // and at least this loud
constexpr double kFloorRiseDb = 0.05;  // per chunk (~1.5 dB/s) when louder
}  // namespace

bool Segmenter::feed(double db) {
    // The floor starts at the first chunk (BOOT pressed, not yet talking),
    // drops at once to a quieter chunk and rises slowly: speech does not
    // lift it, a noisier room does after a while.
    if (!started_) {
        started_ = true;
        floor_ = db;
    }
    floor_ = db < floor_ ? db : std::min(db, floor_ + kFloorRiseDb);
    floor_ = std::max(floor_, -90.0);
    bool speech = db > std::max(floor_ + kAboveFloorDb, kMinSpeechDb);
    lengthMs_ += kChunkMs;
    if (speech) {
        speechMs_ += kChunkMs;
        silenceMs_ = 0;
    } else {
        silenceMs_ += kChunkMs;
    }
    bool end = false;
    if (hasSpeech()) {
        if (silenceMs_ >= kPauseMs) end = true;
        else if (lengthMs_ >= kLongMs && silenceMs_ >= kShortPauseMs) end = true;
    }
    if (lengthMs_ >= kMaxMs) end = true;
    if (end) cut();
    return end;
}

void Segmenter::cut() {
    speechMs_ = silenceMs_ = lengthMs_ = 0;
    cuts_++;
}

void addPassage(Dictation& d, const VoiceResult& r) {
    if (d.pending > 0) d.pending--;
    if (r.status == "ok") {
        d.analyzed++;
        if (!r.transcript.empty()) {
            if (!d.result.transcript.empty()) d.result.transcript += " ";
            d.result.transcript += r.transcript;
        }
        d.result.drafts.insert(d.result.drafts.end(), r.drafts.begin(), r.drafts.end());
        return;
    }
    d.lost++;
    d.offline = r.status.empty();
    d.failure = r.error;
}

VoiceResult finalResult(const Dictation& d) {
    VoiceResult r = d.result;
    if (d.analyzed > 0 || d.lost == 0) {
        r.status = "ok";
        r.error = d.lost > 0 ? "partial" : "";
        return r;
    }
    r.status = d.offline ? "" : "to_parse";
    r.error = d.failure;
    return r;
}

}  // namespace farouk
