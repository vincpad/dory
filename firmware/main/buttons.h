// Rocker and BOOT: debounced, turned into short / long / repeat / hold events.
#pragma once
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "ui.h"

namespace buttons {
// Events go to queue (dory::Event). swapUpDown: the screen is upside down.
void start(QueueHandle_t queue);
void setSwapUpDown(bool swap);
// True while a key is down (no sleep then).
bool anyDown();
}  // namespace buttons
