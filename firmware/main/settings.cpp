#include "settings.h"

#include <vector>

#include "nvs.h"
#include "nvs_flash.h"

namespace settings {

void init() {
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        nvs_flash_erase();
        nvs_flash_init();
    }
}

std::string get(const char* key, const std::string& fallback) {
    nvs_handle_t h;
    if (nvs_open(kNamespace, NVS_READONLY, &h) != ESP_OK) return fallback;
    size_t len = 0;
    std::string out = fallback;
    if (nvs_get_blob(h, key, nullptr, &len) == ESP_OK) {
        std::vector<char> buf(len);
        if (nvs_get_blob(h, key, buf.data(), &len) == ESP_OK) out.assign(buf.data(), len);
    }
    nvs_close(h);
    return out;
}

void set(const char* key, const std::string& value) {
    nvs_handle_t h;
    if (nvs_open(kNamespace, NVS_READWRITE, &h) != ESP_OK) return;
    nvs_set_blob(h, key, value.data(), value.size());
    nvs_commit(h);
    nvs_close(h);
}

void erase(const char* key) {
    nvs_handle_t h;
    if (nvs_open(kNamespace, NVS_READWRITE, &h) != ESP_OK) return;
    nvs_erase_key(h, key);
    nvs_commit(h);
    nvs_close(h);
}

}  // namespace settings
