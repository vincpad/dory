# Dory e-ink firmware (docs/eink/DESIGN.md), ESP-IDF >= 5.5.6.
# Build: make firmware (Docker image espressif/idf); flash: make firmware-flash.
cmake_minimum_required(VERSION 3.16)
include($ENV{IDF_PATH}/tools/cmake/project.cmake)
project(dory)
