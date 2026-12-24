# Rabbit ReplayCore Phase 4.3 device validation

Runtime validation is **UNTESTED** in the build environment. No Android device, adb or
`libminecraftpe.so` is available there. Use this procedure on a real Android ARM64 device
with Minecraft Bedrock **1.26.71** and the **diagnostic APK**.

## Build to install

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Diagnostic APK: `app/build/outputs/apk/diagnostic/app-diagnostic.apk`
  - Application id: `org.rabbit.client` (same id as the normal build; installing it replaces the normal app)
  - Debuggable, not minified, version name ends with `-diagnostic`, includes `librabbitreplay.so` and logcat tag `RabbitReplay`.

## Source verification boundary

The following functions are source-verified from QYCottage/BedrockTools v1.5.18
(commit `590e49e76baca84b993c681a6ce2b55f7b777ed9`, Minecraft 1.26.71 ARM64):

- Recording: `ClientInstanceUpdate`, `ClientInstanceGetLocalPlayer`, `Time`,
  `ActorFetchNearbyActorsSorted`, `BlockSourceGetBlock`, `BlockSourceGetDimensionId`,
  block edit hooks, `LocalPlayerApplyTurnDelta`.
- Playback: player pose/rotation fields, camera follow through the local player, `Time`,
  `SetTime`, weather fields, `LocalPlayerApplyTurnDelta` suppression.

No source-verified function exists in that hook set for:

- Setting a block from a block name (`BlockSource::setBlock` has no verified signature).
- Removing/breaking a block (`BlockSource::removeBlock` has no verified signature).
- Creating an actor (`ActorFactory`/spawner has no verified signature).
- Removing an actor from the world.

The engine parses, validates, interpolates and schedules entity and block reconstruction
data, but the runtime reports `entityReconstruction=unsupported` and
`blockReconstruction=unsupported` until verified functions are added. Do not claim full
replay if these report `unsupported`.

## Install and capture logcat

```sh
adb install -r app/build/outputs/apk/diagnostic/app-diagnostic.apk
adb logcat -c
adb logcat -s RabbitReplay:V > rabbit-replay-device.log
```

Keep the logcat command running during all steps below.

## A. Hook initialization

1. Launch Minecraft 1.26.71 from Rabbit Client (diagnostic install).
2. In logcat, find `initialize version=... target=1.26.71 signatures=...`.
3. Confirm:
   - `missingRequired=none`
   - `duplicate=none`
   - `hooks installed ... clientUpdate=1 timeHook=1 turnDeltaHook=1 blockHooks=1`
   - `recordingReady=1 playbackReady=1 setTime=1 releaseBuffer=1`
4. Open Rabbit's in-game Replay menu and confirm status is not `UNAVAILABLE`.
5. If any required signature is missing or duplicated, stop. Do not test recording.

## B. Real multiplayer recording

1. Join a multiplayer server with the diagnostic build. Do not use a world you cannot
   risk changing for the first run.
2. Open Replay menu, start recording, and wait for status `RECORDING`.
3. Perform each action with at least one second between actions:
   - Walk 10 blocks, turn the camera, jump.
   - Place one block and break one block.
   - Let nearby mobs or other players move.
   - Wait for a time/weather change.
4. Stop recording or leave the world. Confirm `finalizeRecording keep=1 ok=1`.
5. Pull the `.rbr` file from the app external files `replays` directory and run the
   checksum/native parse checks on a workstation.
6. Confirm the file has events of types `PLAYER_STATE`, `WORLD_STATE`, `ENTITY_STATE`,
   and `BLOCK_CHANGE`. Keep the file as evidence.

## C. Isolated replay-world playback

1. In Replay Studio pick the recorded `.rbr` and start playback.
2. Confirm a new temporary world with a fresh name appears and no server world is opened.
3. In logcat confirm `preparePlayback ... playerSamples>0 ...` and `startPlayback ...`.
4. Confirm player movement, camera follow, time and weather reproduce the recording.
5. Press Pause, Play, -5 s, +5 s, -15 s, +15 s, 0.5x, 2x and Stop in the in-game panel.
   Confirm position, time and weather jump or change speed as expected.
6. Seek to the middle and back to 0. Confirm block and entity status fields are present:
   - `playbackBlockChanges`, `playbackEntityTracks`, `frameBlocks`, `frameEntities`
   - `entityReconstruction=unsupported`, `blockReconstruction=unsupported` in this build.
7. Confirm the original server world and player data were not modified. Exit the temp
   world and verify the server is unchanged.

## D. Evidence to keep

- `rabbit-replay-device.log` from install through playback.
- The recorded `.rbr` file and its SHA-256.
- Screenshots or screen recording of recording and playback.
- Minecraft version, device model, Android version and app package id.
- Any crash log (`adb logcat -b crash`) if a step fails.

Mark each step PASS, FAIL or NOT RUN. A build-only or source check is not runtime proof.
