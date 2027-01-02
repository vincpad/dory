// Farouk e-ink: main loop. Buttons and the console feed events to the shell
// (core/ui.h), which renders frames pushed to the panel; idle, the device
// shows the ambient screen and sleeps.
#include <cstring>
#include <string>

#include "buttons.h"
#include "console.h"
#include "display.h"
#include "esp_heap_caps.h"
#include "esp_log.h"
#include "esp_sleep.h"
#include "esp_system.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/task.h"
#include "net.h"
#include "ota.h"
#include "platform.h"
#include "sdcard.h"
#include "settings.h"
#include "setupap.h"
#include "audio.h"
#include "board.h"
#include "pmic.h"

namespace {

const char* TAG = "farouk";
constexpr uint32_t kIdleMs = 60 * 1000;            // then the ambient screen and sleep
constexpr uint32_t kSyncEveryMs = 10 * 60 * 1000;  // while awake
constexpr uint64_t kSleepSyncUs = 30ULL * 60 * 1000 * 1000;

uint32_t nowMs() { return static_cast<uint32_t>(esp_timer_get_time() / 1000); }


Platform platform;
uint8_t* frame;
QueueHandle_t events, commands;
bool powerSleep = false;  // PWR pressed (or « sleep » on the console)
uint32_t swallowUntil = 0;  // keys before this are ignored (after a wake)
bool showAmbient = false;  // « ambient » on the console: show it and stay awake
constexpr uint32_t kWeatherEveryMs = 20 * 60 * 1000;

uint32_t nowMs();
void freshWeather() {
    if (net::online() && (platform.weatherAtMs == 0 || nowMs() - platform.weatherAtMs > kWeatherEveryMs))
        platform.refreshWeather();
}

void render(farouk::Shell& shell, farouk::Refresh mode) {
    farouk::Canvas canvas(frame, platform.flipped());
    shell.render(canvas);
    display::show(frame, mode);
}

void command(const char* line, farouk::Shell& shell) {
    std::string l(line);
    auto arg = [&](size_t n) { return l.size() > n ? l.substr(n) : std::string(); };
    if (l.rfind("wifi ", 0) == 0) {
        // wifi <ssid> <password>, or wifi "name with spaces" <password>.
        std::string rest = arg(5), ssid, pass;
        if (!rest.empty() && rest[0] == '"') {
            size_t end = rest.find('"', 1);
            ssid = rest.substr(1, end == std::string::npos ? std::string::npos : end - 1);
            if (end != std::string::npos && end + 2 <= rest.size()) pass = rest.substr(end + 2);
        } else {
            size_t sp = rest.find(' ');
            ssid = rest.substr(0, sp);
            if (sp != std::string::npos) pass = rest.substr(sp + 1);
        }
        settings::set(settings::kWifiSsid, ssid);
        settings::set(settings::kWifiPass, pass);
        net::reconfigure();
        std::printf("OK wifi \"%s\"\n", ssid.c_str());
    } else if (l.rfind("server ", 0) == 0) {
        settings::set(settings::kServer, arg(7));
        std::printf("OK server %s\n", arg(7).c_str());
    } else if (l == "shot") {
        console::printShot(frame, farouk::Canvas::kBytes);
    } else if (l == "sync") {
        bool changed = platform.sync();
        std::printf("OK sync changed=%d online=%d paired=%d\n", changed, net::online(), platform.paired());
        shell.dataChanged();
    } else if (l == "status") {
        std::printf("STATUS online=%d paired=%d clock=%s today=%d server=%s ssid=%s flipped=%d heap=%u psram=%u\n",
                    net::online(), platform.paired(), net::timeHHMM().c_str(), platform.data.todayCount(),
                    settings::get(settings::kServer).c_str(), settings::get(settings::kWifiSsid).c_str(),
                    platform.flipped(), static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_INTERNAL)),
                    static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM)));
    } else if (l == "unpair") {
        platform.unpair();
        shell.home();
        std::printf("OK unpaired\n");
    } else if (l.rfind("nosleep ", 0) == 0) {
        settings::set(settings::kNoSleep, arg(8) == "1" ? "1" : "");
        std::printf("OK nosleep %s\n", arg(8).c_str());
    } else if (l == "setup") {
        shell.openSetup();
        std::printf("OK setup\n");
    } else if (l == "flip") {
        platform.setFlipped(!platform.flipped());
        shell.markFull();
        std::printf("OK flipped=%d\n", platform.flipped());
    } else if (l == "ambient") {
        showAmbient = true;  // a key brings the screens back
        std::printf("OK ambient\n");
    } else if (l == "wav") {
        size_t size = 0;
        const uint8_t* w = audio::wav(size);
        if (w) console::printShot(w, size);  // same base64 framing
        else std::printf("no recording\n");
    } else if (l.rfind("meteo ", 0) == 0) {
        // meteo <lat> <lon> <place>, or meteo off
        std::string rest = arg(6);
        if (rest == "off") {
            settings::erase(settings::kMeteoLat);
            settings::erase(settings::kMeteoLon);
            settings::erase(settings::kMeteoPlace);
            settings::erase(settings::kMeteoCache);
            platform.status.weather = {};
            std::printf("OK meteo off\n");
        } else {
            size_t a = rest.find(' '), b = a == std::string::npos ? a : rest.find(' ', a + 1);
            settings::set(settings::kMeteoLat, rest.substr(0, a));
            settings::set(settings::kMeteoLon, a == std::string::npos ? "" : rest.substr(a + 1, b - a - 1));
            settings::set(settings::kMeteoPlace, b == std::string::npos ? "" : rest.substr(b + 1));
            bool ok = platform.refreshWeather();
            std::printf("OK meteo %s fetched=%d temp=%d code=%d\n", settings::get(settings::kMeteoPlace).c_str(), ok,
                        platform.status.weather.temperature, platform.status.weather.code);
        }
    } else if (l == "sd") {
        if (!sdcard::mounted()) sdcard::mount();
        platform.scanSounds();
        for (auto& s : platform.soundList()) std::printf("SOUND %s · %s\n", s.name.c_str(), s.detail.c_str());
        shell.markFull();
    } else if (l == "sleep") {
        std::printf("OK sleep\n");
        std::fflush(stdout);
        powerSleep = true;
    } else if (l == "pmic") {
        std::printf("%s\n", pmic::dump().c_str());
    } else if (l == "reboot") {
        esp_restart();
    } else {
        std::printf("Commandes : wifi <ssid> <mdp> · server <url> · sync · status · shot · btn <up|down|ok|okl|back|"
                    "hold|release> · flip · ambient · unpair · nosleep 0|1 · reboot\n");
    }
}

