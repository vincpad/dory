// 1-bit drawing surface in portrait (480 x 800), stored directly in the
// panel's landscape frame layout (800 x 480, 100 bytes per row, leftmost
// pixel in bit 7, a set bit is white: waveshare/epaper_3in97).
#pragma once
#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

#include "fonts.h"

namespace farouk {

enum class Color : uint8_t { Black, White };

inline Color invert(Color c) { return c == Color::Black ? Color::White : Color::Black; }

class Canvas {
public:
    static constexpr int kWidth = 480;  // logical, portrait
    static constexpr int kHeight = 800;
    static constexpr int kPanelWidth = 800;
    static constexpr int kPanelHeight = 480;
    static constexpr int kRowBytes = kPanelWidth / 8;
    static constexpr int kBytes = kRowBytes * kPanelHeight;  // 48000

    // buffer: kBytes. flipped: the other portrait orientation (180°), chosen
    // in the settings so that ▲ goes up whatever side the rocker is on.
    Canvas(uint8_t* buffer, bool flipped) : buf_(buffer), flipped_(flipped) {}

    uint8_t* data() { return buf_; }
    const uint8_t* data() const { return buf_; }
    bool flipped() const { return flipped_; }

    void clear(Color c = Color::White);
    void pixel(int x, int y, Color c);
    bool black(int x, int y) const;

    void fillRect(int x, int y, int w, int h, Color c);
    void rect(int x, int y, int w, int h, int thickness, Color c);
    void fillRoundRect(int x, int y, int w, int h, int r, Color c);
    void roundRect(int x, int y, int w, int h, int r, int thickness, Color c);
    void dashedRect(int x, int y, int w, int h, int thickness, int dash, int gap, Color c);
    void fillCircle(int cx, int cy, int r, Color c);
    void circle(int cx, int cy, int r, int thickness, Color c);
    void line(int x0, int y0, int x1, int y1, int thickness, Color c);
    void hline(int x, int y, int w, int thickness, Color c) { fillRect(x, y, w, thickness, c); }

    // Text at a baseline; returns the advance. letterSpacing in px.
    int text(int x, int baseline, std::string_view s, const Font& f, Color c, int letterSpacing = 0);
    int textRight(int right, int baseline, std::string_view s, const Font& f, Color c);
    int textCenter(int cx, int baseline, std::string_view s, const Font& f, Color c);

    static int textWidth(std::string_view s, const Font& f, int letterSpacing = 0);
    // s shortened with « … » to fit maxWidth.
    static std::string ellipsize(std::string_view s, const Font& f, int maxWidth);
    // Word wrap into at most maxLines lines, the last one ellipsized.
    static std::vector<std::string> wrap(std::string_view s, const Font& f, int maxWidth, int maxLines);

private:
    uint8_t* buf_;
    bool flipped_;
};

// UTF-8 decoding: next code point at s[i], advancing i (U+FFFD on errors).
uint32_t nextCodepoint(std::string_view s, size_t& i);

}  // namespace farouk
