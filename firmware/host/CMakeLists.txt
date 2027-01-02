# Host build of the portable core: screen simulator (PNG) and unit tests.
# Runs in the espressif/idf image (make firmware-test / firmware-sim), which
# provides g++ and the cJSON sources of ESP-IDF's json component.
cmake_minimum_required(VERSION 3.16)
project(farouk_host CXX C)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_compile_options(-Wall -Wextra -Werror -Wno-unused-parameter)

set(CJSON_DIR $ENV{IDF_PATH}/components/json/cJSON)
add_library(cjson STATIC ${CJSON_DIR}/cJSON.c)
target_include_directories(cjson PUBLIC ${CJSON_DIR})
target_compile_options(cjson PRIVATE -w)

file(GLOB CORE_SRC ${CMAKE_SOURCE_DIR}/../core/*.cpp ${CMAKE_SOURCE_DIR}/../core/*.c)
add_library(core STATIC ${CORE_SRC})
target_include_directories(core PUBLIC ${CMAKE_SOURCE_DIR}/../core)
target_link_libraries(core PUBLIC cjson)

add_executable(sim sim.cpp png.cpp)
target_link_libraries(sim core)
add_executable(sounds sounds_main.cpp)
target_link_libraries(sounds core)
add_executable(tests tests.cpp)
target_link_libraries(tests core)
