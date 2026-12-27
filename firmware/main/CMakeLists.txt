file(GLOB CORE_SRC "${CMAKE_CURRENT_LIST_DIR}/../core/*.cpp" "${CMAKE_CURRENT_LIST_DIR}/../core/*.c")
idf_component_register(
    SRCS main.cpp display.cpp buttons.cpp console.cpp net.cpp platform.cpp settings.cpp pmic.cpp audio.cpp sdcard.cpp ota.cpp usbdisk.cpp setupap.cpp ${CORE_SRC}
    INCLUDE_DIRS . ../core
    REQUIRES json nvs_flash esp_wifi esp_netif esp_event esp_http_client esp-tls esp_timer
             esp_driver_spi esp_driver_gpio esp_driver_i2c esp_driver_i2s esp_driver_sdmmc sdmmc fatfs esp_app_format mbedtls app_update espressif__esp_tinyusb esp_http_server)
target_compile_options(${COMPONENT_LIB} PRIVATE -Wno-missing-field-initializers)
