# Farouk e-ink firmware (docs/eink/DESIGN.md), ESP-IDF >= 5.5.6.
# Build: make firmware (Docker image espressif/idf); flash: make firmware-flash.
cmake_minimum_required(VERSION 3.16)
# The app version shown in Réglages → À propos: FAROUK_VERSION from the release
# (like the Android app), else "dev".
if(DEFINED ENV{FAROUK_VERSION})
    set(PROJECT_VER "$ENV{FAROUK_VERSION}")
else()
    set(PROJECT_VER "dev")
endif()
include($ENV{IDF_PATH}/tools/cmake/project.cmake)
project(farouk)
