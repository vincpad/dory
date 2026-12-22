#include "sdcard.h"

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <dirent.h>

#include "driver/sdmmc_host.h"
#include "esp_log.h"
#include "esp_vfs_fat.h"
#include "sdmmc_cmd.h"

namespace sdcard {
namespace {

const char* TAG = "sdcard";
const char* kRoot = "/sdcard";
sdmmc_card_t* card = nullptr;

uint32_t le32(const uint8_t* p) { return p[0] | p[1] << 8 | p[2] << 16 | static_cast<uint32_t>(p[3]) << 24; }
uint16_t le16(const uint8_t* p) { return static_cast<uint16_t>(p[0] | p[1] << 8); }

// « aspirateur_dyson-v8.wav » -> « Aspirateur dyson v8 ».
std::string displayName(std::string file) {
    file = file.substr(0, file.rfind('.'));
    for (char& ch : file)
        if (ch == '_' || ch == '-') ch = ' ';
    if (!file.empty() && file[0] >= 'a' && file[0] <= 'z') file[0] = static_cast<char>(file[0] - 32);
    return file;
}

sdmmc_slot_config_t slotConfig() {
    sdmmc_slot_config_t slot = SDMMC_SLOT_CONFIG_DEFAULT();
    slot.width = 4;
    slot.clk = GPIO_NUM_16;
    slot.cmd = GPIO_NUM_17;
    slot.d0 = GPIO_NUM_15;
    slot.d1 = GPIO_NUM_7;
    slot.d2 = GPIO_NUM_8;
    slot.d3 = GPIO_NUM_18;
    slot.flags |= SDMMC_SLOT_FLAG_INTERNAL_PULLUP;
    return slot;
}

}  // namespace

sdmmc_card_t* releaseForUsb() {
    if (card) {
        esp_vfs_fat_sdcard_unmount(kRoot, card);  // also frees the card and the host
        card = nullptr;
    }
    sdmmc_host_t host = SDMMC_HOST_DEFAULT();
    sdmmc_slot_config_t slot = slotConfig();
    if (sdmmc_host_init() != ESP_OK) return nullptr;
    if (sdmmc_host_init_slot(host.slot, &slot) != ESP_OK) {
        sdmmc_host_deinit();
        return nullptr;
    }
    static sdmmc_card_t raw;
    if (sdmmc_card_init(&host, &raw) != ESP_OK) {
        sdmmc_host_deinit();
        return nullptr;
    }
    return &raw;
}

bool mount() {
    if (card) return true;
    sdmmc_host_t host = SDMMC_HOST_DEFAULT();
    sdmmc_slot_config_t slot = slotConfig();
    esp_vfs_fat_sdmmc_mount_config_t cfg = {};
    cfg.format_if_mount_failed = false;
    cfg.max_files = 4;
    cfg.allocation_unit_size = 16 * 1024;
    esp_err_t err = esp_vfs_fat_sdmmc_mount(kRoot, &host, &slot, &cfg, &card);
    if (err != ESP_OK) {
        ESP_LOGI(TAG, "no card (%s)", esp_err_to_name(err));
        card = nullptr;
        return false;
    }
    ESP_LOGI(TAG, "mounted, %llu MB", static_cast<unsigned long long>(card->csd.capacity) * card->csd.sector_size / (1024 * 1024));
    return true;
}

bool mounted() { return card != nullptr; }

bool readWavHeader(const std::string& path, WavInfo& out) {
    FILE* f = std::fopen(path.c_str(), "rb");
    if (!f) return false;
    uint8_t h[12];
    bool ok = std::fread(h, 1, 12, f) == 12 && !std::memcmp(h, "RIFF", 4) && !std::memcmp(h + 8, "WAVE", 4);
    int format = 0, bits = 0;
    // Walk the chunks: "fmt " then "data" (others, like LIST, are skipped).
    while (ok) {
        uint8_t ch[8];
        if (std::fread(ch, 1, 8, f) != 8) {
            ok = false;
            break;
        }
        uint32_t size = le32(ch + 4);
        if (!std::memcmp(ch, "fmt ", 4)) {
            uint8_t fmt[16];
            if (size < 16 || std::fread(fmt, 1, 16, f) != 16) {
                ok = false;
                break;
            }
            format = le16(fmt);
            out.channels = le16(fmt + 2);
            out.rate = static_cast<int>(le32(fmt + 4));
            bits = le16(fmt + 14);
            std::fseek(f, static_cast<long>(size - 16 + (size & 1)), SEEK_CUR);
        } else if (!std::memcmp(ch, "data", 4)) {
            out.dataOffset = std::ftell(f);
            out.dataSize = static_cast<long>(size);
            break;
        } else {
            std::fseek(f, static_cast<long>(size + (size & 1)), SEEK_CUR);
        }
    }
    std::fclose(f);
    // 16-bit PCM only (WAVE_FORMAT_EXTENSIBLE is accepted: 0xFFFE).
    return ok && (format == 1 || format == 0xFFFE) && bits == 16 && (out.channels == 1 || out.channels == 2) &&
           out.rate >= 8000 && out.rate <= 48000 && out.dataSize > 0;
}

std::vector<WavInfo> sounds() {
    std::vector<WavInfo> out;
    if (!card) return out;
    std::string dir = std::string(kRoot) + "/sons";
    DIR* d = opendir(dir.c_str());
    if (!d) return out;
    while (dirent* e = readdir(d)) {
        std::string file = e->d_name;
        if (file.size() < 5 || file[0] == '.') continue;
        std::string ext = file.substr(file.size() - 4);
        std::transform(ext.begin(), ext.end(), ext.begin(), ::tolower);
        if (ext != ".wav") continue;
        WavInfo w;
        w.path = dir + "/" + file;
        w.name = displayName(file);
        if (readWavHeader(w.path, w)) out.push_back(w);
        else ESP_LOGW(TAG, "%s: not a 16-bit PCM WAV, skipped", file.c_str());
    }
    closedir(d);
    std::sort(out.begin(), out.end(), [](const WavInfo& a, const WavInfo& b) { return a.name < b.name; });
    return out;
}

}  // namespace sdcard
