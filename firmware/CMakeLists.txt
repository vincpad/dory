# Dory e-ink firmware (docs/eink/DESIGN.md), ESP-IDF >= 5.5.6.
# Build: make firmware (Docker image espressif/idf); flash: make firmware-flash.
cmake_minimum_required(VERSION 3.16)
# The app version shown in Réglages → À propos: DORY_VERSION from the release
# (like the Android app), else "dev".
if(DEFINED ENV{DORY_VERSION})
    set(PROJECT_VER "$ENV{DORY_VERSION}")
else()
    set(PROJECT_VER "dev")
endif()
include($ENV{IDF_PATH}/tools/cmake/project.cmake)
project(dory)
