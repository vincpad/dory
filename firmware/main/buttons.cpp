#include "buttons.h"

#include "board.h"
#include "esp_timer.h"
#include "freertos/task.h"

namespace buttons {
namespace {

constexpr int kPollMs = 10;
constexpr int kDebounceMs = 20;
constexpr int kOkLongMs = 800;
constexpr int kBootHoldMs = 400;
constexpr int kRepeatDelayMs = 500;
constexpr int kRepeatEveryMs = 180;

struct Button {
    gpio_num_t pin;
    dory::Key key;
    bool down = false;       // debounced state
    int stableMs = 0;        // time the raw level has differed from `down`
    int heldMs = 0;
    bool fired = false;      // long / hold / repeat already sent
    int nextRepeatMs = 0;
};

Button keys[] = {
    {board::kKeyUp, dory::Key::Up},
    {board::kKeyDown, dory::Key::Down},
    {board::kKeyOk, dory::Key::Ok},
    {board::kKeyBoot, dory::Key::Back},
};
QueueHandle_t out;
volatile bool swap = false;

void send(dory::Key k, dory::Press p) {
    if (swap && k == dory::Key::Up) k = dory::Key::Down;
    else if (swap && k == dory::Key::Down) k = dory::Key::Up;
    dory::Event e{k, p};
    xQueueSend(out, &e, 0);
}

void pressed(Button& b) {
    b.heldMs = 0;
    b.fired = false;
    // ▲▼ react at once, then repeat while held.
    if (b.key == dory::Key::Up || b.key == dory::Key::Down) {
        send(b.key, dory::Press::Short);
        b.nextRepeatMs = kRepeatDelayMs;
    }
}

void released(Button& b) {
    if (b.key == dory::Key::Ok && !b.fired) send(b.key, dory::Press::Short);
    if (b.key == dory::Key::Back) send(b.key, b.fired ? dory::Press::HoldEnd : dory::Press::Short);
}

void held(Button& b) {
    b.heldMs += kPollMs;
    switch (b.key) {
        case dory::Key::Ok:
            if (!b.fired && b.heldMs >= kOkLongMs) {
                b.fired = true;
                send(b.key, dory::Press::Long);
            }
            break;
        case dory::Key::Back:
            if (!b.fired && b.heldMs >= kBootHoldMs) {
                b.fired = true;
                send(b.key, dory::Press::HoldStart);
            }
            break;
        default:
            if (b.heldMs >= b.nextRepeatMs) {
                send(b.key, dory::Press::Repeat);
                b.nextRepeatMs += kRepeatEveryMs;
            }
    }
}

void task(void*) {
    for (;;) {
        for (auto& b : keys) {
            bool raw = gpio_get_level(b.pin) == 0;
            if (raw != b.down) {
                b.stableMs += kPollMs;
                if (b.stableMs >= kDebounceMs) {
                    b.down = raw;
                    b.stableMs = 0;
                    if (raw) pressed(b); else released(b);
                }
            } else {
                b.stableMs = 0;
                if (b.down) held(b);
            }
        }
        vTaskDelay(pdMS_TO_TICKS(kPollMs));
    }
}

}  // namespace

void start(QueueHandle_t queue) {
    out = queue;
    for (auto& b : keys) {
        gpio_config_t io = {};
        io.pin_bit_mask = 1ULL << b.pin;
        io.mode = GPIO_MODE_INPUT;
        io.pull_up_en = GPIO_PULLUP_ENABLE;
        gpio_config(&io);
        // A key already down at boot (the one that woke us) is ignored until
        // released, except BOOT: held from sleep, it still starts a dictation.
        b.down = gpio_get_level(b.pin) == 0;
        b.fired = b.key != dory::Key::Back;
    }
    xTaskCreate(task, "buttons", 3072, nullptr, 10, nullptr);
}

void setSwapUpDown(bool s) { swap = s; }

bool anyDown() {
    for (auto& b : keys)
        if (b.down) return true;
    return false;
}

}  // namespace buttons
