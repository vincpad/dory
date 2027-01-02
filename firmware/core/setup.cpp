#include "setup.h"

#include <cctype>

namespace farouk::setup {

namespace {
int hexValue(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}
}  // namespace

std::string urlDecode(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    for (size_t i = 0; i < s.size(); i++) {
        if (s[i] == '+') {
            out += ' ';
        } else if (s[i] == '%' && i + 2 < s.size() && hexValue(s[i + 1]) >= 0 && hexValue(s[i + 2]) >= 0) {
            out += static_cast<char>(hexValue(s[i + 1]) * 16 + hexValue(s[i + 2]));
            i += 2;
        } else {
            out += s[i];
        }
    }
    return out;
}

std::map<std::string, std::string> parseForm(std::string_view body) {
    std::map<std::string, std::string> out;
    while (!body.empty()) {
        size_t amp = body.find('&');
        std::string_view pair = body.substr(0, amp);
        size_t eq = pair.find('=');
        std::string key = urlDecode(pair.substr(0, eq));
        if (!key.empty()) out[key] = eq == std::string_view::npos ? "" : urlDecode(pair.substr(eq + 1));
        if (amp == std::string_view::npos) break;
        body.remove_prefix(amp + 1);
    }
    return out;
}

std::string htmlEscape(std::string_view s) {
    std::string out;
    for (char c : s) {
        switch (c) {
            case '&': out += "&amp;"; break;
            case '<': out += "&lt;"; break;
            case '>': out += "&gt;"; break;
            case '"': out += "&quot;"; break;
            case '\'': out += "&#39;"; break;
            default: out += c;
        }
    }
    return out;
}

std::string wifiQr(std::string_view ssid, std::string_view password) {
    auto esc = [](std::string_view v) {
        std::string out;
        for (char c : v) {
            if (c == '\\' || c == ';' || c == ',' || c == ':' || c == '"') out += '\\';
            out += c;
        }
        return out;
    };
    return "WIFI:T:WPA;S:" + esc(ssid) + ";P:" + esc(password) + ";;";
}

std::string normalizeServer(std::string_view url) {
    while (!url.empty() && std::isspace(static_cast<unsigned char>(url.front()))) url.remove_prefix(1);
    while (!url.empty() && (std::isspace(static_cast<unsigned char>(url.back())) || url.back() == '/'))
        url.remove_suffix(1);
    std::string u(url);
    for (size_t i = 0; i < u.size() && u[i] != ':'; i++) u[i] = static_cast<char>(std::tolower(u[i]));
    size_t scheme = u.rfind("https://", 0) == 0 ? 8 : u.rfind("http://", 0) == 0 ? 7 : 0;
    if (scheme == 0 || u.size() <= scheme) return "";
    for (char c : u)
        if (std::isspace(static_cast<unsigned char>(c))) return "";
    return u;
}

}  // namespace farouk::setup
