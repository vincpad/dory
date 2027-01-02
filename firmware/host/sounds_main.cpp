// Writes 15 s of each generated sound as WAV (make firmware-sounds), to listen
// on the Mac before flashing: afplay firmware/build-host/wav/aspirateur.wav
#include <cstdio>
#include <string>
#include <vector>

#include "sounds.h"

int main(int argc, char** argv) {
    std::string out = argc > 1 ? argv[1] : ".";
    const char* files[] = {"aspirateur", "bruit-blanc", "bruit-rose", "bruit-brun"};
    const int rate = 16000, seconds = 15;
    for (int p = 0; p < farouk::sounds::kCount; p++) {
        farouk::sounds::Generator g(p, rate);
        std::vector<int16_t> pcm(rate * seconds);
        g.fill(pcm.data(), pcm.size());
        std::string path = out + "/" + files[p] + ".wav";
        FILE* f = std::fopen(path.c_str(), "wb");
        if (!f) return 1;
        auto u32 = [&](uint32_t v) { std::fwrite(&v, 4, 1, f); };
        auto u16 = [&](uint16_t v) { std::fwrite(&v, 2, 1, f); };
        uint32_t bytes = static_cast<uint32_t>(pcm.size() * 2);
        std::fwrite("RIFF", 1, 4, f); u32(36 + bytes); std::fwrite("WAVEfmt ", 1, 8, f);
        u32(16); u16(1); u16(1); u32(rate); u32(rate * 2); u16(2); u16(16);
        std::fwrite("data", 1, 4, f); u32(bytes);
        std::fwrite(pcm.data(), 2, pcm.size(), f);
        std::fclose(f);
        std::printf("%s\n", path.c_str());
    }
    return 0;
}
