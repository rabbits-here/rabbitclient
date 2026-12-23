cmake_minimum_required(VERSION 3.22)
project(rabbitreplay LANGUAGES CXX)

if(NOT ANDROID)
    message(FATAL_ERROR "rabbit replay native core is an Android runtime target.")
endif()

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(rabbitreplay SHARED
        src/rabbit_replay.cpp
        src/replay_jni.cpp
)

target_include_directories(rabbitreplay PRIVATE
        include
        ../preloader/src)

target_compile_options(rabbitreplay PRIVATE
        $<$<COMPILE_LANG_AND_ID:CXX,Clang,GNU>:-fvisibility=hidden -fvisibility-inlines-hidden -Wall -Wextra>)

find_library(log-lib log REQUIRED)

# Reuses the MIT-licensed GlossHook static library that is already part of the
# project (read-only). Rabbit does not modify the preloader submodule.
if(CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a")
    set(REPLAY_GLOSSHOOK_PATH "${CMAKE_CURRENT_SOURCE_DIR}/../preloader/lib/ARM64/libGlossHook.a")
else()
    message(FATAL_ERROR "Native ReplayCore signatures are ARM64 only: ${CMAKE_ANDROID_ARCH_ABI}")
endif()

if(NOT EXISTS "${REPLAY_GLOSSHOOK_PATH}")
    message(FATAL_ERROR "GlossHook static library not found: ${REPLAY_GLOSSHOOK_PATH}")
endif()

target_link_libraries(rabbitreplay PRIVATE
        ${REPLAY_GLOSSHOOK_PATH}
        ${log-lib}
        dl
)

install(TARGETS rabbitreplay
        LIBRARY DESTINATION lib
        RUNTIME DESTINATION bin)
