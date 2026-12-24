#!/usr/bin/env bash
# Collect Rabbit ReplayCore device validation evidence from a connected Android device.
#
# Usage: tools/replay/collect_device_evidence.sh [output-directory]
#
# Requires adb, a connected Android ARM64 device with Minecraft Bedrock 1.26.71, and the
# diagnostic Rabbit build installed (org.rabbit.client, debuggable so run-as works).
# Run the manual steps in docs/replay/PHASE_4_4_DEVICE_VALIDATION.md while logcat is
# captured. Capture tools that need no root:
#   - device and version information
#   - RabbitReplay logcat lines and the crash logcat buffer
#   - app replays/*.rbr and diagnostics/rabbit-replay-status.txt, rabbit-replay-crash.log
#
# This script was not run against a device in the build environment (no device/adb).

set -u

OUT_DIR="${1:-rabbit-replay-evidence-$(date +%Y%m%d-%H%M%S)}"
APP_ID="org.rabbit.client"
MC_ID="com.mojang.minecraftpe"

if ! command -v adb >/dev/null 2>&1; then
    echo "ERROR: adb is not on PATH." >&2
    exit 2
fi

if ! adb get-state >/dev/null 2>&1; then
    echo "ERROR: no adb device. Connect an Android ARM64 device with USB debugging." >&2
    exit 2
fi

mkdir -p "$OUT_DIR" || exit 2
echo "Collecting Rabbit ReplayCore evidence into $OUT_DIR"

{
    echo "=== collectedAt ==="
    date -u +"%Y-%m-%dT%H:%M:%SZ"
    echo "=== device props ==="
    adb shell getprop ro.product.manufacturer
    adb shell getprop ro.product.model
    adb shell getprop ro.build.version.release
    adb shell getprop ro.build.version.sdk
    adb shell getprop ro.product.cpu.abi
    adb shell getprop ro.product.cpu.abilist
    echo "=== Rabbit package ==="
    adb shell dumpsys package "$APP_ID" | grep -E "versionName=|versionCode=|firstInstallTime=|lastUpdateTime=" || true
    echo "=== Minecraft package ==="
    adb shell dumpsys package "$MC_ID" | grep -E "versionName=|versionCode=|firstInstallTime=|lastUpdateTime=" || true
    echo "=== ABIs and native library check ==="
    adb shell "run-as $APP_ID ls -l lib/arm64 2>/dev/null || run-as $APP_ID ls -l lib/arm64 2>/dev/null" || true
    adb shell "run-as $APP_ID sh -c 'ls -l lib 2>/dev/null'" || true
} > "$OUT_DIR/device-info.txt" 2>&1

echo "Capturing RabbitReplay logcat..."
adb logcat -d -v threadtime -s RabbitReplay:V > "$OUT_DIR/rabbit-replay-device.log" 2>&1
adb logcat -d -v threadtime -b crash > "$OUT_DIR/crash-buffer.log" 2>&1
adb logcat -d -v threadtime > "$OUT_DIR/full-logcat.log" 2>&1

# Pull app files through run-as because the diagnostic build is debuggable.
echo "Pulling app replays and diagnostics via run-as..."
adb shell "run-as $APP_ID sh -c 'ls -l files/replays files/diagnostics 2>&1'" \
    > "$OUT_DIR/app-files-listing.txt" 2>&1

RAW_TAR="$OUT_DIR/app-files.tar"
if adb exec-out "run-as $APP_ID sh -c 'cd files && tar cf - replays diagnostics 2>/dev/null'" > "$RAW_TAR" 2>/dev/null; then
    if [ -s "$RAW_TAR" ]; then
        if mkdir -p "$OUT_DIR/app-files"; then
            tar xf "$RAW_TAR" -C "$OUT_DIR/app-files" 2>/dev/null || true
        fi
    fi
fi
rm -f "$RAW_TAR"

if [ -d "$OUT_DIR/app-files" ]; then
    find "$OUT_DIR/app-files" -type f -print0 2>/dev/null | while IFS= read -r -d '' file; do
        sha256sum "$file"
    done > "$OUT_DIR/app-files-sha256.txt" 2>/dev/null || true
fi

echo
echo "Evidence written to $OUT_DIR:"
echo "  device-info.txt          device, Android, app and Minecraft versions"
echo "  rabbit-replay-device.log RabbitReplay logcat lines"
echo "  crash-buffer.log         Android crash logcat buffer"
echo "  full-logcat.log          full logcat for context"
echo "  app-files/               replays/*.rbr and diagnostics/rabbit-replay-*.{txt,log}"
echo
echo "Check these lines in rabbit-replay-device.log:"
echo "  bootstrap ... buildType=diagnostic ... version=<1.26.71>"
echo "  initialize version=... target=1.26.71 module=loaded=1..."
echo "  hooks installed ... recordingReady=1 playbackReady=1"
echo "  diagnostics written ... state=IDLE hooks=1"
echo "  preparePlayback ... playerSamples=... entityTracks=... blockChanges=..."
echo "  startPlayback ... players=... worlds=... entityTracks=... blocks=..."
echo "  playback positionMs=... frameEntities=... frameBlocks=... entityReconstruction=unsupported blockReconstruction=unsupported"
echo "  finalizeRecording keep=1 ok=1 events=..."
echo "  crash handler installed path=..."
if [ -s "$OUT_DIR/app-files/diagnostics/rabbit-replay-crash.log" ]; then
    echo "  WARNING: a native crash log exists in app-files/diagnostics/rabbit-replay-crash.log"
fi
