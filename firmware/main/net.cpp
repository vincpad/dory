#include "net.h"

#include <algorithm>
#include <cstring>
#include <ctime>

#include "esp_crt_bundle.h"
#include "esp_event.h"
#include "esp_http_client.h"
#include "esp_log.h"
#include "esp_netif.h"
#include "esp_netif_sntp.h"
#include "esp_wifi.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "settings.h"

namespace net {
namespace {

const char* TAG = "net";
volatile bool connected = false;
bool started = false;
bool wifiInited = false;
volatile bool apMode = false;       // setup access point open: no auto-reconnect
volatile int disconnectReason = 0;  // last WIFI_EVENT_STA_DISCONNECTED reason
esp_netif_t* apNetif = nullptr;

void onEvent(void*, esp_event_base_t base, int32_t id, void* data) {
    if (base == WIFI_EVENT && id == WIFI_EVENT_STA_START) {
        if (!apMode) esp_wifi_connect();
    } else if (base == WIFI_EVENT && id == WIFI_EVENT_STA_DISCONNECTED) {
        connected = false;
        if (data) disconnectReason = static_cast<wifi_event_sta_disconnected_t*>(data)->reason;
        if (started && !apMode) esp_wifi_connect();
    } else if (base == IP_EVENT && id == IP_EVENT_STA_GOT_IP) {
        connected = true;
        ESP_LOGI(TAG, "connected");
    }
}

void configure() {
    wifi_config_t wc = {};
    std::string ssid = settings::get(settings::kWifiSsid), pass = settings::get(settings::kWifiPass);
    std::strncpy(reinterpret_cast<char*>(wc.sta.ssid), ssid.c_str(), sizeof(wc.sta.ssid) - 1);
    std::strncpy(reinterpret_cast<char*>(wc.sta.password), pass.c_str(), sizeof(wc.sta.password) - 1);
    esp_wifi_set_config(WIFI_IF_STA, &wc);
}

std::string url(const std::string& path) {
    std::string base = settings::get(settings::kServer);
    while (!base.empty() && base.back() == '/') base.pop_back();
    return base + path;
}

esp_http_client_handle_t open(const char* method, const std::string& path, bool auth, int timeoutMs) {
    bool absolute = path.rfind("https://", 0) == 0 || path.rfind("http://", 0) == 0;
    std::string u = absolute ? path : url(path);
    esp_http_client_config_t cfg = {};
    cfg.url = u.c_str();
    cfg.timeout_ms = timeoutMs;
    cfg.crt_bundle_attach = esp_crt_bundle_attach;
    cfg.buffer_size = 2048;
    cfg.buffer_size_tx = 2048;
    esp_http_client_handle_t c = esp_http_client_init(&cfg);
    if (!c) return nullptr;
    if (!std::strcmp(method, "POST")) esp_http_client_set_method(c, HTTP_METHOD_POST);
    else if (!std::strcmp(method, "PATCH")) esp_http_client_set_method(c, HTTP_METHOD_PATCH);
    else esp_http_client_set_method(c, HTTP_METHOD_GET);
    if (auth) {
        std::string h = "Display " + settings::get(settings::kToken);
        esp_http_client_set_header(c, "Authorization", h.c_str());
    }
    return c;
}

Response finish(esp_http_client_handle_t c) {
    Response r;
    if (esp_http_client_fetch_headers(c) < 0) {
        esp_http_client_cleanup(c);
        return r;
    }
    r.status = esp_http_client_get_status_code(c);
    char* etag = nullptr;
    if (esp_http_client_get_header(c, "ETag", &etag) == ESP_OK && etag) r.etag = etag;
    char buf[1024];
    int n;
    while ((n = esp_http_client_read(c, buf, sizeof buf)) > 0) r.body.append(buf, n);
    esp_http_client_close(c);
    esp_http_client_cleanup(c);
    return r;
}

}  // namespace

void start() {
    if (!wifiInited) {
        esp_netif_init();
        esp_event_loop_create_default();
        esp_netif_create_default_wifi_sta();
        wifi_init_config_t cfg = WIFI_INIT_CONFIG_DEFAULT();
        esp_wifi_init(&cfg);
        esp_event_handler_register(WIFI_EVENT, ESP_EVENT_ANY_ID, onEvent, nullptr);
        esp_event_handler_register(IP_EVENT, IP_EVENT_STA_GOT_IP, onEvent, nullptr);
        esp_wifi_set_mode(WIFI_MODE_STA);
        // Europe/Paris, for the status bar clock.
        setenv("TZ", "CET-1CEST,M3.5.0,M10.5.0/3", 1);
        tzset();
        esp_sntp_config_t sntp = ESP_NETIF_SNTP_DEFAULT_CONFIG("pool.ntp.org");
        esp_netif_sntp_init(&sntp);
        wifiInited = true;
    }
    if (settings::get(settings::kWifiSsid).empty()) return;
    configure();
    started = true;
    esp_wifi_start();
}

void reconfigure() {
    if (started) {
        started = false;
        esp_wifi_stop();
    }
    start();
}

void stop() {
    if (!started) return;
    started = false;
    connected = false;
    esp_wifi_stop();
}

bool online() { return connected; }

bool clockSet() {
    time_t now = time(nullptr);
    return now > 1700000000;  // after 2023: SNTP answered
}

std::string timeHHMM() {
    if (!clockSet()) return "";
    time_t now = time(nullptr);
    struct tm tm;
    localtime_r(&now, &tm);
    char buf[8];
    strftime(buf, sizeof buf, "%H:%M", &tm);
    return buf;
}

Response request(const char* method, const std::string& path, const std::string& body, const char* contentType,
                 bool auth, const std::string& ifNoneMatch) {
    if (!connected || settings::get(settings::kServer).empty()) return {};
    esp_http_client_handle_t c = open(method, path, auth, 15000);
    if (!c) return {};
    if (!ifNoneMatch.empty()) esp_http_client_set_header(c, "If-None-Match", ifNoneMatch.c_str());
    if (!body.empty()) esp_http_client_set_header(c, "Content-Type", contentType);
    if (esp_http_client_open(c, static_cast<int>(body.size())) != ESP_OK) {
        esp_http_client_cleanup(c);
        return {};
    }
    if (!body.empty() && esp_http_client_write(c, body.data(), static_cast<int>(body.size())) < 0) {
        esp_http_client_cleanup(c);
        return {};
    }
    return finish(c);
}

Response get(const std::string& absoluteUrl) {
    if (!connected) return {};
    esp_http_client_handle_t c = open("GET", absoluteUrl, false, 15000);
    if (!c) return {};
    if (esp_http_client_open(c, 0) != ESP_OK) {
        esp_http_client_cleanup(c);
        return {};
    }
    return finish(c);
}

int download(const std::string& path, const std::function<bool(const char*, int, int)>& sink) {
    if (!connected || settings::get(settings::kServer).empty()) return 0;
    esp_http_client_handle_t c = open("GET", path, true, 30000);
    if (!c) return 0;
    if (esp_http_client_open(c, 0) != ESP_OK) {
        esp_http_client_cleanup(c);
        return 0;
    }
    int total = static_cast<int>(esp_http_client_fetch_headers(c));
    int status = esp_http_client_get_status_code(c);
    if (total < 0) status = 0;
    if (status == 200) {
        static char buf[4096];
        for (;;) {
            int n = esp_http_client_read(c, buf, sizeof buf);
            if (n < 0) {
                status = 0;
                break;
            }
            if (n == 0) break;
            if (!sink(buf, n, total)) {
                status = -1;
                break;
            }
        }
    }
    esp_http_client_close(c);
    esp_http_client_cleanup(c);
    return status;
}

Response uploadWav(const std::string& path, const uint8_t* wav, size_t size, const std::string& timezone) {
    if (!connected) return {};
    const std::string boundary = "----farouk-eink-boundary";
    std::string head = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"timezone\"\r\n\r\n" + timezone +
                       "\r\n--" + boundary +
                       "\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"dictee.wav\"\r\n"
                       "Content-Type: audio/wav\r\n\r\n";
    std::string tail = "\r\n--" + boundary + "--\r\n";
    esp_http_client_handle_t c = open("POST", path, true, 70000);
    if (!c) return {};
    std::string type = "multipart/form-data; boundary=" + boundary;
    esp_http_client_set_header(c, "Content-Type", type.c_str());
    int total = static_cast<int>(head.size() + size + tail.size());
    if (esp_http_client_open(c, total) != ESP_OK) {
        esp_http_client_cleanup(c);
        return {};
    }
    bool ok = esp_http_client_write(c, head.data(), static_cast<int>(head.size())) >= 0;
    for (size_t off = 0; ok && off < size; off += 4096) {
        int n = static_cast<int>(std::min<size_t>(4096, size - off));
        ok = esp_http_client_write(c, reinterpret_cast<const char*>(wav + off), n) >= 0;
    }
    ok = ok && esp_http_client_write(c, tail.data(), static_cast<int>(tail.size())) >= 0;
    if (!ok) {
        esp_http_client_cleanup(c);
        return {};
    }
    return finish(c);
}

std::vector<Network> scan() {
    start();
    bool running = started || apMode;
    apMode = true;  // setup has begun: the station stops reconnecting
    if (!running) esp_wifi_start();
    else if (!connected) esp_wifi_disconnect();  // a connection attempt blocks the scan
    wifi_scan_config_t sc = {};
    sc.show_hidden = false;
    std::vector<Network> out;
    if (esp_wifi_scan_start(&sc, true) != ESP_OK) return out;
    uint16_t n = 0;
    esp_wifi_scan_get_ap_num(&n);
    std::vector<wifi_ap_record_t> recs(n);
    if (n > 0 && esp_wifi_scan_get_ap_records(&n, recs.data()) != ESP_OK) n = 0;
    recs.resize(n);
    std::sort(recs.begin(), recs.end(), [](auto& a, auto& b) { return a.rssi > b.rssi; });
    for (auto& r : recs) {
        std::string name(reinterpret_cast<const char*>(r.ssid));
        if (name.empty()) continue;
        bool seen = false;
        for (auto& o : out) seen |= o.ssid == name;
        if (!seen) out.push_back({name, r.rssi, r.primary, r.authmode != WIFI_AUTH_OPEN});
    }
    return out;
}

void startAccessPoint(const std::string& ssid, const std::string& password, int channel) {
    start();
    apMode = true;
    if (!apNetif) apNetif = esp_netif_create_default_wifi_ap();  // 192.168.4.1, DHCP server
    esp_wifi_disconnect();  // no hopping while the phone is on the access point
    esp_wifi_set_mode(WIFI_MODE_APSTA);
    wifi_config_t ac = {};
    std::strncpy(reinterpret_cast<char*>(ac.ap.ssid), ssid.c_str(), sizeof(ac.ap.ssid) - 1);
    ac.ap.ssid_len = static_cast<uint8_t>(ssid.size());
    std::strncpy(reinterpret_cast<char*>(ac.ap.password), password.c_str(), sizeof(ac.ap.password) - 1);
    ac.ap.authmode = WIFI_AUTH_WPA2_PSK;
    ac.ap.channel = static_cast<uint8_t>(channel > 0 ? channel : 1);
    ac.ap.max_connection = 2;
    ac.ap.pmf_cfg.required = false;
    esp_wifi_set_config(WIFI_IF_AP, &ac);
    if (!started) esp_wifi_start();
    esp_wifi_set_ps(WIFI_PS_NONE);  // answer the phone quickly
    ESP_LOGI(TAG, "access point %s on channel %d", ssid.c_str(), ac.ap.channel);
}

void stopAccessPoint() {
    if (!apMode) return;
    apMode = false;
    esp_wifi_set_mode(WIFI_MODE_STA);
    esp_wifi_set_ps(WIFI_PS_MIN_MODEM);
    configure();  // the saved credentials (maybe just changed)
    if (settings::get(settings::kWifiSsid).empty()) {
        started = false;
        esp_wifi_stop();
        return;
    }
    started = true;
    if (!connected) esp_wifi_connect();
}

int accessPointClients() {
    wifi_sta_list_t list = {};
    if (!apMode || esp_wifi_ap_get_sta_list(&list) != ESP_OK) return 0;
    return list.num;
}

std::string testWifi(const std::string& ssid, const std::string& password, int timeoutMs) {
    wifi_config_t wc = {};
    std::strncpy(reinterpret_cast<char*>(wc.sta.ssid), ssid.c_str(), sizeof(wc.sta.ssid) - 1);
    std::strncpy(reinterpret_cast<char*>(wc.sta.password), password.c_str(), sizeof(wc.sta.password) - 1);
    esp_wifi_disconnect();
    for (int i = 0; i < 20 && connected; i++) vTaskDelay(pdMS_TO_TICKS(50));
    esp_wifi_set_config(WIFI_IF_STA, &wc);
    for (int attempt = 0; attempt < 3; attempt++) {
        disconnectReason = 0;
        esp_wifi_connect();
        for (int t = 0; t < timeoutMs / 3; t += 100) {
            if (connected) return "";
            if (disconnectReason != 0) break;
            vTaskDelay(pdMS_TO_TICKS(100));
        }
        if (connected) return "";
        int r = disconnectReason;
        ESP_LOGW(TAG, "test %s: reason %d", ssid.c_str(), r);
        if (r == WIFI_REASON_NO_AP_FOUND) return "Le Wi-Fi « " + ssid + " » est introuvable d'ici.";
        if (attempt == 2 || r == 0) {
            if (r == WIFI_REASON_AUTH_FAIL || r == WIFI_REASON_4WAY_HANDSHAKE_TIMEOUT ||
                r == WIFI_REASON_HANDSHAKE_TIMEOUT || r == WIFI_REASON_AUTH_EXPIRE || r == WIFI_REASON_CONNECTION_FAIL)
                return "Le Wi-Fi « " + ssid + " » refuse le mot de passe.";
            if (r == 0) break;
            return "Connexion au Wi-Fi « " + ssid + " » impossible (raison " + std::to_string(r) + ").";
        }
    }
    esp_wifi_disconnect();
    return "Pas de réponse du Wi-Fi « " + ssid + " ».";
}

}  // namespace net
