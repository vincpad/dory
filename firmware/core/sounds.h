// Ambient sounds generated on the device (no audio files): a vacuum cleaner
// and white / pink / brown noise. 16-bit mono samples at any rate.
#pragma once
#include <cstddef>
#include <cstdint>

namespace farouk::sounds {

enum Preset : int { Vacuum = 0, White, Pink, Brown, kCount };

const char* name(int preset);

class Generator {
public:
    Generator(int preset, int sampleRate, uint32_t seed = 0x2545F491);
    // Next n samples. Starts with a 1 s fade-in.
    void fill(int16_t* out, size_t n);
    // Fades out over the next `ms`, then outputs silence (done() turns true).
    void fadeOut(int ms);
    bool done() const { return fadingOut_ && gain_ <= 0; }

private:
    float white();
    float next();

    int preset_, rate_;
    uint32_t state_;
    // Pink (Paul Kellet's refined filter) and brown (leaky integrator).
    float b0_ = 0, b1_ = 0, b2_ = 0, b3_ = 0, b4_ = 0, b5_ = 0, b6_ = 0, brown_ = 0;
    // Vacuum: airflow band-pass, motor hum.
    float bx1_ = 0, bx2_ = 0, by1_ = 0, by2_ = 0;
    float ba0_ = 0, ba2_ = 0, bb1_ = 0, bb2_ = 0;
    double phase_ = 0, wobble_ = 0, wobblePhase_ = 0;
    float gain_ = 0, gainStep_ = 0;
    bool fadingOut_ = false;
};

}  // namespace farouk::sounds
