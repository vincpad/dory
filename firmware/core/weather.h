// Weather for the ambient screen, from Open-Meteo (api.open-meteo.com: free,
// no key). The place is a device setting, never in the code.
#pragma once
#include <string>
#include <string_view>
#include <vector>

#include "canvas.h"

namespace farouk {

struct DayForecast {
    std::string date;  // YYYY-MM-DD
    int code = -1, min = 0, max = 0, rain = 0;  // rain: max probability, %
};

constexpr int kForecastDays = 5;

struct Weather {
    bool valid = false;
    std::string place, updatedAt;  // « Ville », « 19:15 »
    int temperature = 0, code = -1;
    std::vector<DayForecast> days;  // from today, up to kForecastDays
};

// GET /v1/forecast?latitude=…&longitude=…&current=temperature_2m,weather_code
// &daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max
// &timezone=Europe%2FParis&forecast_days=5
std::string weatherPath(std::string_view lat, std::string_view lon);
bool parseWeather(std::string_view json, Weather& out);

namespace wmo {
// French label of a WMO weather code (« Pluie faible », « Couvert »…).
const char* label(int code);
// 90 x 90 icon at (x, y).
void icon(Canvas& c, int code, int x, int y, int size);
}  // namespace wmo

}  // namespace farouk
