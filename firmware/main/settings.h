// Persistent settings (NVS).
#pragma once
#include <string>

namespace settings {

// The project's former name, kept so that boards already set up keep their
// Wi-Fi, server and token after the rename.
constexpr const char* kNamespace = "dory";
void init();
std::string get(const char* key, const std::string& fallback = "");
void set(const char* key, const std::string& value);
void erase(const char* key);
// Keys.
constexpr const char* kWifiSsid = "wifi_ssid";
constexpr const char* kWifiPass = "wifi_pass";
constexpr const char* kServer = "server";    // e.g. https://farouk.example.org
constexpr const char* kToken = "token";      // display token
constexpr const char* kSpace = "space";
constexpr const char* kFlipped = "flipped";  // "1" or ""
constexpr const char* kNoSleep = "nosleep";  // "1": stay awake (development)
constexpr const char* kTodayCache = "today";  // last /api/display/today JSON
constexpr const char* kVolume = "volume";      // sounds, 0..100
// Weather place (console « meteo <lat> <lon> <nom> »), and the last answer.
constexpr const char* kMeteoLat = "meteo_lat";
constexpr const char* kMeteoLon = "meteo_lon";
constexpr const char* kMeteoPlace = "meteo_place";
constexpr const char* kMeteoCache = "meteo";
}  // namespace settings
