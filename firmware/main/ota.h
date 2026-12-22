// Firmware update (OTA) from the Dory server: GET /api/display/firmware gives
// the offered version, size and SHA-256; GET /api/display/firmware/dory.bin
// streams the image into the other OTA slot. Both run in a background task.
// With bootloader rollback on, a new image that does not confirm itself
// (markValid) is replaced by the previous one at the next reset.
#pragma once
#include "ui.h"

namespace ota {

void check();    // returns at once
void install();  // the version found by check()
dory::UpdateState state();
// First boot of a new image: confirm it once the device works (main loop
// running, display shown). No-op otherwise.
void markValid();
void restart();

}  // namespace ota
