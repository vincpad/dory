#include "usbdisk.h"

#include "esp_log.h"
#include "sdcard.h"
#include "tinyusb.h"
#include "tusb.h"
#include "tusb_msc_storage.h"

namespace usbdisk {
namespace {

const char* TAG = "usbdisk";
farouk::UsbDisk st = farouk::UsbDisk::Off;

}  // namespace

void start() {
    if (st != farouk::UsbDisk::Off) return;
    sdmmc_card_t* card = sdcard::releaseForUsb();
    if (!card) {
        ESP_LOGW(TAG, "no card");
        st = farouk::UsbDisk::NoCard;
        return;
    }
    ESP_LOGW(TAG, "the USB serial console stops now; it comes back after a restart");
    // The console's USB-Serial-JTAG has no host any more: keep the logs quiet
    // (writes would wait for a host that is gone).
    esp_log_level_set("*", ESP_LOG_NONE);
    tinyusb_msc_sdmmc_config_t msc = {};
    msc.card = card;
    if (tinyusb_msc_storage_init_sdmmc(&msc) != ESP_OK) {
        st = farouk::UsbDisk::NoCard;
        return;
    }
    tinyusb_config_t usb = {};
    if (tinyusb_driver_install(&usb) != ESP_OK) {
        st = farouk::UsbDisk::NoCard;
        return;
    }
    st = farouk::UsbDisk::Waiting;
}

farouk::UsbDisk state() {
    if (st == farouk::UsbDisk::Waiting || st == farouk::UsbDisk::Connected)
        st = tud_mounted() ? farouk::UsbDisk::Connected : farouk::UsbDisk::Waiting;
    return st;
}

}  // namespace usbdisk
