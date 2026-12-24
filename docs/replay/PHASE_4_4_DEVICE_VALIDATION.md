# Rabbit ReplayCore Phase 4.4 real-device validation

Runtime validation in this environment is **UNTESTED**. There is no Android device, adb or
`libminecraftpe.so` here. Use this procedure on a real Android ARM64 device with Minecraft
Bedrock **1.26.71** and the **diagnostic APK**.

## Build to install

- Diagnostic APK: `app/build/outputs/apk/diagnostic/app-diagnostic.apk`
  - Application id: `org.rabbit.client` (installs over the normal app)
  - Debuggable, not minified, version name ends with `-diagnostic`
  - Includes `lib/arm64-v8a/librabbitreplay.so`, logcat tag `RabbitReplay`
  - Installs a fatal-signal handler (diagnostic build only) that appends to
    `Android/data/org.rabbit.client/files/diagnostics/rabbit-replay-crash.log`
  - Writes the latest native status snapshot to
    `Android/data/org.rabbit.client/files/diagnostics/rabbit-replay-status.txt`

## Evidence to capture

The workflow must capture all of these:

1. Hook status
2. Minecraft version
3. Replay initialization
4. Player playback
5. Entity reconstruction status
6. Block reconstruction status
7. Crash logs

Start a logcat capture before launching Minecraft:

```sh
adb logcat -c
adb logcat -v threadtime -s RabbitReplay:V > rabbit-replay-live.log
```

Keep it running during all steps. At the end, run the evidence collector:

```sh
chmod +x tools/replay/collect_device_evidence.sh
tools/replay/collect_device_evidence.sh rabbit-replay-evidence
```

The collector writes `device-info.txt`, `rabbit-replay-device.log`, `crash-buffer.log`,
`full-logcat.log`, `app-files-listing.txt` and `app-files/` (replays and diagnostics).
It has **not** been run here because no device or adb exists in this environment.

## A. Hook status and Minecraft version

1. Install the diagnostic APK and launch Minecraft 1.26.71 from Rabbit Client.
2. In `rabbit-replay-device.log`, find:
   - `bootstrap reason=minecraft_started ... buildType=diagnostic ... version=1.26.71`
   - `initialize version=1.26.71 target=1.26.71 module=loaded=1 ...`
   - `signatures=rules=BedrockTools-v1.5.18;...;missingRequired=none;duplicate=none`
   - `hooks installed ... clientUpdate=1 timeHook=1 turnDeltaHook=1 ... recordingReady=1 playbackReady=1 setTime=1 releaseBuffer=1`
   - `crash handler installed path=...`
3. Confirm `diagnostics written ... state=IDLE hooks=1`.
4. Open the in-game Replay menu. State must not be `UNAVAILABLE`.
5. If any required signature is missing or duplicated, stop. Do not test recording.

Record: device model, Android version, app version, Minecraft `versionName` from
`device-info.txt`.

## B. Replay initialization and recording

1. Join a multiplayer server (use a test server or world you can risk changing).
2. In the Replay menu, start recording. Confirm log:
   - `recording armed path=...` if outside a world
   - `startRecording path=... headerBytes=...`
   - `recording progress events=... elapsedMs=... knownActors=...` every ~5 s
3. Perform each action with at least one second between actions:
   - Walk 10 blocks, turn the camera, jump.
   - Place one block and break one block.
   - Let nearby mobs or other players move.
   - Wait for a time or weather change.
4. Stop recording or leave the world. Confirm:
   - `finalizeRecording keep=1 ok=1 events=<nonzero> path=...`
   - status snapshot has `state=IDLE`, `events=<nonzero>`, `recordingPath=...`
5. Keep the `.rbr` file from `app-files/replays/` and its SHA-256.

## C. Player playback

1. In Replay Studio pick the recorded `.rbr` and start playback.
2. Confirm a new temporary world with a fresh name loads and no server world opens.
3. Confirm log:
   - `preparePlayback path=... playerSamples=<n> worldSamples=<n> entityTracks=<n> blockChanges=<n> ...`
   - `startPlayback positionMs=0 durationMs=... speed=1.00 players=... worlds=... entityTracks=... blocks=...`
   - `playback positionMs=... state=PLAYING speed=1.00 timeTicks=... rain=... lightning=... frameEntities=... frameBlocks=... entityReconstruction=unsupported blockReconstruction=unsupported` (about once per second)
4. Confirm player movement, camera follow, time and weather reproduce the recording.
5. Press Pause, Play, -5 s, +5 s, -15 s, +15 s, 0.5x, 2x and Stop in the in-game panel.
   Confirm log lines `playback paused`, `playback resumed`, `playback seek`, `playback speed`,
   `playback stopped`, and that position/time/weather respond.
6. Seek to the middle and back to 0. Confirm `frameEntities` and `frameBlocks` change as
   expected from the recording.

## D. Entity and block reconstruction status

For this build, expected results are:

- `entityReconstruction=unsupported`
- `entityReconstructionReason=no source-verified actor spawn or remove function for 1.26.71 ARM64`
- `blockReconstruction=unsupported`
- `blockReconstructionReason=no source-verified BlockSource::setBlock or removeBlock function for 1.26.71 ARM64`
- `frameEntities` / `frameBlocks` > 0 when the recording contains those events, which proves
  the playback engine schedules reconstruction data, but the world is **not** mutated.

Do not mark entity or block reconstruction as PASS. It is **unsupported** until a
source-verified function and runtime adapter exist. Confirm the status fields above are
present in `app-files/diagnostics/rabbit-replay-status.txt`.

## E. Crash logs

1. Check `crash-buffer.log` for fatal exceptions.
2. Check `app-files/diagnostics/rabbit-replay-crash.log` (exists when the handler was
   installed; has `=== RabbitReplay native crash ===` only if a fatal signal occurred).
3. A crash entry lists `signal=`, `name=`, `pid=`, `fault=` and up to 32 `frame` lines with
   `pc=`, `module=`, `offset=` and optional `symbol=`.
4. If the app crashes, keep the crash log, crash buffer and full logcat.

## Pass/fail record

Mark each step PASS, FAIL or NOT RUN. A build or source check is not runtime proof.
Suggested rows:

| Step | Result | Evidence |
| --- | --- | --- |
| A. Hook status and version | | `rabbit-replay-device.log`, `device-info.txt` |
| B. Record multiplayer session | | `replays/*.rbr`, log |
| C. Player playback and controls | | log, screenshot/video |
| D. Entity/block status honest | | `rabbit-replay-status.txt` |
| E. Crash logs captured | | `crash-buffer.log`, crash file |
