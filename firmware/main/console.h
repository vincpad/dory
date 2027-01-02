// Debug console on the USB port: Wi-Fi and server settings, simulated
// buttons, screenshots (docs: firmware/README.md).
#pragma once
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"

namespace console {
struct Command {
    char line[192];
};
// Button commands go to events (farouk::Event), the others to commands.
void start(QueueHandle_t events, QueueHandle_t commands);
// Prints the frame as base64 between SHOT-BEGIN / SHOT-END lines.
void printShot(const uint8_t* frame, size_t size);
}  // namespace console
