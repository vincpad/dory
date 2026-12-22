// Wi-Fi, clock (SNTP) and HTTP to the Dory server.
#pragma once
#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>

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
// multipart/form-data upload of a WAV file plus text fields.
Response uploadWav(const std::string& path, const uint8_t* wav, size_t size, const std::string& timezone);

}  // namespace net
