#include <algorithm>
#include "weather.h"

#include <cmath>
#include <memory>

#include "cJSON.h"

namespace farouk {

std::string weatherPath(std::string_view lat, std::string_view lon) {
    return "/v1/forecast?latitude=" + std::string(lat) + "&longitude=" + std::string(lon) +
           "&current=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min,"
           "precipitation_probability_max&timezone=Europe%2FParis&forecast_days=" + std::to_string(kForecastDays);
}

namespace {

double at(const cJSON* obj, const char* key, int i) {
    const cJSON* arr = cJSON_GetObjectItemCaseSensitive(obj, key);
    const cJSON* v = cJSON_GetArrayItem(arr, i);
    return cJSON_IsNumber(v) ? v->valuedouble : 0;
}

}  // namespace

bool parseWeather(std::string_view json, Weather& out) {
    std::unique_ptr<cJSON, decltype(&cJSON_Delete)> root(cJSON_ParseWithLength(json.data(), json.size()),
                                                         cJSON_Delete);
    if (!root) return false;
    const cJSON* cur = cJSON_GetObjectItemCaseSensitive(root.get(), "current");
    const cJSON* daily = cJSON_GetObjectItemCaseSensitive(root.get(), "daily");
    const cJSON* t = cJSON_GetObjectItemCaseSensitive(cur, "temperature_2m");
    const cJSON* code = cJSON_GetObjectItemCaseSensitive(cur, "weather_code");
    const cJSON* time = cJSON_GetObjectItemCaseSensitive(cur, "time");
    if (!cJSON_IsNumber(t) || !cJSON_IsNumber(code) || cJSON_GetArraySize(cJSON_GetObjectItemCaseSensitive(daily, "time")) < 1)
        return false;
    Weather w;
    w.place = out.place;
    w.temperature = static_cast<int>(std::lround(t->valuedouble));
    w.code = code->valueint;
    if (cJSON_IsString(time) && std::string(time->valuestring).size() >= 16) w.updatedAt = std::string(time->valuestring).substr(11, 5);
    const cJSON* dates = cJSON_GetObjectItemCaseSensitive(daily, "time");
    int n = std::min(cJSON_GetArraySize(dates), kForecastDays);
    for (int i = 0; i < n; i++) {
        DayForecast f;
        const cJSON* d = cJSON_GetArrayItem(dates, i);
        if (cJSON_IsString(d)) f.date = d->valuestring;
        f.code = static_cast<int>(at(daily, "weather_code", i));
        f.min = static_cast<int>(std::lround(at(daily, "temperature_2m_min", i)));
        f.max = static_cast<int>(std::lround(at(daily, "temperature_2m_max", i)));
        f.rain = static_cast<int>(std::lround(at(daily, "precipitation_probability_max", i)));
        w.days.push_back(f);
    }
    w.valid = true;
    out = w;
    return true;
}

namespace wmo {

const char* label(int c) {
    switch (c) {
        case 0: return "Ensoleillé";
        case 1: return "Plutôt dégagé";
        case 2: return "Partiellement nuageux";
        case 3: return "Couvert";
        case 45: case 48: return "Brouillard";
        case 51: case 53: case 55: return "Bruine";
        case 56: case 57: return "Bruine verglaçante";
        case 61: return "Pluie faible";
        case 63: return "Pluie";
        case 65: return "Forte pluie";
        case 66: case 67: return "Pluie verglaçante";
        case 71: return "Neige faible";
        case 73: return "Neige";
        case 75: return "Forte neige";
        case 77: return "Grésil";
        case 80: case 81: return "Averses";
        case 82: return "Fortes averses";
        case 85: case 86: return "Averses de neige";
        case 95: return "Orage";
        case 96: case 99: return "Orage et grêle";
        default: return "—";
    }
}

namespace {

constexpr Color B = Color::Black, W = Color::White;

void sun(Canvas& c, int cx, int cy, int r) {
    c.circle(cx, cy, r, std::max(3, r / 5), B);
    for (int k = 0; k < 8; k++) {
        double a = k * 3.14159 / 4;
        c.line(cx + static_cast<int>(std::lround((r + r / 2.5) * std::cos(a))),
               cy + static_cast<int>(std::lround((r + r / 2.5) * std::sin(a))),
               cx + static_cast<int>(std::lround((r + r) * std::cos(a))),
               cy + static_cast<int>(std::lround((r + r) * std::sin(a))), std::max(3, r / 5), B);
    }
}

// A cloud: three bumps on a flat base, outlined, white inside (covers a sun).
void cloud(Canvas& c, int x, int y, int w, int h) {
    int t = std::max(3, h / 12);
    auto shape = [&](Color col, int inset) {
        int r1 = h / 3 - inset, r2 = h / 2 - inset, r3 = h * 2 / 5 - inset;
        c.fillCircle(x + w / 4, y + h - h / 3, r1, col);
        c.fillCircle(x + w / 2, y + h / 2, r2, col);
        c.fillCircle(x + w * 3 / 4, y + h - h * 2 / 5, r3, col);
        c.fillRoundRect(x + w / 4 + inset / 2, y + h - h / 3 + inset / 2 - r1 / 2, w / 2 + inset, h / 3 + r1 / 2 - inset,
                        std::max(1, r1 / 2), col);
    };
    shape(B, 0);
    shape(W, t);
}

}  // namespace

void icon(Canvas& c, int code, int x, int y, int s) {
    if (code == 0 || code == 1) {
        sun(c, x + s / 2, y + s / 2, s / 5);
        return;
    }
    if (code == 2) sun(c, x + s * 2 / 3, y + s / 4, s / 6);
    if (code == 45 || code == 48) {
        for (int k = 0; k < 4; k++) c.fillRoundRect(x + (k % 2) * s / 8, y + s / 4 + k * s / 7, s * 7 / 8, s / 16, s / 32, B);
        return;
    }
    cloud(c, x, y + s / 8, s, s * 5 / 8);
    int base = y + s / 8 + s * 5 / 8 + s / 12;
    bool rain = (code >= 51 && code <= 67) || (code >= 80 && code <= 82);
    bool snow = (code >= 71 && code <= 77) || code == 85 || code == 86;
    if (rain) {
        int drops = code == 65 || code == 82 ? 4 : code == 61 || code <= 55 ? 2 : 3;
        for (int k = 0; k < drops; k++) {
            int dx = x + s / 4 + k * s / 2 / std::max(1, drops - 1);
            c.line(dx, base, dx - s / 16, base + s / 6, std::max(3, s / 18), B);
        }
    } else if (snow) {
        for (int k = 0; k < 3; k++) c.fillCircle(x + s / 4 + k * s / 4, base + s / 12, s / 20, B);
    } else if (code >= 95) {
        int bx = x + s / 2;
        c.line(bx, base - s / 16, bx - s / 10, base + s / 8, std::max(3, s / 16), B);
        c.line(bx - s / 10, base + s / 8, bx + s / 12, base + s / 8, std::max(3, s / 16), B);
        c.line(bx + s / 12, base + s / 8, bx - s / 16, base + s / 4, std::max(3, s / 16), B);
    }
}

}  // namespace wmo
}  // namespace farouk
