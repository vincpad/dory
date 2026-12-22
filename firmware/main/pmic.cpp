#include "pmic.h"

#include <cstdio>

#include "board.h"
#include "driver/gpio.h"
#include "driver/i2c_master.h"
#include "esp_log.h"

namespace pmic {
namespace {

const char* TAG = "pmic";
i2c_master_bus_handle_t busHandle = nullptr;
i2c_master_dev_handle_t dev = nullptr;

int reg(uint8_t r) {
    uint8_t v = 0;
    if (!dev || i2c_master_transmit_receive(dev, &r, 1, &v, 1, 100) != ESP_OK) return -1;
    return v;
}

}  // namespace

bool init() {
    i2c_master_bus_config_t cfg = {};
    cfg.i2c_port = I2C_NUM_0;
    cfg.sda_io_num = board::kI2cSda;
    cfg.scl_io_num = board::kI2cScl;
    cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    cfg.glitch_ignore_cnt = 7;
    cfg.flags.enable_internal_pullup = true;
    if (i2c_new_master_bus(&cfg, &busHandle) != ESP_OK) return false;
    i2c_device_config_t d = {};
    d.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    d.device_address = 0x34;
    d.scl_speed_hz = 400000;
    if (i2c_master_bus_add_device(busHandle, &d, &dev) != ESP_OK) return false;
    int status = reg(0x00);
    ESP_LOGI(TAG, "AXP2101 status 0x%02x", status);
    return status >= 0;
}

int batteryPercent() {
    int v = reg(0xA4);  // fuel gauge, %
    return v < 0 || v > 100 ? -1 : v;
}

void enableKeyIrq() {
    gpio_config_t io = {};
    io.pin_bit_mask = 1ULL << board::kPmicIrq;
    io.mode = GPIO_MODE_INPUT;
    io.pull_up_en = GPIO_PULLUP_ENABLE;
    gpio_config(&io);
    int en = reg(0x41);  // IRQ enable 2: bit 3 short press, bit 2 long press
    if (en >= 0) {
        uint8_t w[2] = {0x41, static_cast<uint8_t>(en | 0x08)};
        i2c_master_transmit(dev, w, 2, 100);
    }
    for (uint8_t r : {0x48, 0x49, 0x4A}) {  // clear pending IRQs (write 1 to clear)
        uint8_t w[2] = {r, 0xFF};
        i2c_master_transmit(dev, w, 2, 100);
    }
}

bool takeShortPress() {
    if (!dev || gpio_get_level(board::kPmicIrq) != 0) return false;  // IRQ line idle (high)
    int st = reg(0x49);
    for (uint8_t r : {0x48, 0x49, 0x4A}) {
        uint8_t w[2] = {r, 0xFF};
        i2c_master_transmit(dev, w, 2, 100);
    }
    return st >= 0 && (st & 0x08);
}

bool usbPowered() {
    int v = reg(0x00);
    return v >= 0 && (v & 0x20);  // VBUS good
}

std::string dump() {
    char buf[256];
    std::snprintf(buf, sizeof buf,
                  "PMIC status0=0x%02x status1=0x%02x dcdc_en=0x%02x ldo_en0=0x%02x ldo_en1=0x%02x "
                  "aldo1=0x%02x aldo2=0x%02x aldo3=0x%02x aldo4=0x%02x bldo1=0x%02x bldo2=0x%02x batt=%d%%",
                  reg(0x00), reg(0x01), reg(0x80), reg(0x90), reg(0x91), reg(0x92), reg(0x93), reg(0x94), reg(0x95),
                  reg(0x96), reg(0x97), batteryPercent());
    return buf;
}

void* bus() { return busHandle; }

}  // namespace pmic
