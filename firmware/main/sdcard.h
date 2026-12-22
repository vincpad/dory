// microSD (FAT, SDMMC 4-bit) mounted at /sdcard; sounds in /sdcard/sons/*.wav.
#pragma once
#include <string>
#include <vector>

#include "sdmmc_cmd.h"

namespace sdcard {

struct WavInfo {
    std::string path, name;  // name: from the file name, for the screen
    int rate = 0, channels = 0;
    long dataOffset = 0, dataSize = 0;
    int seconds() const { return rate && channels ? static_cast<int>(dataSize / (rate * channels * 2)) : 0; }
};

bool mount();
// For the USB drive mode: unmounts the FAT file system and returns the card
// initialised for raw sector access (nullptr: no card). Until restart.
sdmmc_card_t* releaseForUsb();
bool mounted();
// Readable 16-bit PCM WAV files of /sdcard/sons, sorted by name.
std::vector<WavInfo> sounds();
bool readWavHeader(const std::string& path, WavInfo& out);

}  // namespace sdcard
