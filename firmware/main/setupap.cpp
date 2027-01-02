// Setup access point, captive DNS and setup page (see setupap.h).
#include "setupap.h"

#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "esp_http_server.h"
#include "esp_log.h"
#include "esp_mac.h"
#include "esp_random.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "lwip/sockets.h"
#include "net.h"
#include "settings.h"

namespace setupap {
namespace {

const char* TAG = "setup";
constexpr const char* kAddress = "http://192.168.4.1";

std::mutex mu;  // st, nets, request, formError
farouk::SetupState st;
std::vector<net::Network> nets;
struct Request {
    bool pending = false;
    std::string ssid, password, server;
} request;
std::string formError;

std::atomic<bool> running{false}, dnsRunning{false};
TaskHandle_t task = nullptr, dnsTask = nullptr;
httpd_handle_t http = nullptr;

// --- Captive DNS: every A query is answered with 192.168.4.1. ---------------

void dnsLoop(void*) {
    int s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    sockaddr_in addr = {};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(53);
    addr.sin_addr.s_addr = htonl(INADDR_ANY);
    if (s < 0 || bind(s, reinterpret_cast<sockaddr*>(&addr), sizeof addr) < 0) {
        ESP_LOGE(TAG, "dns: cannot bind");
        if (s >= 0) close(s);
        dnsTask = nullptr;
        vTaskDelete(nullptr);
    }
    timeval tv = {0, 500000};
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
    uint8_t buf[512];
    while (dnsRunning) {
        sockaddr_in from = {};
        socklen_t fromLen = sizeof from;
        int n = recvfrom(s, buf, sizeof buf - 16, 0, reinterpret_cast<sockaddr*>(&from), &fromLen);
        if (n < 12 || (buf[2] & 0x80) || buf[4] != 0 || buf[5] != 1) continue;  // one question only
        size_t p = 12;
        while (p < static_cast<size_t>(n) && buf[p] != 0) p += buf[p] + 1;
        p += 1;
        if (p + 4 > static_cast<size_t>(n)) continue;
        bool a = buf[p] == 0 && buf[p + 1] == 1;
        size_t len = p + 4;  // header and question; extra records dropped
        buf[2] = 0x81;       // response, recursion desired
        buf[3] = 0x80;       // recursion available, no error
        buf[6] = 0;
        buf[7] = a ? 1 : 0;
        buf[8] = buf[9] = buf[10] = buf[11] = 0;
        if (a) {
            const uint8_t answer[] = {0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 192, 168, 4, 1};
            std::memcpy(buf + len, answer, sizeof answer);
            len += sizeof answer;
        }
        sendto(s, buf, len, 0, reinterpret_cast<sockaddr*>(&from), fromLen);
    }
    close(s);
    dnsTask = nullptr;
    vTaskDelete(nullptr);
}

// --- Setup page ----------------------------------------------------------------

std::string page() {
    using farouk::setup::htmlEscape;
    farouk::SetupState s;
    std::vector<net::Network> list;
    std::string error;
    {
        std::lock_guard<std::mutex> l(mu);
        s = st;
        list = nets;
        error = formError;
    }
    std::string savedSsid = settings::get(settings::kWifiSsid);
    std::string server = s.server.empty() ? settings::get(settings::kServer) : s.server;
    std::string chosen = s.wifi.empty() ? savedSsid : s.wifi;
    bool paired = !settings::get(settings::kToken).empty();

    std::string h =
        "<!doctype html><html lang=fr><head><meta charset=utf-8>"
        "<meta name=viewport content='width=device-width,initial-scale=1'>";
    if (s.phase == farouk::SetupState::Connecting) h += "<meta http-equiv=refresh content=2>";
    h += "<title>Écran Farouk</title><style>"
         "body{font:17px/1.45 system-ui,sans-serif;margin:0 auto;max-width:28rem;padding:1.2rem;color:#111}"
         "h1{font-size:1.5rem;margin:.2rem 0 1rem}label{display:block;font-weight:600;margin:1rem 0 .3rem}"
         "input,select,button{font:inherit;width:100%;box-sizing:border-box;padding:.65rem;border:2px solid #111;"
         "border-radius:.5rem;background:#fff}button{background:#111;color:#fff;margin-top:1.4rem;font-weight:600}"
         ".note{border:2px solid #111;border-radius:.5rem;padding:.8rem;margin:1rem 0}.small{font-size:.9rem;"
         "color:#444}.show{display:flex;gap:.5rem;align-items:center;font-weight:400}.show input{width:auto}"
         "</style></head><body><h1>Écran Farouk</h1>";
    switch (s.phase) {
        case farouk::SetupState::Connecting:
            h += "<p class=note>Connexion au Wi-Fi « " + htmlEscape(s.wifi) +
                 " », puis au serveur… Cette page se met à jour seule ; l'écran affiche aussi le résultat.</p>";
            return h + "</body></html>";
        case farouk::SetupState::Done:
            h += "<p class=note><b>C'est réglé !</b> L'écran est connecté au Wi-Fi « " + htmlEscape(s.wifi) +
                 " » et joint le serveur.</p><p>Vous pouvez quitter le Wi-Fi « " + htmlEscape(s.apName) +
                 " ». Sur l'écran, appuyez sur ●";
            if (!paired)
                h += " : il affiche un code à saisir dans <a href='" + htmlEscape(s.server) +
                     "'>Farouk</a>, Réglages → Écrans e-ink";
            return h + ".</p></body></html>";
        case farouk::SetupState::Failed:
            h += "<p class=note>" + htmlEscape(s.error) + " Corrigez et réessayez.</p>";
            break;
        default:
            h += "<p>Choisissez le Wi-Fi de la maison et l'adresse de votre serveur Farouk.</p>";
    }
    if (!error.empty()) h += "<p class=note>" + htmlEscape(error) + "</p>";
    h += "<form method=post action=/save><label for=ssid>Réseau Wi-Fi</label><select id=ssid name=ssid>";
    bool listed = false;
    for (auto& n : list) {
        bool sel = n.ssid == chosen;
        listed |= sel;
        h += "<option value='" + htmlEscape(n.ssid) + "'" + (sel ? " selected" : "") + ">" + htmlEscape(n.ssid) +
             (n.secure ? "" : " (ouvert)") + "</option>";
    }
    h += std::string("<option value=__other__") + (listed || list.empty() ? "" : " selected") +
         ">Autre réseau…</option></select>"
         "<input name=other aria-label='Nom du réseau' placeholder='Nom du réseau (si « Autre »)' value='" +
         (listed ? "" : htmlEscape(chosen)) + "' style='margin-top:.5rem'>";
    h += "<label for=pass>Mot de passe du Wi-Fi</label><input id=pass name=pass type=password autocomplete=off>";
    if (!savedSsid.empty())
        h += "<p class=small>Laissez vide pour garder celui de « " + htmlEscape(savedSsid) + " ».</p>";
    h += "<label class=show><input type=checkbox onclick=\"pass.type=this.checked?'text':'password'\">"
         "Afficher le mot de passe</label>";
    h += "<label for=server>Adresse du serveur Farouk</label><input id=server name=server type=url required "
         "placeholder='https://farouk.example.org' value='" +
         htmlEscape(server) + "'><button>Enregistrer</button></form></body></html>";
    return h;
}

esp_err_t getRoot(httpd_req_t* r) {
    std::string h = page();
    httpd_resp_set_type(r, "text/html; charset=utf-8");
    httpd_resp_set_hdr(r, "Cache-Control", "no-store");
    return httpd_resp_send(r, h.data(), static_cast<ssize_t>(h.size()));
}

esp_err_t redirectHome(httpd_req_t* r) {
    httpd_resp_set_status(r, "303 See Other");
    httpd_resp_set_hdr(r, "Location", "/");
    return httpd_resp_send(r, nullptr, 0);
}

esp_err_t postSave(httpd_req_t* r) {
    if (r->content_len > 2048) return httpd_resp_send_err(r, HTTPD_400_BAD_REQUEST, "Trop long");
    std::string body(r->content_len, '\0');
    size_t got = 0;
    while (got < body.size()) {
        int n = httpd_req_recv(r, body.data() + got, body.size() - got);
        if (n == HTTPD_SOCK_ERR_TIMEOUT) continue;
        if (n <= 0) return ESP_FAIL;
        got += static_cast<size_t>(n);
    }
    auto f = farouk::setup::parseForm(body);
    std::string ssid = f["ssid"] == "__other__" ? f["other"] : f["ssid"];
    std::string password = f["pass"];
    std::string server = farouk::setup::normalizeServer(f["server"]);
    std::string savedSsid = settings::get(settings::kWifiSsid);
    if (password.empty() && ssid == savedSsid) password = settings::get(settings::kWifiPass);
    std::lock_guard<std::mutex> l(mu);
    formError.clear();
    if (ssid.empty() || ssid.size() > 32) formError = "Indiquez le nom du réseau Wi-Fi.";
    else if (password.size() > 63) formError = "Ce mot de passe est trop long pour un Wi-Fi.";
    else if (server.empty()) formError = "L'adresse du serveur doit commencer par https:// (ou http://).";
    else if (st.phase != farouk::SetupState::Connecting) {
        request = {true, ssid, password, server};
        st.phase = farouk::SetupState::Connecting;  // shown at once by the redirect
        st.wifi = ssid;
        st.server = server;
        st.error.clear();
    }
    return redirectHome(r);
}

// Any other address (phones' connectivity checks): to the setup page.
esp_err_t notFound(httpd_req_t* r, httpd_err_code_t) {
    httpd_resp_set_status(r, "302 Found");
    httpd_resp_set_hdr(r, "Location", "http://192.168.4.1/");
    return httpd_resp_send(r, nullptr, 0);
}

bool startHttp() {
    httpd_config_t cfg = HTTPD_DEFAULT_CONFIG();
    cfg.stack_size = 8192;
    cfg.lru_purge_enable = true;
    if (httpd_start(&http, &cfg) != ESP_OK) return false;
    httpd_uri_t root = {"/", HTTP_GET, getRoot, nullptr};
    httpd_uri_t save = {"/save", HTTP_POST, postSave, nullptr};
    httpd_register_uri_handler(http, &root);
    httpd_register_uri_handler(http, &save);
    httpd_register_err_handler(http, HTTPD_404_NOT_FOUND, notFound);
    return true;
}

// --- The setup task ----------------------------------------------------------

std::string randomPassword() {
    const char* letters = "abcdefghjkmnpqrstuvwxyz";  // no i, l, o: easy to read and type
    std::string p;
    for (int i = 0; i < 8; i++) p += letters[esp_random() % 23];
    return p;
}

void finish(const std::string& error) {
    std::lock_guard<std::mutex> l(mu);
    st.phase = error.empty() ? farouk::SetupState::Done : farouk::SetupState::Failed;
    st.error = error;
}

void setupLoop(void*) {
    uint8_t mac[6] = {};
    esp_read_mac(mac, ESP_MAC_WIFI_SOFTAP);
    char name[16];
    std::snprintf(name, sizeof name, "Farouk-%02X%02X", mac[4], mac[5]);
    std::string password = randomPassword();

    std::vector<net::Network> found = net::scan();
    std::string saved = settings::get(settings::kWifiSsid);
    int channel = found.empty() ? 1 : found.front().channel;
    for (auto& n : found)
        if (n.ssid == saved) channel = n.channel;  // where the station will go back
    {
        std::lock_guard<std::mutex> l(mu);
        nets = found;
    }
    net::startAccessPoint(name, password, channel);
    dnsRunning = true;
    xTaskCreate(dnsLoop, "dns", 3072, nullptr, 4, &dnsTask);
    bool httpOk = startHttp();
    {
        std::lock_guard<std::mutex> l(mu);
        st.apName = name;
        st.apPassword = password;
        st.address = kAddress;
        st.phase = httpOk ? farouk::SetupState::Waiting : farouk::SetupState::Failed;
        if (!httpOk) st.error = "La page de réglage n'a pas pu démarrer.";
    }
    ESP_LOGI(TAG, "setup page on %s (%u networks around)", name, static_cast<unsigned>(found.size()));

    while (running) {
        Request req;
        {
            std::lock_guard<std::mutex> l(mu);
            if (request.pending) {
                req = request;
                request.pending = false;
            } else if (st.phase == farouk::SetupState::Waiting || st.phase == farouk::SetupState::Joined) {
                st.phase = net::accessPointClients() > 0 ? farouk::SetupState::Joined : farouk::SetupState::Waiting;
            }
        }
        if (!req.pending) {
            vTaskDelay(pdMS_TO_TICKS(250));
            continue;
        }
        ESP_LOGI(TAG, "trying %s, then %s", req.ssid.c_str(), req.server.c_str());
        std::string error = net::testWifi(req.ssid, req.password, 20000);
        if (error.empty()) {
            net::Response r = net::get(req.server + "/api/health");
            // A Farouk server that knows the screen asks it for its token
            // (older ones answer the web app's page, 200, or 404).
            int display = r.status == 200 ? net::get(req.server + "/api/display/today").status : 0;
            if (r.status == 200 && display != 401) {
                error = "Ce serveur Farouk est trop ancien pour l'écran (réponse " + std::to_string(display) +
                        ") : mettez-le à jour.";
            } else if (r.status == 200) {
                settings::set(settings::kWifiSsid, req.ssid);
                settings::set(settings::kWifiPass, req.password);
                if (req.server != settings::get(settings::kServer)) settings::set(settings::kServer, req.server);
                ESP_LOGI(TAG, "saved");
            } else if (r.status == 0) {
                error = "Le serveur ne répond pas à l'adresse " + req.server + ".";
            } else {
                error = "Cette adresse ne semble pas être un serveur Farouk (réponse " + std::to_string(r.status) + ").";
            }
        }
        finish(error);
    }

    httpd_stop(http);
    http = nullptr;
    dnsRunning = false;
    for (int i = 0; i < 20 && dnsTask; i++) vTaskDelay(pdMS_TO_TICKS(50));
    net::stopAccessPoint();
    {
        std::lock_guard<std::mutex> l(mu);
        st = {};
        nets.clear();
        request = {};
        formError.clear();
    }
    ESP_LOGI(TAG, "access point closed");
    task = nullptr;
    vTaskDelete(nullptr);
}

}  // namespace

void start() {
    for (int i = 0; i < 60 && task; i++) vTaskDelay(pdMS_TO_TICKS(50));  // a previous one closing
    if (running || task) return;
    {
        std::lock_guard<std::mutex> l(mu);
        st = {};
    }
    running = true;
    if (xTaskCreate(setupLoop, "setup", 8192, nullptr, 4, &task) != pdPASS) running = false;
}

farouk::SetupState state() {
    std::lock_guard<std::mutex> l(mu);
    return st;
}

void stop() { running = false; }

bool active() { return running || task; }

}  // namespace setupap
