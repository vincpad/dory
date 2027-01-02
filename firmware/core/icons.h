// Icons drawn with the canvas primitives (no bitmaps to maintain).
#pragma once
#include "canvas.h"

namespace farouk::icons {

// 40 x 40 icons at (x, y) for the app list.
void tasks(Canvas& c, int x, int y, Color col);
void book(Canvas& c, int x, int y, Color col);
void wave(Canvas& c, int x, int y, Color col);
void gear(Canvas& c, int x, int y, Color col);
// A memory card (microSD on the computer).
void usb(Canvas& c, int x, int y, Color col);
// Black disc of radius r with a white microphone (dictation screens).
void micDisc(Canvas& c, int cx, int cy, int r);

}  // namespace farouk::icons
