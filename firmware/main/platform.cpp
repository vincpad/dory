#include "platform.h"

#include <cstdlib>
#include <memory>

#include "audio.h"
#include "buttons.h"
#include "cJSON.h"
#include "esp_app_desc.h"
#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "esp_timer.h"
#include "net.h"
#include "ota.h"
#include "usbdisk.h"
#include "settings.h"
#include "sounds.h"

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
    status.weather.place = settings::get(settings::kMeteoPlace);
    std::string meteo = settings::get(settings::kMeteoCache);
    if (!meteo.empty() && !settings::get(settings::kMeteoLat).empty()) dory::parseWeather(meteo, status.weather);
}

bool Platform::refreshWeather() {
    Fetched f = fetch(false, true);
    return apply(f);
}

bool Platform::act(const char* method, const std::string& path, const std::string& body) {
    net::Response r = net::request(method, path, body);
    if (r.status == 0) {
        std::lock_guard<std::mutex> l(mu_);
        queue_.push_back({method, path, body});
        ESP_LOGI(TAG, "offline: queued %s %s", method, path.c_str());
        return true;
    }
    // 404: already gone (other device): nothing left to do.
    return (r.status >= 200 && r.status < 300) || r.status == 404;
}

bool Platform::flushQueue() {
    for (;;) {
        Action a;
        {
            std::lock_guard<std::mutex> l(mu_);
            if (queue_.empty()) return true;
            a = queue_.front();
        }
        net::Response r = net::request(a.method.c_str(), a.path, a.body);
        if (r.status == 0) return false;
        if (r.status >= 400 && r.status != 404) ESP_LOGW(TAG, "queued %s %s: HTTP %d", a.method.c_str(), a.path.c_str(), r.status);
        std::lock_guard<std::mutex> l(mu_);
        if (!queue_.empty()) queue_.erase(queue_.begin());
    }
}

// Network only (any task): the answers, applied later by apply().
Platform::Fetched Platform::fetch(bool today, bool weather) {
    Fetched f;
    if (today && paired() && net::online()) {
        flushQueue();
        std::string path = "/api/display/today?tz=Europe%2FParis";
        std::string sp = space();
        if (!sp.empty()) path += "&space=" + sp;
        std::string etag;
        {
            std::lock_guard<std::mutex> l(mu_);
            etag = etag_;
        }
        net::Response r = net::request("GET", path, "", "application/json", true, etag);
        f.today = r.status != 0;
        f.status = r.status;
        f.body = std::move(r.body);
        f.etag = std::move(r.etag);
    }
    std::string lat = settings::get(settings::kMeteoLat), lon = settings::get(settings::kMeteoLon);
    if (weather && net::online() && !lat.empty() && !lon.empty()) {
        net::Response r = net::get("https://api.open-meteo.com" + dory::weatherPath(lat, lon));
        if (r.status == 200) {
            f.weather = true;
            f.weatherBody = std::move(r.body);
        } else {
            ESP_LOGW(TAG, "weather: HTTP %d", r.status);
        }
    }
    return f;
}

// Main loop only: the screens' data. True if something shown changed.
bool Platform::apply(Fetched& f) {
    bool changed = false;
    status.online = net::online();
    if (f.today) {
        if (f.status == 401) {
            ESP_LOGW(TAG, "display token refused: unpaired");
            unpair();
            changed = true;
        } else if (f.status == 304) {
            status.syncedAt = net::timeHHMM();
        } else if (f.status == 200 && dory::parseToday(f.body, data)) {
            {
                std::lock_guard<std::mutex> l(mu_);
                etag_ = f.etag;
            }
            settings::set(settings::kTodayCache, f.body);
            status.syncedAt = net::timeHHMM();
            changed = true;
        }
    }
    if (settings::get(settings::kMeteoLat).empty()) {
        status.weather = {};
    } else if (f.weather) {
        status.weather.place = settings::get(settings::kMeteoPlace);
        if (dory::parseWeather(f.weatherBody, status.weather)) {
            settings::set(settings::kMeteoCache, f.weatherBody);
            weatherAtMs = static_cast<uint32_t>(esp_timer_get_time() / 1000);
            changed = true;
        }
    }
    return changed;
}

