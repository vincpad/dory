// Waveshare ESP32-S3-ePaper-3.97 pins (docs.waveshare.com/ESP32-S3-ePaper-3.97,
// confirmed against Waveshare's ESP-IDF demo).
#pragma once
#include "driver/gpio.h"

namespace board {
constexpr gpio_num_t kEpdSck = GPIO_NUM_11, kEpdMosi = GPIO_NUM_12, kEpdCs = GPIO_NUM_10;
constexpr gpio_num_t kEpdDc = GPIO_NUM_9, kEpdRst = GPIO_NUM_46, kEpdBusy = GPIO_NUM_3;
// Rocker (active low) and BOOT.
constexpr gpio_num_t kKeyUp = GPIO_NUM_4, kKeyOk = GPIO_NUM_5, kKeyDown = GPIO_NUM_6, kKeyBoot = GPIO_NUM_0;
// I2C bus: AXP2101 PMIC (0x34), PCF85063 RTC, ES8311 codec, QMI8658, SHTC3.
constexpr gpio_num_t kI2cSda = GPIO_NUM_41, kI2cScl = GPIO_NUM_42;
constexpr gpio_num_t kPmicIrq = GPIO_NUM_38;  // PWR key
// ES8311 over I2S.
constexpr gpio_num_t kI2sMclk = GPIO_NUM_13, kI2sBclk = GPIO_NUM_14, kI2sWs = GPIO_NUM_47;
constexpr gpio_num_t kI2sDin = GPIO_NUM_21, kI2sDout = GPIO_NUM_48, kAmpEnable = GPIO_NUM_39;
}  // namespace board
