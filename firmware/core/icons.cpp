#include "icons.h"

#include <cmath>

namespace farouk::icons {

void tasks(Canvas& c, int x, int y, Color col) {
    c.roundRect(x, y, 40, 40, 6, 4, col);
    c.line(x + 9, y + 20, x + 17, y + 29, 5, col);
    c.line(x + 17, y + 29, x + 32, y + 10, 5, col);
}

void book(Canvas& c, int x, int y, Color col) {
    // Two pages meeting at the spine.
    c.rect(x, y + 4, 19, 32, 3, col);
    c.rect(x + 21, y + 4, 19, 32, 3, col);
    c.fillRect(x + 18, y + 2, 4, 36, col);
}

void wave(Canvas& c, int x, int y, Color col) {
    int prevX = x, prevY = y + 20;
    for (int i = 1; i <= 40; i++) {
        int px = x + i;
        int py = y + 20 - static_cast<int>(std::lround(12 * std::sin(i * 3.14159 / 10)));
        c.line(prevX, prevY, px, py, 4, col);
        prevX = px;
        prevY = py;
    }
}

void gear(Canvas& c, int x, int y, Color col) {
    int cx = x + 20, cy = y + 20;
    c.circle(cx, cy, 13, 4, col);
    c.fillCircle(cx, cy, 4, col);
    for (int k = 0; k < 8; k++) {
        double a = k * 3.14159 / 4;
        int x0 = cx + static_cast<int>(std::lround(13 * std::cos(a)));
        int y0 = cy + static_cast<int>(std::lround(13 * std::sin(a)));
        int x1 = cx + static_cast<int>(std::lround(19 * std::cos(a)));
        int y1 = cy + static_cast<int>(std::lround(19 * std::sin(a)));
        c.line(x0, y0, x1, y1, 5, col);
    }
}

void usb(Canvas& c, int x, int y, Color col) {
    // Card outline with the cut corner at the top right, then the contacts.
    int l = x + 6, r = x + 34, t = y + 2, b = y + 38;
    c.line(l, t, r - 10, t, 4, col);
    c.line(r - 10, t, r, t + 10, 4, col);
    c.line(r, t + 10, r, b, 4, col);
    c.line(r, b, l, b, 4, col);
    c.line(l, b, l, t, 4, col);
    for (int k = 0; k < 3; k++) c.fillRect(l + 6 + k * 6, t + 6, 3, 9, col);
}

void micDisc(Canvas& c, int cx, int cy, int r) {
    const Color W = Color::White;
    c.fillCircle(cx, cy, r, Color::Black);
    int s = r * 22 / 90;  // capsule half width
    c.fillRoundRect(cx - s, cy - r * 56 / 90, 2 * s, r * 76 / 90, s, W);
    // Cradle: a U under the capsule, then the stem and the base.
    int ur = r * 40 / 90, t = r * 8 / 90;
    for (int a = 0; a <= 180; a += 3) {
        double rad = a * 3.14159 / 180;
        int px = cx + static_cast<int>(std::lround(ur * std::cos(rad)));
        int py = cy + static_cast<int>(std::lround(ur * std::sin(rad) * 1.1));
        c.fillCircle(px, py, t / 2, W);
    }
    c.fillRect(cx - t / 2, cy + ur + ur / 10, t, r * 22 / 90, W);
    c.fillRect(cx - r * 22 / 90, cy + ur + ur / 10 + r * 20 / 90, r * 44 / 90, t, W);
}

}  // namespace farouk::icons
