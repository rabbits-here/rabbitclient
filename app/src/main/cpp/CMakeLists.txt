cmake_minimum_required(VERSION 3.22)
project(levi LANGUAGES CXX)

set(CMAKE_BUILD_TYPE RelWithDebInfo CACHE STRING "Build type" FORCE)
set(BUILD_SHARED_LIBS ON CACHE BOOL "Build shared libraries" FORCE)

if(ANDROID)
    set(CMAKE_POSITION_INDEPENDENT_CODE ON)
    add_link_options("-Wl,-z,max-page-size=16384")
endif()

add_subdirectory(preloader)
add_subdirectory(replay)
add_subdirectory(libHttpClient/Build/libHttpClient.Android)
add_subdirectory(worldtools)
# Supplies the Discord Social SDK C ABI that libgxcore.so imports. The official
# Android SDK artifact is Discord's proprietary download and is not part of this
# repository, so this local implementation answers every entry point with the
# "no Discord client available" result. That keeps libgxcore.so loadable, which is
# what native image preparation needs before Minecraft can start.
add_subdirectory(discordrpc)
