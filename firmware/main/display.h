// The e-paper panel: pushes frames with the cheapest refresh that keeps the
// image clean (partial for small changes, a full refresh now and then).
#pragma once
#include <cstdint>
#include "ui.h"

namespace display {
bool init();
// frame: Canvas::kBytes. Partial redraws only the changed rectangle.
void show(const uint8_t* frame, farouk::Refresh mode);
// Full refresh (ambient screen before sleep), then the panel sleeps.
void showAndSleep(const uint8_t* frame);
}  // namespace display
