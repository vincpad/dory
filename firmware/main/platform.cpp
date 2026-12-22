#include "platform.h"

#include <cstdlib>
#include <memory>

#include "audio.h"
#include "buttons.h"
#include "cJSON.h"
#include "esp_app_desc.h"
#include "esp_log.h"
#include "net.h"
#include "settings.h"

namespace {

const char* TAG = "platform";
const char* kTimezone = "Europe/Paris";

std::string jsonString(const std::string& body, const char* key) {
    std::unique_ptr<cJSON, decltype(&cJSON_Delete)> root(cJSON_Parse(body.c_str()), cJSON_Delete);
    const cJSON* v = root ? cJSON_GetObjectItemCaseSensitive(root.get(), key) : nullptr;
    return cJSON_IsString(v) && v->valuestring ? v->valuestring : "";
}

}  // namespace

void Platform::loadCache() {
    std::string cached = settings::get(settings::kTodayCache);
    if (!cached.empty()) dory::parseToday(cached, data);
}

bool Platform::act(const char* method, const std::string& path, const std::string& body) {
    net::Response r = net::request(method, path, body);
    if (r.status == 0) {
        queue_.push_back({method, path, body});
        ESP_LOGI(TAG, "offline: queued %s %s", method, path.c_str());
        return true;
    }
    // 404: already gone (other device): nothing left to do.
    return (r.status >= 200 && r.status < 300) || r.status == 404;
}

bool Platform::flushQueue() {
    while (!queue_.empty()) {
        const Action& a = queue_.front();
        net::Response r = net::request(a.method.c_str(), a.path, a.body);
        if (r.status == 0) return false;
        if (r.status >= 400 && r.status != 404) ESP_LOGW(TAG, "queued %s %s: HTTP %d", a.method.c_str(), a.path.c_str(), r.status);
        queue_.erase(queue_.begin());
    }
    return true;
}

bool Platform::sync() {
    status.online = net::online();
    if (!paired() || !net::online()) return false;
    flushQueue();
    std::string path = "/api/display/today?tz=Europe%2FParis";
    std::string sp = space();
    if (!sp.empty()) path += "&space=" + sp;
    net::Response r = net::request("GET", path, "", "application/json", true, etag_);
    if (r.status == 401) {
        ESP_LOGW(TAG, "display token refused: unpaired");
        unpair();
        return true;
    }
    if (r.status == 304) {
        status.syncedAt = net::timeHHMM();
        return false;
    }
    if (r.status != 200 || !dory::parseToday(r.body, data)) return false;
    etag_ = r.etag;
    settings::set(settings::kTodayCache, r.body);
    status.syncedAt = net::timeHHMM();
    return true;
}

bool Platform::completeTask(const dory::Task& t) {
    return act("POST", "/api/display/tasks/" + t.id + "/complete", "{\"occurrence_date\":\"" + t.dueDate + "\"}");
}

bool Platform::postpone(const dory::Task& t, const std::string& date) {
    return act("PATCH", "/api/display/tasks/" + t.id, "{\"due_date\":\"" + date + "\"}");
}

bool Platform::setPriority(const dory::Task& t, int priority) {
    return act("PATCH", "/api/display/tasks/" + t.id, "{\"priority\":" + std::to_string(priority) + "}");
}

bool Platform::deleteTask(const dory::Task& t) {
    return act("PATCH", "/api/display/tasks/" + t.id, "{\"delete\":true}");
}

bool Platform::startRecording() {
    // The speaker would be heard by the microphone: pause the sound.
    if (audio::playing() >= 0) {
        resumeSound_ = audio::playing();
        audio::stopPlay();
    }
    if (audio::start()) return true;
    resumeSound();
    return false;
}

void Platform::stopRecording() { audio::stop(); }

void Platform::cancelRecording() {
    audio::cancel();
    resumeSound();
}

void Platform::resumeSound() {
    if (resumeSound_ >= 0) audio::play(resumeSound_, volume());
    resumeSound_ = -1;
}

bool Platform::playSound(int preset) {
    resumeSound_ = -1;
    return audio::play(preset, volume());
}

void Platform::stopSound() {
    resumeSound_ = -1;
    audio::stopPlay();
}

int Platform::playingSound() { return resumeSound_ >= 0 ? resumeSound_ : audio::playing(); }

int Platform::volume() {
    std::string v = settings::get(settings::kVolume);
    return v.empty() ? 50 : std::atoi(v.c_str());
}

void Platform::setVolume(int v) {
    settings::set(settings::kVolume, std::to_string(v));
    audio::setVolume(v);
}
uint32_t Platform::recordingMs() { return audio::elapsedMs(); }
int Platform::recordingLevel() { return audio::level(); }

dory::VoiceResult Platform::sendRecording() {
    dory::VoiceResult out;
    size_t size = 0;
    const uint8_t* wav = audio::wav(size);
    if (!wav || size == 0) {
        out.status = "to_parse";
        out.error = "unavailable";
        return out;
    }
    net::Response r = net::uploadWav("/api/display/voice", wav, size, kTimezone);
    resumeSound();
    if (r.status == 0) return out;  // offline: kept by the caller
    if (r.status != 200 || !dory::parseVoice(r.body, out)) {
        ESP_LOGW(TAG, "voice: HTTP %d", r.status);
        out = {};
        out.status = "to_parse";
        out.error = "unavailable";
    }
    return out;
}

bool Platform::createTasks(const std::vector<dory::Draft>& drafts, const std::string& transcript) {
    net::Response r = net::request("POST", "/api/display/tasks", dory::createBody(drafts, kTimezone, transcript));
    if (r.status == 200) {
        etag_.clear();
        sync();
        return true;
    }
    return false;
}

bool Platform::paired() { return !settings::get(settings::kToken).empty(); }

std::string Platform::startPairing() {
    net::Response r = net::request("POST", "/api/display/pair", "{\"name\":\"Écran e-ink\"}", "application/json", false);
    if (r.status != 200) {
        ESP_LOGW(TAG, "pair: HTTP %d", r.status);
        return "";
    }
    pairingId_ = jsonString(r.body, "pairing_id");
    pairingSecret_ = jsonString(r.body, "secret");
    return jsonString(r.body, "code");
}

int Platform::pollPairing() {
    if (pairingId_.empty()) return -1;
    net::Response r = net::request("POST", "/api/display/pair/poll",
                                   "{\"pairing_id\":\"" + pairingId_ + "\",\"secret\":\"" + pairingSecret_ + "\"}",
                                   "application/json", false);
    if (r.status == 0) return 0;
    if (r.status != 200) return -1;
    if (jsonString(r.body, "status") != "paired") return 0;
    settings::set(settings::kToken, jsonString(r.body, "token"));
    pairingId_.clear();
    pairingSecret_.clear();
    etag_.clear();
    sync();
    return 1;
}

void Platform::unpair() {
    settings::erase(settings::kToken);
    settings::erase(settings::kTodayCache);
    data = {};
    etag_.clear();
}

std::string Platform::wifiName() { return settings::get(settings::kWifiSsid); }

std::string Platform::version() { return esp_app_get_description()->version; }

bool Platform::flipped() { return settings::get(settings::kFlipped) == "1"; }

void Platform::setFlipped(bool f) {
    settings::set(settings::kFlipped, f ? "1" : "");
    buttons::setSwapUpDown(f);
}

std::string Platform::space() { return settings::get(settings::kSpace); }

void Platform::setSpace(const std::string& id) {
    settings::set(settings::kSpace, id);
    etag_.clear();
    sync();
}
