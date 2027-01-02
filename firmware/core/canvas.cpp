#include "canvas.h"

#include <algorithm>
#include <cstring>
#include <cstdlib>

namespace farouk {

const Glyph* Font::find(uint32_t cp) const {
    int lo = 0, hi = count - 1;
    while (lo <= hi) {
        int mid = (lo + hi) / 2;
        if (glyphs[mid].codepoint == cp) return &glyphs[mid];
        if (glyphs[mid].codepoint < cp) lo = mid + 1; else hi = mid - 1;
    }
    return nullptr;
}

uint32_t nextCodepoint(std::string_view s, size_t& i) {
    auto b = static_cast<uint8_t>(s[i++]);
    if (b < 0x80) return b;
    int extra = b >= 0xF0 ? 3 : b >= 0xE0 ? 2 : b >= 0xC0 ? 1 : -1;
    if (extra < 0) return 0xFFFD;
    uint32_t cp = b & (0x3F >> extra);
    for (int k = 0; k < extra; k++) {
        if (i >= s.size() || (static_cast<uint8_t>(s[i]) & 0xC0) != 0x80) return 0xFFFD;
        cp = (cp << 6) | (static_cast<uint8_t>(s[i++]) & 0x3F);
    }
    return cp;
}

void Canvas::clear(Color c) { std::memset(buf_, c == Color::White ? 0xFF : 0x00, kBytes); }

void Canvas::pixel(int x, int y, Color c) {
    if (x < 0 || y < 0 || x >= kWidth || y >= kHeight) return;
    // Portrait to landscape: a quarter turn, or the opposite one.
    int px = flipped_ ? kPanelWidth - 1 - y : y;
    int py = flipped_ ? x : kPanelHeight - 1 - x;
    uint8_t& byte = buf_[py * kRowBytes + px / 8];
    uint8_t mask = 0x80 >> (px % 8);
    if (c == Color::White) byte |= mask; else byte &= static_cast<uint8_t>(~mask);
}

bool Canvas::black(int x, int y) const {
    if (x < 0 || y < 0 || x >= kWidth || y >= kHeight) return false;
    int px = flipped_ ? kPanelWidth - 1 - y : y;
    int py = flipped_ ? x : kPanelHeight - 1 - x;
    return (buf_[py * kRowBytes + px / 8] & (0x80 >> (px % 8))) == 0;
}

void Canvas::fillRect(int x, int y, int w, int h, Color c) {
    int x0 = std::max(0, x), y0 = std::max(0, y);
    int x1 = std::min(kWidth, x + w), y1 = std::min(kHeight, y + h);
    for (int yy = y0; yy < y1; yy++)
        for (int xx = x0; xx < x1; xx++) pixel(xx, yy, c);
}

void Canvas::rect(int x, int y, int w, int h, int t, Color c) {
    fillRect(x, y, w, t, c);
    fillRect(x, y + h - t, w, t, c);
    fillRect(x, y, t, h, c);
    fillRect(x + w - t, y, t, h, c);
}

void Canvas::fillRoundRect(int x, int y, int w, int h, int r, Color c) {
    r = std::min({r, w / 2, h / 2});
    for (int yy = 0; yy < h; yy++) {
        int inset = 0;
        int dy = yy < r ? r - yy - 1 : (yy >= h - r ? yy - (h - r) : -1);
        if (dy >= 0) {
            // Width of the arc row: r - sqrt(r^2 - dy^2), rounded.
            int dx = 0;
            while ((dx + 1) * (dx + 1) + dy * dy <= r * r) dx++;
            inset = r - dx;
        }
        fillRect(x + inset, y + yy, w - 2 * inset, 1, c);
    }
}

void Canvas::roundRect(int x, int y, int w, int h, int r, int t, Color c) {
    // Ring between the outer and the inner rounded rectangles.
    for (int yy = 0; yy < h; yy++) {
        for (int xx = 0; xx < w; xx++) {
            auto inside = [&](int ox, int oy, int ow, int oh, int rr) {
                int px = xx - ox, py = yy - oy;
                if (px < 0 || py < 0 || px >= ow || py >= oh) return false;
                int cx = px < rr ? rr - 1 - px : (px >= ow - rr ? px - (ow - rr) : -1);
                int cy = py < rr ? rr - 1 - py : (py >= oh - rr ? py - (oh - rr) : -1);
                if (cx < 0 || cy < 0) return true;
                return cx * cx + cy * cy < rr * rr;
            };
            int ri = std::max(0, r - t);
            if (inside(0, 0, w, h, r) && !inside(t, t, w - 2 * t, h - 2 * t, ri)) pixel(x + xx, y + yy, c);
        }
    }
}

void Canvas::dashedRect(int x, int y, int w, int h, int t, int dash, int gap, Color c) {
    for (int i = 0; i < w; i += dash + gap) {
        int len = std::min(dash, w - i);
        fillRect(x + i, y, len, t, c);
        fillRect(x + i, y + h - t, len, t, c);
    }
    for (int i = 0; i < h; i += dash + gap) {
        int len = std::min(dash, h - i);
        fillRect(x, y + i, t, len, c);
        fillRect(x + w - t, y + i, t, len, c);
    }
}

void Canvas::fillCircle(int cx, int cy, int r, Color c) {
    for (int dy = -r; dy <= r; dy++)
        for (int dx = -r; dx <= r; dx++)
            if (dx * dx + dy * dy <= r * r) pixel(cx + dx, cy + dy, c);
}

void Canvas::circle(int cx, int cy, int r, int t, Color c) {
    int ri = r - t;
    for (int dy = -r; dy <= r; dy++)
        for (int dx = -r; dx <= r; dx++) {
            int d = dx * dx + dy * dy;
            if (d <= r * r && d > ri * ri) pixel(cx + dx, cy + dy, c);
        }
}

void Canvas::line(int x0, int y0, int x1, int y1, int t, Color c) {
    int dx = std::abs(x1 - x0), sx = x0 < x1 ? 1 : -1;
    int dy = -std::abs(y1 - y0), sy = y0 < y1 ? 1 : -1;
    int err = dx + dy, r = t / 2;
    for (;;) {
        if (t <= 1) pixel(x0, y0, c); else fillCircle(x0, y0, r, c);
        if (x0 == x1 && y0 == y1) break;
        int e2 = 2 * err;
        if (e2 >= dy) { err += dy; x0 += sx; }
        if (e2 <= dx) { err += dx; y0 += sy; }
    }
}

namespace {

// Symbols missing from Inter, drawn at the cap height of the font: ▲ ▼ ▶ ● ⟳ ↻.
bool isSymbol(uint32_t cp) {
    return cp == 0x25B2 || cp == 0x25BC || cp == 0x25B6 || cp == 0x25CF || cp == 0x27F3 || cp == 0x21BB;
}

int symbolSize(const Font& f) { return f.ascent * 7 / 10; }

int symbolAdvance(const Font& f) { return symbolSize(f) + f.ascent / 5; }

void drawSymbol(Canvas& c, uint32_t cp, int x, int baseline, const Font& f, Color col) {
    int s = symbolSize(f);
    int top = baseline - s;
    switch (cp) {
        case 0x25B2:  // ▲
            for (int row = 0; row < s; row++) {
                int half = row * s / (2 * s);
                c.fillRect(x + s / 2 - half, top + row, 2 * half + 1, 1, col);
            }
            break;
        case 0x25BC:  // ▼
            for (int row = 0; row < s; row++) {
                int half = (s - 1 - row) * s / (2 * s);
                c.fillRect(x + s / 2 - half, top + row, 2 * half + 1, 1, col);
            }
            break;
        case 0x25B6:  // ▶
            for (int i = 0; i < s; i++) {
                int half = (s - 1 - i) / 2;
                c.fillRect(x + i, top + s / 2 - half, 1, 2 * half + 1, col);
            }
            break;
        case 0x25CF:  // ●
            c.fillCircle(x + s / 2, top + s / 2, s / 2, col);
            break;
        default: {  // ⟳ ↻: an open circle with an arrowhead
            int r = s / 2, cx = x + r, cy = top + r, t = std::max(2, s / 7);
            for (int dy = -r; dy <= r; dy++)
                for (int dx = -r; dx <= r; dx++) {
                    int d = dx * dx + dy * dy;
                    bool ring = d <= r * r && d > (r - t) * (r - t);
                    bool gap = dx > 0 && dy < 0 && dx > -dy / 2;
                    if (ring && !gap) c.pixel(cx + dx, cy + dy, col);
                }
            int ax = cx + r / 2, ay = cy - r;
            for (int k = 0; k <= r / 2 + 1; k++) c.fillRect(ax - k, ay - (r / 2 + 1) + k, 1 + 2 * k, 1, col);
        }
    }
}

}  // namespace

int Canvas::text(int x, int baseline, std::string_view s, const Font& f, Color c, int spacing) {
    int start = x;
    for (size_t i = 0; i < s.size();) {
        uint32_t cp = nextCodepoint(s, i);
        if (!f.find(cp) && isSymbol(cp)) {
            drawSymbol(*this, cp, x, baseline, f, c);
            x += symbolAdvance(f) + spacing;
            continue;
        }
        const Glyph* g = f.find(cp);
        if (!g) g = f.find('?');
        if (!g) continue;
        int stride = (g->width + 7) / 8;
        const uint8_t* bits = f.bitmap + g->offset;
        for (int yy = 0; yy < g->height; yy++)
            for (int xx = 0; xx < g->width; xx++)
                if (bits[yy * stride + xx / 8] & (0x80 >> (xx % 8)))
                    pixel(x + g->xoff + xx, baseline + g->yoff + yy, c);
        x += g->advance + spacing;
    }
    return x - start;
}

int Canvas::textRight(int right, int baseline, std::string_view s, const Font& f, Color c) {
    return text(right - textWidth(s, f), baseline, s, f, c);
}

int Canvas::textCenter(int cx, int baseline, std::string_view s, const Font& f, Color c) {
    return text(cx - textWidth(s, f) / 2, baseline, s, f, c);
}

int Canvas::textWidth(std::string_view s, const Font& f, int spacing) {
    int w = 0;
    for (size_t i = 0; i < s.size();) {
        uint32_t cp = nextCodepoint(s, i);
        const Glyph* g = f.find(cp);
        if (!g && isSymbol(cp)) {
            w += symbolAdvance(f) + spacing;
            continue;
        }
        if (!g) g = f.find('?');
        if (g) w += g->advance + spacing;
    }
    return w;
}

std::string Canvas::ellipsize(std::string_view s, const Font& f, int maxWidth) {
    if (textWidth(s, f) <= maxWidth) return std::string(s);
    const std::string dots = "…";
    int budget = maxWidth - textWidth(dots, f);
    std::string out;
    int w = 0;
    for (size_t i = 0; i < s.size();) {
        size_t start = i;
        const Glyph* g = f.find(nextCodepoint(s, i));
        int adv = g ? g->advance : 0;
        if (w + adv > budget) break;
        w += adv;
        out.append(s.substr(start, i - start));
    }
    while (!out.empty() && out.back() == ' ') out.pop_back();
    return out + dots;
}

std::vector<std::string> Canvas::wrap(std::string_view s, const Font& f, int maxWidth, int maxLines) {
    std::vector<std::string> lines;
    std::string line;
    size_t i = 0;
    while (i < s.size()) {
        size_t sp = s.find(' ', i);
        std::string_view word = s.substr(i, sp == std::string_view::npos ? std::string_view::npos : sp - i);
        i = sp == std::string_view::npos ? s.size() : sp + 1;
        std::string candidate = line.empty() ? std::string(word) : line + " " + std::string(word);
        if (line.empty() || textWidth(candidate, f) <= maxWidth) {
            line = candidate;
            continue;
        }
        lines.push_back(line);
        line = std::string(word);
        if (static_cast<int>(lines.size()) == maxLines) break;
    }
    if (static_cast<int>(lines.size()) < maxLines && !line.empty()) {
        lines.push_back(line);
    } else if (!line.empty() && !lines.empty()) {
        lines.back() = ellipsize(lines.back() + " " + line, f, maxWidth);
    }
    for (auto& l : lines) l = ellipsize(l, f, maxWidth);
    return lines;
}

}  // namespace farouk