// Ambient screen, light sleep until a key or the sync timer, then back.
void sleepCycle(farouk::Shell& shell) {
    for (;;) {
        platform.status.time = net::timeHHMM();
        farouk::Canvas canvas(frame, platform.flipped());
        shell.renderAmbient(canvas);
        display::showAndSleep(frame);
        net::stop();
        pmic::takeShortPress();  // release the IRQ line, or it would wake us at once
        for (gpio_num_t pin : {board::kKeyUp, board::kKeyOk, board::kKeyDown, board::kKeyBoot, board::kPmicIrq})
            gpio_wakeup_enable(pin, GPIO_INTR_LOW_LEVEL);
        esp_sleep_enable_gpio_wakeup();
        esp_sleep_enable_timer_wakeup(kSleepSyncUs);
        ESP_LOGI(TAG, "sleep");
        esp_light_sleep_start();
        bool timer = esp_sleep_get_wakeup_cause() == ESP_SLEEP_WAKEUP_TIMER;
        for (gpio_num_t pin : {board::kKeyUp, board::kKeyOk, board::kKeyDown, board::kKeyBoot, board::kPmicIrq})
            gpio_wakeup_disable(pin);
        pmic::takeShortPress();  // the PWR press that woke us
        net::start();
        // A key: back to the screens at once (from the cache); the main loop
        // syncs when Wi-Fi is up.
        if (!timer) break;
        // Timer: up to 10 s for Wi-Fi, sync, then sleep again.
        for (int i = 0; i < 100 && !net::online(); i++) vTaskDelay(pdMS_TO_TICKS(100));
        platform.sync();
        freshWeather();
    }
    shell.markFull();
    xQueueReset(events);
    swallowUntil = nowMs() + 300;  // the waking key is not a command
}

}  // namespace

