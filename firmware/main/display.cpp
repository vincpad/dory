#include "display.h"

#include <algorithm>
#include <cstring>

#include "board.h"
#include "driver/spi_master.h"
#include "epaper_3in97.h"
#include "esp_heap_caps.h"
#include "esp_log.h"

namespace display {
namespace {

const char* TAG = "display";
constexpr int kMaxPartials = 10;  // then a full refresh clears the ghosting

epaper_3in97_handle_t panel = nullptr;
uint8_t* shown = nullptr;  // what the panel shows
uint8_t* window = nullptr;
int partials = 0;
int fasts = 0;
bool awake = false;

bool wake() {
    if (awake) return true;
    esp_err_t err = epaper_3in97_init(panel);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "panel init: %s (BUSY=%d)", esp_err_to_name(err), gpio_get_level(board::kEpdBusy));
        return false;
    }
    awake = true;
    return true;
}

void full(const uint8_t* frame, bool clean) {
    if (!wake()) return;
    // A real full refresh every 5 screen changes, fast ones in between.
    esp_err_t err = (clean || ++fasts % 5 == 0) ? epaper_3in97_display(panel, frame, farouk::Canvas::kBytes)
                                                 : epaper_3in97_display_fast(panel, frame, farouk::Canvas::kBytes);
    if (err != ESP_OK) ESP_LOGE(TAG, "refresh: %s", esp_err_to_name(err));
    std::memcpy(shown, frame, farouk::Canvas::kBytes);
    partials = 0;
}

}  // namespace

bool init() {
    spi_bus_config_t bus = {};
    bus.mosi_io_num = board::kEpdMosi;
    bus.miso_io_num = -1;
    bus.sclk_io_num = board::kEpdSck;
    bus.quadwp_io_num = -1;
    bus.quadhd_io_num = -1;
    bus.max_transfer_sz = EPAPER_3IN97_TRANSFER_BYTES * 4;
    if (spi_bus_initialize(SPI2_HOST, &bus, SPI_DMA_CH_AUTO) != ESP_OK) return false;
    epaper_3in97_config_t cfg = {};
    cfg.spi_host = SPI2_HOST;
    cfg.cs_gpio = board::kEpdCs;
    cfg.dc_gpio = board::kEpdDc;
    cfg.reset_gpio = board::kEpdRst;
    cfg.busy_gpio = board::kEpdBusy;
    cfg.clock_hz = 10 * 1000 * 1000;
    if (epaper_3in97_new(&cfg, &panel) != ESP_OK) return false;
    shown = static_cast<uint8_t*>(heap_caps_malloc(farouk::Canvas::kBytes, MALLOC_CAP_SPIRAM));
    window = static_cast<uint8_t*>(heap_caps_malloc(farouk::Canvas::kBytes, MALLOC_CAP_SPIRAM));
    if (!shown || !window) return false;
    std::memset(shown, 0, farouk::Canvas::kBytes);  // forces a full first frame
    partials = kMaxPartials;
    return wake();
}

void show(const uint8_t* frame, farouk::Refresh mode) {
    if (mode == farouk::Refresh::None || !panel) return;
    if (mode == farouk::Refresh::Full || partials >= kMaxPartials) {
        full(frame, false);
        return;
    }
    // Bounding box of the changed bytes, in panel coordinates.
    constexpr int R = farouk::Canvas::kRowBytes, H = farouk::Canvas::kPanelHeight;
    int top = H, bottom = -1, left = R, right = -1;
    for (int y = 0; y < H; y++) {
        const uint8_t* a = frame + y * R;
        const uint8_t* b = shown + y * R;
        if (std::memcmp(a, b, R) == 0) continue;
        top = std::min(top, y);
        bottom = y;
        for (int x = 0; x < R; x++)
            if (a[x] != b[x]) {
                left = std::min(left, x);
                right = std::max(right, x);
            }
    }
    if (bottom < 0) return;  // nothing changed
    if (!wake()) return;
    int wb = right - left + 1, h = bottom - top + 1;
    // Full refreshes write rows with Y decrementing (data entry 0x01), partial
    // ones with Y incrementing (0x03): in partial mode, frame row r is gate
    // H - 1 - r. Send the window bottom row first, at the mirrored position,
    // or it shows upside down (mirrored left/right in portrait).
    for (int y = 0; y < h; y++) std::memcpy(window + y * wb, frame + (bottom - y) * R + left, wb);
    esp_err_t err = epaper_3in97_display_partial(panel, left * 8, H - 1 - bottom, wb * 8, h, window, wb * h);
    if (err != ESP_OK) {
        ESP_LOGW(TAG, "partial: %s, full refresh instead", esp_err_to_name(err));
        full(frame, false);
        return;
    }
    std::memcpy(shown, frame, farouk::Canvas::kBytes);
    partials++;
}

void showAndSleep(const uint8_t* frame) {
    full(frame, true);
    if (awake) {
        epaper_3in97_sleep(panel);
        awake = false;
    }
}

}  // namespace display
