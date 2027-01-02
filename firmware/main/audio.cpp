// ES8311 codec over I2S (same setup as Waveshare's demo for this board):
// dictation recording (16 kHz mono 16-bit into a WAV buffer in PSRAM) and
// generated sounds on the speaker (NS4150B amplifier on GPIO39).
#include "audio.h"

#include <cmath>
#include <algorithm>
#include <cstdio>
#include <cstring>
#include <string>

#include "board.h"
#include "driver/i2c_master.h"
#include "driver/i2s_std.h"
#include "esp_codec_dev.h"
#include "esp_codec_dev_defaults.h"
#include "esp_heap_caps.h"
#include "esp_log.h"
#include "esp_random.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include <atomic>

#include "pmic.h"
#include "segmenter.h"
#include "sounds.h"

namespace audio {
namespace {

const char* TAG = "audio";
constexpr int kRate = kSampleRate;
constexpr int kMaxSeconds = 120;
constexpr size_t kHeader = 44;
constexpr size_t kMaxBytes = kHeader + kRate * 2 * kMaxSeconds;
constexpr float kMicGainDb = 18.0f;

i2s_chan_handle_t tx = nullptr, rx = nullptr;
esp_codec_dev_handle_t mic = nullptr, speaker = nullptr;
volatile int playPreset = -1, playVolume = 50;
// File playback (playPreset = kFilePreset).
constexpr int kFilePreset = 1000;
std::string filePath;
long fileOffset = 0, fileSize = 0;
int fileRate = 0, fileChannels = 0;
volatile bool playStop = false, volumeChanged = false;
TaskHandle_t playTask = nullptr;
uint8_t* buffer = nullptr;
volatile size_t length = 0;  // PCM bytes recorded
volatile bool recording = false, finished = false;
volatile int currentLevel = 0;
TaskHandle_t task = nullptr;
// Passages: cut offsets written by the record task, taken by nextPassage.
constexpr int kMaxCuts = 64;
size_t cuts[kMaxCuts];
std::atomic<int> cutCount{0};
int cutsTaken = 0;
size_t lastCut = 0;
volatile bool tailSpeech = true, tailTaken = false, cancelled = false;
constexpr size_t kMinTail = kRate * 2 / 2;  // 0.5 s of PCM

void put32(uint8_t* p, uint32_t v) {
    for (int i = 0; i < 4; i++) p[i] = static_cast<uint8_t>(v >> (8 * i));
}

void put16(uint8_t* p, uint16_t v) {
    p[0] = static_cast<uint8_t>(v);
    p[1] = static_cast<uint8_t>(v >> 8);
}

void writeHeader(size_t pcm) {
    uint8_t* h = buffer;
    std::memcpy(h, "RIFF", 4);
    put32(h + 4, static_cast<uint32_t>(36 + pcm));
    std::memcpy(h + 8, "WAVEfmt ", 8);
    put32(h + 16, 16);
    put16(h + 20, 1);  // PCM
    put16(h + 22, 1);  // mono
    put32(h + 24, kRate);
    put32(h + 28, kRate * 2);
    put16(h + 32, 2);
    put16(h + 34, 16);
    std::memcpy(h + 36, "data", 4);
    put32(h + 40, static_cast<uint32_t>(pcm));
}

bool init() {
    if (mic) return true;
    i2s_chan_config_t chan = I2S_CHANNEL_DEFAULT_CONFIG(I2S_NUM_0, I2S_ROLE_MASTER);
    chan.auto_clear = true;
    if (i2s_new_channel(&chan, &tx, &rx) != ESP_OK) return false;
    i2s_std_config_t std = {};
    std.clk_cfg = I2S_STD_CLK_DEFAULT_CONFIG(kRate);
    std.clk_cfg.mclk_multiple = I2S_MCLK_MULTIPLE_384;
    std.slot_cfg = I2S_STD_PHILIPS_SLOT_DEFAULT_CONFIG(I2S_DATA_BIT_WIDTH_16BIT, I2S_SLOT_MODE_STEREO);
    std.gpio_cfg.mclk = board::kI2sMclk;
    std.gpio_cfg.bclk = board::kI2sBclk;
    std.gpio_cfg.ws = board::kI2sWs;
    std.gpio_cfg.dout = board::kI2sDout;
    std.gpio_cfg.din = board::kI2sDin;
    if (i2s_channel_init_std_mode(tx, &std) != ESP_OK || i2s_channel_init_std_mode(rx, &std) != ESP_OK) return false;

    audio_codec_i2c_cfg_t i2c = {};
    i2c.port = I2C_NUM_0;
    i2c.addr = ES8311_CODEC_DEFAULT_ADDR;
    i2c.bus_handle = pmic::bus();
    const audio_codec_ctrl_if_t* ctrl = audio_codec_new_i2c_ctrl(&i2c);
    const audio_codec_gpio_if_t* gpio = audio_codec_new_gpio();
    if (!ctrl || !gpio) return false;
    es8311_codec_cfg_t es = {};
    es.ctrl_if = ctrl;
    es.gpio_if = gpio;
    es.codec_mode = ESP_CODEC_DEV_WORK_MODE_BOTH;
    es.pa_pin = board::kAmpEnable;
    es.master_mode = false;
    es.use_mclk = true;
    es.hw_gain.pa_voltage = 5.0;
    es.hw_gain.codec_dac_voltage = 3.3;
    const audio_codec_if_t* codec = es8311_codec_new(&es);
    audio_codec_i2s_cfg_t i2s = {};
    i2s.port = I2S_NUM_0;
    i2s.rx_handle = rx;
    i2s.tx_handle = tx;
    const audio_codec_data_if_t* data = audio_codec_new_i2s_data(&i2s);
    if (!codec || !data) return false;
    esp_codec_dev_cfg_t dev = {};
    dev.codec_if = codec;
    dev.data_if = data;
    dev.dev_type = ESP_CODEC_DEV_TYPE_IN;
    mic = esp_codec_dev_new(&dev);
    dev.dev_type = ESP_CODEC_DEV_TYPE_OUT;
    speaker = esp_codec_dev_new(&dev);
    if (!mic || !speaker) return false;
    buffer = static_cast<uint8_t*>(heap_caps_malloc(kMaxBytes, MALLOC_CAP_SPIRAM));
    if (!buffer) return false;
    ESP_LOGI(TAG, "microphone ready");
    return true;
}

void recordTask(void*) {
    esp_codec_dev_sample_info_t fs = {};
    fs.sample_rate = kRate;
    fs.channel = 1;
    fs.bits_per_sample = 16;
    bool ok = esp_codec_dev_open(mic, &fs) == ESP_CODEC_DEV_OK;
    if (ok) esp_codec_dev_set_in_gain(mic, kMicGainDb);
    constexpr size_t kChunk = 1024;  // 32 ms
    // The codec clicks when it starts: drop the first 128 ms.
    for (int i = 0; ok && i < 4; i++) esp_codec_dev_read(mic, buffer + kHeader, kChunk);
    static_assert(kChunk / 2 * 1000 / kRate == farouk::Segmenter::kChunkMs, "segmenter chunk");
    farouk::Segmenter seg;
    while (ok && recording && kHeader + length + kChunk <= kMaxBytes) {
        uint8_t* dst = buffer + kHeader + length;
        if (esp_codec_dev_read(mic, dst, kChunk) != ESP_CODEC_DEV_OK) break;
        // Level: RMS of the chunk on a log scale (about -60..0 dBFS -> 0..100).
        const int16_t* s = reinterpret_cast<const int16_t*>(dst);
        double sum = 0;
        for (size_t i = 0; i < kChunk / 2; i++) sum += static_cast<double>(s[i]) * s[i];
        double rms = std::sqrt(sum / (kChunk / 2)) / 32768.0;
        double db = rms > 0 ? 20 * std::log10(rms) : -90;
        currentLevel = static_cast<int>(std::fmax(0, std::fmin(100, (db + 60) * 100 / 60)));
        length += kChunk;
        int n = cutCount.load(std::memory_order_relaxed);
        if (seg.feed(db) && n < kMaxCuts) {
            cuts[n] = length;
            cutCount.store(n + 1, std::memory_order_release);
            ESP_LOGI(TAG, "passage %d ends at %u ms (noise %.0f dB)", n + 1,
                     static_cast<unsigned>(length / 2 * 1000 / kRate), seg.noiseFloor());
        }
    }
    // The rest is sent if it holds speech, or if nothing was ever detected
    // (a quiet voice: better send it all, as before passages).
    tailSpeech = seg.hasSpeech() || seg.cuts() == 0;
    if (ok) esp_codec_dev_close(mic);
    writeHeader(length);
    recording = false;
    finished = true;
    currentLevel = 0;
    task = nullptr;
    vTaskDelete(nullptr);
}


// Looped WAV file, with a 0.5 s fade-in and a 0.3 s fade-out.
void fileLoop(void*) {
    FILE* f = std::fopen(filePath.c_str(), "rb");
    esp_codec_dev_sample_info_t fs = {};
    fs.sample_rate = static_cast<uint32_t>(fileRate);
    fs.channel = static_cast<uint8_t>(fileChannels);
    fs.bits_per_sample = 16;
    if (!f || esp_codec_dev_open(speaker, &fs) != ESP_CODEC_DEV_OK) {
        ESP_LOGE(TAG, "cannot play %s", filePath.c_str());
        if (f) std::fclose(f);
        playPreset = -1;
        playTask = nullptr;
        vTaskDelete(nullptr);
    }
    esp_codec_dev_set_out_vol(speaker, playVolume);
    static int16_t chunk[2048];
    static char ioBuf[16384];
    setvbuf(f, ioBuf, _IOFBF, sizeof ioBuf);
    std::fseek(f, fileOffset, SEEK_SET);
    long left = fileSize;
    const float step = 1.0f / (fileRate * fileChannels * 0.5f);
    float gain = 0, fadeStep = step;
    bool fading = false;
    while (true) {
        if (playStop && !fading) {
            fading = true;
            fadeStep = -(gain / (fileRate * fileChannels * 0.3f) + 1e-6f);
        }
        if (volumeChanged) {
            volumeChanged = false;
            esp_codec_dev_set_out_vol(speaker, playVolume);
        }
        size_t want = std::min<long>(sizeof chunk, left) & ~1L;
        size_t got = std::fread(chunk, 1, want, f);
        if (got == 0) {  // end of the data: loop
            std::fseek(f, fileOffset, SEEK_SET);
            left = fileSize;
            continue;
        }
        left -= static_cast<long>(got);
        size_t n = got / 2;
        for (size_t i = 0; i < n; i++) {
            gain = std::fmin(1.0f, std::fmax(0.0f, gain + fadeStep));
            chunk[i] = static_cast<int16_t>(chunk[i] * gain);
        }
        if (esp_codec_dev_write(speaker, chunk, static_cast<int>(got)) != ESP_CODEC_DEV_OK) break;
        if (fading && gain <= 0) break;
    }
    std::fclose(f);
    esp_codec_dev_close(speaker);
    playPreset = -1;
    playTask = nullptr;
    vTaskDelete(nullptr);
}

void playLoop(void*) {
    esp_codec_dev_sample_info_t fs = {};
    fs.sample_rate = kRate;
    fs.channel = 1;
    fs.bits_per_sample = 16;
    if (esp_codec_dev_open(speaker, &fs) != ESP_CODEC_DEV_OK) {
        ESP_LOGE(TAG, "speaker open failed");
        playPreset = -1;
        playTask = nullptr;
        vTaskDelete(nullptr);
    }
    esp_codec_dev_set_out_vol(speaker, playVolume);
    farouk::sounds::Generator gen(playPreset, kRate, esp_random());
    static int16_t chunk[512];  // 32 ms
    bool fading = false;
    while (!gen.done()) {
        if (playStop && !fading) {
            gen.fadeOut(300);
            fading = true;
        }
        if (volumeChanged) {
            volumeChanged = false;
            esp_codec_dev_set_out_vol(speaker, playVolume);
        }
        gen.fill(chunk, 512);
        if (esp_codec_dev_write(speaker, chunk, sizeof chunk) != ESP_CODEC_DEV_OK) break;
    }
    esp_codec_dev_close(speaker);
    playPreset = -1;
    playTask = nullptr;
    vTaskDelete(nullptr);
}

}  // namespace

bool play(int preset, int volume) {
    if (preset < 0 || preset >= farouk::sounds::kCount || !init()) return false;
    if (playTask) stopPlay();
    playVolume = volume;
    playStop = false;
    volumeChanged = false;
    playPreset = preset;
    if (xTaskCreatePinnedToCore(playLoop, "sound", 6144, nullptr, 11, &playTask, 1) != pdPASS) {
        playPreset = -1;
        return false;
    }
    ESP_LOGI(TAG, "playing %s at %d %%", farouk::sounds::name(preset), volume);
    return true;
}

bool playFile(const char* path, long offset, long size, int rate, int channels, int volume) {
    if (!init()) return false;
    if (playTask) stopPlay();
    filePath = path;
    fileOffset = offset;
    fileSize = size;
    fileRate = rate;
    fileChannels = channels;
    playVolume = volume;
    playStop = false;
    volumeChanged = false;
    playPreset = kFilePreset;
    if (xTaskCreatePinnedToCore(fileLoop, "sound", 6144, nullptr, 11, &playTask, 1) != pdPASS) {
        playPreset = -1;
        return false;
    }
    ESP_LOGI(TAG, "playing %s (%d Hz, %d ch) at %d %%", path, rate, channels, volume);
    return true;
}

void stopPlay() {
    if (!playTask) return;
    playStop = true;
    for (int i = 0; i < 100 && playTask; i++) vTaskDelay(pdMS_TO_TICKS(10));
}

int playing() { return playTask ? playPreset : -1; }

void setVolume(int volume) {
    playVolume = volume;
    volumeChanged = true;
}

bool start() {
    if (recording || !init()) {
        ESP_LOGE(TAG, "microphone unavailable");
        return false;
    }
    length = 0;
    finished = false;
    cutCount.store(0);
    cutsTaken = 0;
    lastCut = 0;
    tailSpeech = true;
    tailTaken = false;
    cancelled = false;
    recording = true;
    if (xTaskCreatePinnedToCore(recordTask, "record", 6144, nullptr, 12, &task, 1) != pdPASS) {
        recording = false;
        return false;
    }
    return true;
}

void stop() {
    recording = false;
    // The task finishes its chunk (32 ms) and writes the WAV header.
    for (int i = 0; i < 50 && !finished; i++) vTaskDelay(pdMS_TO_TICKS(10));
    ESP_LOGI(TAG, "recorded %u ms", static_cast<unsigned>(elapsedMs()));
}

void cancel() {
    cancelled = true;  // nextPassage gives nothing more
    stop();
    finished = false;
    length = 0;
}

bool nextPassage(size_t& from, size_t& to) {
    if (cancelled) return false;
    if (cutsTaken < cutCount.load(std::memory_order_acquire)) {
        from = lastCut;
        to = cuts[cutsTaken++];
        lastCut = to;
        return true;
    }
    if (!finished || tailTaken) return false;
    tailTaken = true;
    if (!tailSpeech || length < lastCut + kMinTail) return false;
    from = lastCut;
    to = length;
    lastCut = to;
    return true;
}

bool passagesDone() {
    if (cancelled) return true;
    return finished && tailTaken && cutsTaken >= cutCount.load(std::memory_order_acquire);
}

const uint8_t* pcm() { return buffer ? buffer + kHeader : nullptr; }

uint32_t elapsedMs() { return static_cast<uint32_t>(length / 2 * 1000 / kRate); }

int level() { return currentLevel; }

const uint8_t* wav(size_t& size) {
    if (!finished || length == 0) {
        size = 0;
        return nullptr;
    }
    size = kHeader + length;
    return buffer;
}

}  // namespace audio
