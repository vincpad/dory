// AXP2101 power manager (I2C 0x34): battery level and rail diagnostics.
#pragma once
#include <string>

namespace pmic {
bool init();          // I2C bus (shared with the RTC and the codec)
int batteryPercent();  // -1 unknown
bool usbPowered();
// PWR key: short presses raise the AXP2101 IRQ line (GPIO38).
void enableKeyIrq();
bool takeShortPress();  // true once per short press
std::string dump();   // registers, for the console
void* bus();          // i2c_master_bus_handle_t, for the codec
}  // namespace pmic