extern "C" void app_main() {
    settings::init();
    events = xQueueCreate(16, sizeof(farouk::Event));
    commands = xQueueCreate(4, sizeof(console::Command));
    console::start(events, commands);
    ESP_LOGI(TAG, "pmic: %s", pmic::init() ? "ok" : "absent");
    pmic::enableKeyIrq();
    ESP_LOGI(TAG, "%s", pmic::dump().c_str());
    frame = static_cast<uint8_t*>(heap_caps_malloc(farouk::Canvas::kBytes, MALLOC_CAP_SPIRAM));
    ESP_LOGI(TAG, "display init, BUSY=%d", gpio_get_level(board::kEpdBusy));
    if (!frame || !display::init()) {
        ESP_LOGE(TAG, "display init failed");
        for (;;) {
            console::Command c;
            if (xQueueReceive(commands, &c, portMAX_DELAY) == pdTRUE) std::printf("%s\n", pmic::dump().c_str());
        }
    }
    ESP_LOGI(TAG, "display ready");
    buttons::start(events);
    buttons::setSwapUpDown(platform.flipped());
    net::start();
    platform.loadCache();
    platform.startWorker();
    sdcard::mount();
    platform.scanSounds();

    farouk::Shell shell(platform, platform.data, platform.status);
    // First start (no Wi-Fi saved): the setup access point at once.
    if (settings::get(settings::kWifiSsid).empty()) shell.openSetup();
    uint32_t lastInput = nowMs(), lastSync = 0;
    std::string lastMinute;
    bool firstSync = false;
    bool validated = false;
    bool ambient = false;  // the ambient screen is shown (awake, on USB power)
    for (;;) {
        // Every queued key is handled before the next render: presses made
        // during a refresh move the selection several rows at once.
        farouk::Event e;
        bool woke = false;
        for (TickType_t wait = pdMS_TO_TICKS(50); xQueueReceive(events, &e, wait) == pdTRUE; wait = 0) {
            lastInput = nowMs();
            if (nowMs() < swallowUntil) continue;  // the key that woke the board
            if (ambient) {
                // A key on the ambient screen brings the screens back
                // (BOOT held still starts a dictation).
                ambient = false;
                woke = true;
                shell.markFull();
                if (!(e.key == farouk::Key::Back && e.press == farouk::Press::HoldStart)) continue;
            }
            shell.handle(e, nowMs());
        }
        if (woke) xQueueReset(events);
        console::Command c;
        if (xQueueReceive(commands, &c, 0) == pdTRUE) {
            command(c.line, shell);
            lastInput = nowMs();
        }
        // Status bar: the clock, the connection and the battery.
        platform.status.online = net::online();
        platform.status.battery = pmic::batteryPercent();
        platform.status.charging = pmic::usbPowered() && platform.status.battery < 100;
        std::string minute = net::timeHHMM();
        if (minute != lastMinute) {
            lastMinute = minute;
            platform.status.time = minute;
            shell.dataChanged();
        }
        if (net::online() && (!firstSync || nowMs() - lastSync > kSyncEveryMs)) {
            firstSync = true;
            lastSync = nowMs();
            // In the background: the screens keep answering meanwhile.
            bool weatherDue = platform.weatherAtMs == 0 || nowMs() - platform.weatherAtMs > kWeatherEveryMs;
            platform.requestSync(weatherDue);
        }
        if (platform.applyPending()) shell.dataChanged();
        farouk::Refresh r = ambient ? farouk::Refresh::None : shell.takeRefresh();
        if (r != farouk::Refresh::None) {
            uint32_t t0 = nowMs();
            render(shell, r);
            ESP_LOGI(TAG, "frame %s in %u ms", r == farouk::Refresh::Full ? "full" : "partial",
                     static_cast<unsigned>(nowMs() - t0));
        }
        shell.tick(nowMs());
        // A new firmware confirms itself after 30 s of normal running; if it
        // resets before, the bootloader goes back to the previous one.
        if (!validated && nowMs() > 30000) {
            validated = true;
            ota::markValid();
        }

        // PWR: the ambient screen with the weather, then sleep (awake while a
        // sound plays: light sleep would stop it).
        // In USB drive mode, light sleep would cut the USB link, and during
        // the Wi-Fi setup the access point: PWR is ignored.
        farouk::UsbDisk usb = platform.usbDiskState();
        bool usbDrive = usb == farouk::UsbDisk::Waiting || usb == farouk::UsbDisk::Connected;
        if (pmic::takeShortPress() && !usbDrive && !setupap::active()) powerSleep = true;
        if (showAmbient) powerSleep = true;
        if (powerSleep) {
            powerSleep = false;
            freshWeather();
            if (platform.playingSound() >= 0 || showAmbient) {
                platform.status.time = net::timeHHMM();
                farouk::Canvas canvas(frame, platform.flipped());
                shell.renderAmbient(canvas);
                display::show(frame, farouk::Refresh::Full);
                ambient = true;
                showAmbient = false;
            } else {
                sleepCycle(shell);
                ambient = false;
                firstSync = false;  // sync as soon as Wi-Fi is back
            }
            lastInput = nowMs();
            continue;
        }
        if (ambient && pmic::usbPowered() && nowMs() - lastInput > kIdleMs) freshWeather();

        bool idle = nowMs() - lastInput > kIdleMs && !shell.keepAwake() && !buttons::anyDown();
        if (idle && !ambient) {
            // On USB power (or nosleep): the ambient screen, but stay awake, so
            // the USB console and flashing keep working. On battery: light sleep.
            if (pmic::usbPowered() || settings::get(settings::kNoSleep) == "1") {
                freshWeather();
                platform.status.time = net::timeHHMM();
                farouk::Canvas canvas(frame, platform.flipped());
                shell.renderAmbient(canvas);
                display::show(frame, farouk::Refresh::Full);
                ambient = true;
            } else {
                sleepCycle(shell);
                lastInput = nowMs();
                firstSync = false;
            }
        }
    }
}
