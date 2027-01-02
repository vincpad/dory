#pragma once
#include <string>
#include "canvas.h"

// Writes the logical (portrait) image of the canvas as an 8-bit gray PNG.
bool writePng(const farouk::Canvas& c, const std::string& path);
