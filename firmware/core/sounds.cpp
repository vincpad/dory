#include "sounds.h"

#include <cmath>

namespace farouk::sounds {

const char* name(int preset) {
    switch (preset) {
        case Vacuum: return "Aspirateur";
        case White: return "Bruit blanc";
        case Pink: return "Bruit rose";
        case Brown: return "Bruit brun";
        default: return "";
    }
}

Generator::Generator(int preset, int sampleRate, uint32_t seed)
    : preset_(preset), rate_(sampleRate), state_(seed ? seed : 1) {
    // Airflow of the vacuum: band-pass (RBJ cookbook, constant 0 dB peak) at
    // 1.4 kHz, Q 0.8.
    const double pi = 3.14159265358979;
    double w0 = 2 * pi * 1400.0 / rate_, alpha = std::sin(w0) / (2 * 0.8);
    double a0 = 1 + alpha;
    ba0_ = static_cast<float>(alpha / a0);
    ba2_ = static_cast<float>(-alpha / a0);
    bb1_ = static_cast<float>(-2 * std::cos(w0) / a0);
    bb2_ = static_cast<float>((1 - alpha) / a0);
    gainStep_ = 1.0f / rate_;  // 1 s fade-in
}

float Generator::white() {
    // xorshift32, uniform in [-1, 1).
    state_ ^= state_ << 13;
    state_ ^= state_ >> 17;
    state_ ^= state_ << 5;
    return static_cast<float>(static_cast<int32_t>(state_)) / 2147483648.0f;
}

float Generator::next() {
    float w = white();
    // Pink noise: Paul Kellet's refined method.
    b0_ = 0.99886f * b0_ + w * 0.0555179f;
    b1_ = 0.99332f * b1_ + w * 0.0750759f;
    b2_ = 0.96900f * b2_ + w * 0.1538520f;
    b3_ = 0.86650f * b3_ + w * 0.3104856f;
    b4_ = 0.55000f * b4_ + w * 0.5329522f;
    b5_ = -0.7616f * b5_ - w * 0.0168980f;
    float pink = (b0_ + b1_ + b2_ + b3_ + b4_ + b5_ + b6_ + w * 0.5362f) * 0.11f;
    b6_ = w * 0.115926f;
    // Brown noise: leaky integration of white noise.
    brown_ = (brown_ + 0.02f * w) / 1.02f;
    float brown = brown_ * 3.5f;

    switch (preset_) {
        case White: return w * 0.5f;
        case Pink: return pink;
        case Brown: return brown;
        default: break;
    }
    // Vacuum cleaner: low rumble, airflow hiss and a slightly unsteady motor.
    float air = ba0_ * w + ba2_ * bx2_ - bb1_ * by1_ - bb2_ * by2_;
    bx2_ = bx1_;
    bx1_ = w;
    by2_ = by1_;
    by1_ = air;
    const double pi = 3.14159265358979;
    wobblePhase_ += 2 * pi * 0.7 / rate_;               // slow speed drift
    wobble_ = 0.995 * wobble_ + 0.005 * white() * 0.6;  // and some jitter
    double f0 = 190.0 * (1 + 0.012 * std::sin(wobblePhase_) + 0.01 * wobble_);
    phase_ += 2 * pi * f0 / rate_;
    if (phase_ > 2 * pi) phase_ -= 2 * pi;
    float motor = static_cast<float>(0.10 * std::sin(phase_) + 0.07 * std::sin(2 * phase_) +
                                     0.05 * std::sin(3 * phase_) + 0.02 * std::sin(7 * phase_));
    // Scaled to sound about as loud as the noises.
    return (brown * 0.45f + air * 1.6f + pink * 0.25f + motor) * 0.5f;
}

void Generator::fill(int16_t* out, size_t n) {
    for (size_t i = 0; i < n; i++) {
        float s = next();
        if (fadingOut_) {
            gain_ = gain_ > gainStep_ ? gain_ - gainStep_ : 0.0f;
        } else if (gain_ < 1) {
            gain_ = std::fmin(1.0f, gain_ + gainStep_);
        }
        s *= gain_ * 0.6f;  // headroom: the codec sets the volume
        s = std::tanh(s);   // soft clip, never wraps
        out[i] = static_cast<int16_t>(s * 32000.0f);
    }
}

void Generator::fadeOut(int ms) {
    fadingOut_ = true;
    gainStep_ = gain_ / (rate_ * (ms > 0 ? ms : 1) / 1000.0f);
    if (gainStep_ <= 0) gainStep_ = 1;
}

}  // namespace farouk::sounds
