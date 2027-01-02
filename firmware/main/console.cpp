#include "console.h"

#include <cstdio>
#include <cstring>

#include "hal/usb_serial_jtag_ll.h"
#include "freertos/task.h"
#include "mbedtls/base64.h"
#include "ui.h"
#include "esp_log.h"

namespace console {
namespace {

QueueHandle_t events, commands;

bool button(const char* arg, farouk::Event& e) {
    struct {
        const char* name;
        farouk::Key key;
        farouk::Press press;
    } map[] = {
        {"up", farouk::Key::Up, farouk::Press::Short},     {"down", farouk::Key::Down, farouk::Press::Short},
        {"ok", farouk::Key::Ok, farouk::Press::Short},     {"okl", farouk::Key::Ok, farouk::Press::Long},
        {"back", farouk::Key::Back, farouk::Press::Short}, {"hold", farouk::Key::Back, farouk::Press::HoldStart},
        {"release", farouk::Key::Back, farouk::Press::HoldEnd},
    };
    for (auto& m : map)
        if (!std::strcmp(arg, m.name)) {
            e = {m.key, m.press};
            return true;
        }
    return false;
}

// Reads a line from the USB console by polling the USB-Serial-JTAG receive
// FIFO: installing the driver triggers an interrupt storm on this board (IDF
// 5.5.6), and the VFS read without driver gets nothing.
bool readLine(char* line, size_t size) {
    static size_t len = 0;
    char ch;
    for (;;) {
        // Straight from the USB-Serial-JTAG receive FIFO.
        if (!usb_serial_jtag_ll_rxfifo_data_available()) break;
        uint8_t b;
        if (usb_serial_jtag_ll_read_rxfifo(&b, 1) != 1) break;
        ch = static_cast<char>(b);
        if (ch == '\n' || ch == '\r') {
            if (len == 0) continue;
            line[len] = 0;
            len = 0;
            return true;
        }
        if (len + 1 < size) line[len++] = ch;
    }
    return false;
}

void task(void*) {
    static char line[192];
    for (;;) {
        if (!readLine(line, sizeof line)) {
            vTaskDelay(pdMS_TO_TICKS(30));
            continue;
        }
        ESP_LOGI("console", "> %s", line);
        farouk::Event e;
        if (!std::strncmp(line, "btn ", 4) && button(line + 4, e)) {
            xQueueSend(events, &e, portMAX_DELAY);
            continue;
        }
        Command c = {};
        std::strncpy(c.line, line, sizeof c.line - 1);
        xQueueSend(commands, &c, portMAX_DELAY);
    }
}

}  // namespace

void start(QueueHandle_t ev, QueueHandle_t cmd) {
    events = ev;
    commands = cmd;
    xTaskCreate(task, "console", 4096, nullptr, 5, nullptr);
}

void printShot(const uint8_t* frame, size_t size) {
    std::printf("SHOT-BEGIN %u\n", static_cast<unsigned>(size));
    unsigned char out[128];
    for (size_t off = 0; off < size; off += 48) {
        size_t n = size - off < 48 ? size - off : 48;
        size_t olen = 0;
        mbedtls_base64_encode(out, sizeof out, &olen, frame + off, n);
        std::fwrite(out, 1, olen, stdout);
        std::fputc('\n', stdout);
        if ((off / 48) % 64 == 0) std::fflush(stdout);
    }
    std::printf("SHOT-END\n");
    std::fflush(stdout);
}

}  // namespace console
