#include "ota.h"

#include <atomic>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>

#include "cJSON.h"
#include "esp_app_desc.h"
#include "esp_log.h"
#include "esp_ota_ops.h"
#include "esp_system.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "mbedtls/sha256.h"
#include "net.h"

namespace ota {
namespace {

const char* TAG = "ota";
std::mutex mu;
farouk::UpdateState st;
std::string offeredSha;
std::atomic<bool> running{false};

void set(const farouk::UpdateState& s) {
    std::lock_guard<std::mutex> l(mu);
    st = s;
}

farouk::UpdateState failed(const char* error) {
    farouk::UpdateState s;
    s.phase = farouk::UpdateState::Failed;
    s.error = error;
    ESP_LOGW(TAG, "%s", error);
    return s;
}

void checkTask(void*) {
    farouk::UpdateState s;
    net::Response r = net::request("GET", "/api/display/firmware");
    if (r.status == 0) {
        s = failed("Pas de connexion au serveur Farouk.");
    } else if (r.status == 404) {
        s.phase = farouk::UpdateState::UpToDate;  // nothing offered
    } else if (r.status != 200) {
        s = failed("Le serveur a refusé la demande.");
    } else {
        std::unique_ptr<cJSON, decltype(&cJSON_Delete)> root(cJSON_Parse(r.body.c_str()), cJSON_Delete);
        const cJSON* v = cJSON_GetObjectItemCaseSensitive(root.get(), "version");
        const cJSON* size = cJSON_GetObjectItemCaseSensitive(root.get(), "size");
        const cJSON* sha = cJSON_GetObjectItemCaseSensitive(root.get(), "sha256");
        if (!cJSON_IsString(v) || !cJSON_IsNumber(size) || !cJSON_IsString(sha)) {
            s = failed("Réponse du serveur illisible.");
        } else if (std::strcmp(v->valuestring, esp_app_get_description()->version) == 0) {
            s.phase = farouk::UpdateState::UpToDate;
        } else {
            s.phase = farouk::UpdateState::Available;
            s.version = v->valuestring;
            s.size = size->valueint;
            std::lock_guard<std::mutex> l(mu);
            offeredSha = sha->valuestring;
        }
    }
    ESP_LOGI(TAG, "check: phase %d, offered %s", static_cast<int>(s.phase), s.version.c_str());
    set(s);
    running = false;
    vTaskDelete(nullptr);
}

void installTask(void*) {
    farouk::UpdateState s = state();
    std::string expected;
    {
        std::lock_guard<std::mutex> l(mu);
        expected = offeredSha;
    }
    const esp_partition_t* part = esp_ota_get_next_update_partition(nullptr);
    esp_ota_handle_t h = 0;
    if (!part || esp_ota_begin(part, OTA_WITH_SEQUENTIAL_WRITES, &h) != ESP_OK) {
        set(failed("Pas de place pour la mise à jour."));
        running = false;
        vTaskDelete(nullptr);
        return;
    }
    ESP_LOGI(TAG, "install %s into %s", s.version.c_str(), part->label);
    mbedtls_sha256_context sha;
    mbedtls_sha256_init(&sha);
    mbedtls_sha256_starts(&sha, 0);
    int written = 0;
    bool writeError = false;
    int status = net::download("/api/display/firmware/farouk.bin", [&](const char* data, int n, int total) {
        if (esp_ota_write(h, data, n) != ESP_OK) {
            writeError = true;
            return false;
        }
        mbedtls_sha256_update(&sha, reinterpret_cast<const unsigned char*>(data), n);
        written += n;
        int size = total > 0 ? total : s.size;
        int pct = size > 0 ? static_cast<int>(100LL * written / size) : 0;
        if (pct != s.percent) {
            s.percent = pct;
            set(s);
        }
        return true;
    });
    unsigned char sum[32];
    mbedtls_sha256_finish(&sha, sum);
    mbedtls_sha256_free(&sha);
    char hex[65];
    for (int i = 0; i < 32; i++) std::snprintf(hex + 2 * i, 3, "%02x", sum[i]);

    farouk::UpdateState done;
    if (writeError) {
        esp_ota_abort(h);
        done = failed("Écriture de la mémoire impossible. L'écran garde la version actuelle.");
    } else if (status != 200 || (s.size > 0 && written != s.size)) {
        esp_ota_abort(h);
        done = failed("Le téléchargement a été interrompu. L'écran garde la version actuelle.");
    } else if (!expected.empty() && expected != hex) {
        esp_ota_abort(h);
        done = failed("Fichier reçu abîmé (empreinte différente). L'écran garde la version actuelle.");
    } else if (esp_ota_end(h) != ESP_OK || esp_ota_set_boot_partition(part) != ESP_OK) {
        done = failed("Image refusée par la carte. L'écran garde la version actuelle.");
    } else {
        done = s;
        done.phase = farouk::UpdateState::Installed;
        done.percent = 100;
        ESP_LOGI(TAG, "installed %s (%d bytes), boots from %s", s.version.c_str(), written, part->label);
    }
    set(done);
    running = false;
    vTaskDelete(nullptr);
}

void spawn(farouk::UpdateState::Phase phase, TaskFunction_t fn) {
    if (running.exchange(true)) return;
    farouk::UpdateState s = state();
    s.phase = phase;
    s.percent = 0;
    s.error.clear();
    set(s);
    // TLS and the HTTP client need a large stack.
    if (xTaskCreate(fn, "ota", 8192, nullptr, 4, nullptr) != pdPASS) {
        running = false;
        set(failed("Mémoire insuffisante."));
    }
}

}  // namespace

void check() { spawn(farouk::UpdateState::Checking, checkTask); }

void install() {
    if (state().phase != farouk::UpdateState::Available) return;
    spawn(farouk::UpdateState::Downloading, installTask);
}

farouk::UpdateState state() {
    std::lock_guard<std::mutex> l(mu);
    return st;
}

void markValid() {
    const esp_partition_t* p = esp_ota_get_running_partition();
    esp_ota_img_states_t s;
    if (esp_ota_get_state_partition(p, &s) == ESP_OK && s == ESP_OTA_IMG_PENDING_VERIFY) {
        esp_ota_mark_app_valid_cancel_rollback();
        ESP_LOGI(TAG, "new firmware %s confirmed", esp_app_get_description()->version);
    }
}

void restart() { esp_restart(); }

}  // namespace ota
