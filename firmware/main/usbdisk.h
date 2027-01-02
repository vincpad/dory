// The microSD as a USB mass-storage drive (Sons → Carte SD sur l'ordinateur).
// The ESP32-S3 has one USB PHY: TinyUSB takes it from the USB-Serial-JTAG,
// so the serial console is gone until the device restarts.
#pragma once
#include "ui.h"

namespace usbdisk {

void start();  // stops the sound first (it reads the card)
farouk::UsbDisk state();

}  // namespace usbdisk
