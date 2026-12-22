// Rocker and BOOT: debounced, turned into short / long / repeat / hold events.
#pragma once
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "ui.h"

namespace buttons {
// Events go to queue (dory::Event). swapUpDown: the rocker's "up" key points
// down in the current orientation (default portrait, rocker on the left).
void start(QueueHandle_t queue);
void setSwapUpDown(bool swap);
// True while a key is down (no sleep then).
bool anyDown();
}  // namespace buttons
