#pragma once

#include <cstdint>
#include <string>

namespace rabbit {

/**
 * Native Rabbit ReplayCore.
 *
 * Capture and playback are driven by a small, version-gated hook set adapted from
 * the MIT-licensed QYCottage/BedrockTools project (v1.5.18 signatures, Minecraft
 * 1.26.71 ARM64). No address is used unless its signature matches exactly one
 * executable location at runtime. The core never edits Minecraft's APK, files,
 * server data or chat commands.
 */
class ReplayCore {
public:
    static ReplayCore& instance();

    std::string initialize(const std::string& minecraftVersion, bool force);
    std::string statusText();

    bool startRecording(const std::string& path, const std::string& headerJson);
    bool cancelArmedRecording();
    bool stopAndFinalizeRecording();

    bool preparePlayback(const std::string& path);
    bool setPaused(bool paused);
    bool seekToMs(int64_t positionMs);
    bool setSpeed(float speed);
    bool stopPlayback();

    // Diagnostics (Phase 4.4). Write the current status and module facts to a file.
    bool writeDiagnostics(const std::string& path);
    // Install a fatal-signal handler that appends signal and backtrace to path.
    bool installCrashHandler(const std::string& path);

    // Hook entry points (game thread).
    void onClientUpdate(void* clientInstance);
    bool onTurnDelta(void* player, void* delta);
    int onGetTime(void* level);
    void onStartDestroyBlock(void* gameMode, const void* position, uint8_t face);
    void onStopDestroyBlock(void* gameMode, const void* position);
    void onStartBuildBlock(void* gameMode, const void* position, uint8_t face);

    struct Impl;

private:
    ReplayCore();
    Impl* impl_;
};

/** CRC32 over a byte range (used by tests/tools and the RBR1 writer). */
uint32_t crc32(const uint8_t* data, size_t size);

} // namespace rabbit
