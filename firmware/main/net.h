// Wi-Fi, clock (SNTP) and HTTP to the Farouk server.
#pragma once
#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace net {

void start();  // Wi-Fi with the saved credentials (if any) and SNTP
void reconfigure();  // credentials changed
void stop();  // before light sleep
bool online();
bool clockSet();
std::string timeHHMM();  // « 14:32 » in Europe/Paris, "" until synced

struct Response {
    int status = 0;  // 0 = no connection
    std::string body;
    std::string etag;
};

// path relative to the server URL. auth: send the display token.
Response request(const char* method, const std::string& path, const std::string& body = "",
                 const char* contentType = "application/json", bool auth = true,
                 const std::string& ifNoneMatch = "");
// GET of an absolute URL (no token): the weather.
Response get(const std::string& url);
// Streams a GET with the token to sink(data, len, contentLength); sink
// returns false to abort. Returns the HTTP status, 0 on a network error.
int download(const std::string& path, const std::function<bool(const char*, int, int)>& sink);
// Setup access point (setup.cpp). While it is open the station does not
// reconnect on its own (its channel hops would drop the phone): testWifi
// tries given credentials, stopAccessPoint goes back to the saved ones.
struct Network {
    std::string ssid;
    int rssi = 0, channel = 0;
    bool secure = true;
};
std::vector<Network> scan();  // blocks ~2 s; strongest first, one entry per name
void startAccessPoint(const std::string& ssid, const std::string& password, int channel);
void stopAccessPoint();
int accessPointClients();
// Connects the station to these credentials; waits up to timeoutMs. Returns
// "" when connected, else the reason in French.
std::string testWifi(const std::string& ssid, const std::string& password, int timeoutMs);

// multipart/form-data upload of a WAV file plus text fields.
Response uploadWav(const std::string& path, const uint8_t* wav, size_t size, const std::string& timezone);

}  // namespace net