bool Platform::sync() {
    Fetched f = fetch(true, false);
    return apply(f);
}

void Platform::workerTask(void* arg) {
    auto* self = static_cast<Platform*>(arg);
    for (;;) {
        ulTaskNotifyTake(pdTRUE, portMAX_DELAY);
        bool weather;
        {
            std::lock_guard<std::mutex> l(self->mu_);
            weather = self->wantWeather_;
            self->wantWeather_ = false;
        }
        Fetched f = self->fetch(true, weather);
        std::lock_guard<std::mutex> l(self->mu_);
        // Keep an unapplied answer unless this one has the same part.
        if (f.today) {
            self->pending_.today = true;
            self->pending_.status = f.status;
            self->pending_.body = std::move(f.body);
            self->pending_.etag = std::move(f.etag);
        }
        if (f.weather) {
            self->pending_.weather = true;
            self->pending_.weatherBody = std::move(f.weatherBody);
        }
    }
}

void Platform::startWorker() {
    TaskHandle_t h = nullptr;
    // TLS (the weather) needs a large stack.
    xTaskCreate(workerTask, "sync", 10240, this, 3, &h);
    worker_ = h;
}

void Platform::requestSync(bool weather) {
    if (!worker_) return;
    {
        std::lock_guard<std::mutex> l(mu_);
        wantWeather_ = wantWeather_ || weather;
    }
    xTaskNotifyGive(static_cast<TaskHandle_t>(worker_));
}

bool Platform::applyPending() {
    Fetched f;
    {
        std::lock_guard<std::mutex> l(mu_);
        if (!pending_.today && !pending_.weather) return false;
        f = std::move(pending_);
        pending_ = {};
    }
    return apply(f);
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
    if (playingSound() >= 0) {
        int was = playing_;
        audio::stopPlay();
        resumeSound_ = was;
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
    int r = resumeSound_;
    resumeSound_ = -1;
    if (r >= 0) playSound(r);
}

void Platform::scanSounds() {
    files_ = sdcard::mounted() ? sdcard::sounds() : std::vector<sdcard::WavInfo>{};
    ESP_LOGI(TAG, "%u sound file(s) on the microSD", static_cast<unsigned>(files_.size()));
}

std::vector<dory::Services::SoundItem> Platform::soundList() {
    std::vector<SoundItem> out;
    for (auto& f : files_) {
        int s = f.seconds();
        std::string len = s >= 60 ? std::to_string(s / 60) + " min " + std::to_string(s % 60) + " s" : std::to_string(s) + " s";
        out.push_back({f.name, "Carte SD · " + len});
    }
    static const char* blurbs[] = {"Généré : moteur, souffle et grondement", "Généré : toutes les fréquences",
                                   "Généré : plus doux, comme la pluie", "Généré : grave, comme une cascade"};
    for (int p = 0; p < dory::sounds::kCount; p++) out.push_back({dory::sounds::name(p), blurbs[p]});
    return out;
}

bool Platform::playSound(int index) {
    resumeSound_ = -1;
    int nf = static_cast<int>(files_.size());
    bool ok = false;
    if (index >= 0 && index < nf) {
        const auto& f = files_[index];
        ok = audio::playFile(f.path.c_str(), f.dataOffset, f.dataSize, f.rate, f.channels, volume());
    } else if (index >= nf) {
        ok = audio::play(index - nf, volume());
    }
    playing_ = ok ? index : -1;
    return ok;
}

void Platform::stopSound() {
    resumeSound_ = -1;
    audio::stopPlay();
    playing_ = -1;
}

int Platform::playingSound() {
    if (resumeSound_ >= 0) return resumeSound_;
    return audio::playing() >= 0 ? playing_ : -1;
}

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

void Platform::checkUpdate() { ota::check(); }
void Platform::installUpdate() { ota::install(); }
dory::UpdateState Platform::updateState() { return ota::state(); }
void Platform::startUsbDisk() {
    stopSound();  // the files are on the card
    files_.clear();
    usbdisk::start();
}
dory::UsbDisk Platform::usbDiskState() { return usbdisk::state(); }
void Platform::restart() {
    stopSound();
    ota::restart();
}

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
