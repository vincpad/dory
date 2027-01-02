// Wi-Fi and server setup from a phone (core/setup.h): the device opens an
// access point « Farouk-XXXX » (WPA2, password on the screen), answers every
// DNS name with itself so phones open the setup page (captive portal), and
// serves that page at http://192.168.4.1.
#pragma once
#include "setup.h"

namespace setupap {
void start();  // returns at once; the work runs in a background task
farouk::SetupState state();
void stop();   // closes the access point, back to the saved Wi-Fi
bool active();
}  // namespace setupap
