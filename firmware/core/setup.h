// Wi-Fi and server setup from a phone: the device opens its own access point
// with a setup page (captive portal); the screen shows a QR code to join it.
#pragma once
#include <map>
#include <string>
#include <string_view>

namespace farouk {

struct SetupState {
    enum Phase {
        Off,
        Waiting,     // access point open, nobody on the setup page yet
        Joined,      // a phone is connected to the access point
        Connecting,  // the settings were sent: trying the Wi-Fi, then the server
        Done,        // Wi-Fi connected and server reached
        Failed,      // see error; the access point stays open to try again
    };
    Phase phase = Off;
    std::string apName, apPassword;  // the device's access point
    std::string address;             // setup page, « http://192.168.4.1 »
    std::string wifi, server;        // what was sent
    std::string error;               // French, for the screen and the page
    bool operator==(const SetupState& o) const {
        return phase == o.phase && apName == o.apName && apPassword == o.apPassword && address == o.address &&
               wifi == o.wifi && server == o.server && error == o.error;
    }
    bool operator!=(const SetupState& o) const { return !(*this == o); }
};

namespace setup {

// application/x-www-form-urlencoded body → fields.
std::map<std::string, std::string> parseForm(std::string_view body);
std::string urlDecode(std::string_view s);
std::string htmlEscape(std::string_view s);
// The text of a QR code that joins a WPA network (phones' camera apps).
std::string wifiQr(std::string_view ssid, std::string_view password);
// « https://farouk.example.org/ » → « https://farouk.example.org »; "" if it is
// not an http(s) URL.
std::string normalizeServer(std::string_view url);

}  // namespace setup
}  // namespace farouk
