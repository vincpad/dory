// Rocker and BOOT: debounced, turned into short / long / repeat / hold events.
#pragma once
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "ui.h"

namespace buttons {
// Events go to queue (farouk::Event). swapUpDown: the screen is turned around
// (flipped), so the rocker's "up" key points down.
void start(QueueHandle_t queue);
void setSwapUpDown(bool swap);
// True while a key is down (no sleep then).
bool anyDown();
}  // namespace buttons
