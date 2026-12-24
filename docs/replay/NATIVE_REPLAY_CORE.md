# Native Rabbit ReplayCore (Phase 4.3)

## Flarial investigation result

Flarial's public replay documentation (`flarialmc/replay-docs`) describes the workflow:
arm recording, record the next world, leave cleanly to finalize `.flrreplay`, open Replay
Manager, play into a temporary private replay world, and control pause / ±5–15 s seek /
speed 0.25–4x / camera. The public Windows source (`flarialmc/dll-oss`) contains no replay
implementation, and the Android app is closed source. Rabbit therefore does **not** copy
Flarial code, does not parse `.flrreplay`, and implements its own native core.

## Native design

`app/src/main/cpp/replay` builds `librabbitreplay.so` (ARM64 only):

| Part | Purpose |
|---|---|
| Signature scanner | Scans `libminecraftpe.so` executable PT_LOAD segments and accepts an address only when a signature matches exactly once. |
| GlossHook detours | Reuses the project's MIT-licensed `libGlossHook.a`; the preloader submodule is untouched. |
| RBR1 writer | Writes the same `.rbr` v1 layout as `ReplayFormat.kt` (big-endian events, CRC32, trailer). Finalization uses `.rbr.partial` + atomic rename. |
| Replay engine | Pure native C++ parser, timeline, player/world interpolation, entity tracks, ordered block state reconstruction, and playback transport. Host-tested. |
| RBR1 playback reader | Loads all event types from native `.rbr` files. |
| JNI bridge | `org.levimc.launcher.core.replay.NativeReplayCore` exposes initialize, status, record, playback transport. |

### Version and hook gate

The copied signature rules come from QYCottage/BedrockTools v1.5.18 (MIT, commit
`590e49e76baca84b993c681a6ce2b55f7b777ed9`), which targets Minecraft **1.26.71** ARM64.
Rabbit enables the core only when:

1. the selected Minecraft version starts with `1.26.71`; and
2. every required signature resolves to **one** address at runtime.

No address is guessed. If a signature is missing, duplicated or the version differs, the
runtime reports `UNAVAILABLE`, installs no hooks and lists the reason.

### Hooks used

Required for recording/playback:
`ClientInstanceUpdate`, `ClientInstanceGetLocalPlayer`, `Time`,
`ActorFetchNearbyActorsSorted`, `BlockSourceGetBlock`.
Optional when uniquely resolved: `BlockSourceGetDimensionId`,
`LocalPlayerApplyTurnDelta`, `GameModeStartDestroyBlock` / `StopDestroyBlock` /
`StartBuildBlock`, and the survival-mode block edit variants.

### Data captured by native recording

- `PLAYER_STATE` and `CAMERA_POSE` at 10 Hz: x/y/z, yaw/pitch, dimension.
- `WORLD_STATE` at 1 Hz: time of day, rain/lightning level, weather label, dimension.
- `ENTITY_STATE` at 4 Hz for up to 128 nearby actors within 32 blocks, plus
  `ENTITY_SPAWN` / `ENTITY_DESPAWN` markers. Actor identity is the runtime actor pointer
  fingerprint; the actor type is recorded as its categories mask because a safe type-name
  getter is not verified.
- `BLOCK_CHANGE` from the local GameMode hooks (break/place), with block name read through
  the resolved `BlockSourceGetBlock` signature. The place event records the clicked block
  position, not a full post-placement server snapshot.

No incoming or outgoing network packet payload is recorded: no verified generic packet
capture hook is available in this public hook set. No behavior pack, chat command or server
modification is used. Works on any multiplayer server because capture is client-side.

### Replay engine (Phase 4.3)

The pure native engine in `include/replay_engine.hpp` / `src/replay_engine.cpp`:

- Parses and validates RBR1 files: magic, version, header bounds, index/trailer bounds,
  checksum, event count, nondecreasing timestamps, known type codes, payload limits.
- Keeps file order in a timeline with sequence numbers, including equal timestamps.
- Produces structured player, world, entity spawn/state/despawn, and block change events.
- Interpolates player position/yaw/pitch with shortest-angle yaw and world time/weather
  across midnight.
- Builds entity tracks with spawn, interpolated movement and despawn, and ordered block
  state reconstruction (break becomes `minecraft:air`).
- Provides a deterministic playback clock with load/play/pause/seek/speed/tick/stop,
  end detection, clamping and restart from end.
- Native host tests are in `tests/replay_engine_test.cpp` and run through CMake/CTest or
  directly with `g++ -std=c++20`.

### Playback

1. Replay Studio creates a fresh local flat world under the selected profile's
   `minecraftWorlds` directory with `FlatWorldGenerator`, placing spawn at the first recorded
   player pose.
2. It stores the replay path in `NativeReplayBoot` and opens the world with the existing
   `minecraft://connect/?localWorld=<folder>` flow.
3. When `MinecraftActivity` resumes, `NativeReplayBoot` initializes native hooks and calls
   `preparePlayback`.
4. On each `ClientInstanceUpdate`, native playback steps recorded time by speed, samples the
   replay engine and writes the resolved `StateVectorComponent` position and
   `ActorRotationComponent` rotation every frame. It also applies recorded time through the
   `Time` hook and weather levels through the resolved weather fields. Turn delta is zeroed
   during playback so input cannot fight the recording.
5. The in-game Mod Menu Replay panel provides real clickable Pause/Play, ±5 s / ±15 s seek,
   speed 0.25/0.5/1/2/4x and Stop controls. Leaving the replay world ends playback.
6. `NativeReplayBoot` prepares playback only when the activity intent has the matching
   temporary-world `localWorld` URI and no world is loaded. Replay Studio refuses to launch
   while the native core reports a loaded world.

### Native block and entity reconstruction investigation

Checked on 2026-12-24 against QYCottage/BedrockTools v1.5.18 and the unrelated
CometwoGaming fork; also checked public baritone-bedrock and BedrockLua mods:

- BedrockTools v1.5.18 has read/query functions (`BlockSourceGetBlock()` returns a `Block*`,
  `ActorFetchNearbyActorsSorted`, `LevelGetRuntimeActorList`) and verified field offsets for
  `Actor` position/rotation, `Dimension::mBlockSource`, and weather. It has **no**
  `BlockSource::setBlock`/`removeBlock` signature and **no** actor spawn/remove signature.
- BedrockLua's public table explicitly marks `Block.setType`, `Block.setPermutation` and
  `Dimension.spawnEntity` as unavailable until BlockSource/Spawner signatures are verified.
- baritone-bedrock targets Windows 26.70 with different ABI offsets and a different
  signature/profile system; its vtable offsets cannot be applied to Android 1.26.71.

Therefore this build does not write arbitrary game memory and does not invent signatures.
The engine prepares and validates block and entity reconstruction data. The runtime applies
player pose/camera, time and weather natively; it reports
`entityReconstruction=unsupported` and `blockReconstruction=unsupported`. The `.rbr` file
still contains those events for the optional Script API fallback or a future verified
runtime adapter.

### Phase 4.3 validation status

- **Native host tests (verified here):** 167 checks pass covering parsing, event ordering,
  player/world interpolation, entity reconstruction data, block reconstruction data,
  playback lifecycle, corrupt recordings and malformed payloads.
- **Android build and JVM unit tests:** run in this phase; see final report.
- **Device validation: UNTESTED.** No physical Android device, adb or `libminecraftpe.so`
  exists in this environment. A diagnostic APK build type (`diagnostic`) is added with
  logcat tag `RabbitReplay`. The exact device procedure is in
  `docs/replay/PHASE_4_3_DEVICE_VALIDATION.md`.
- `statusText()` exposes `playbackEntityTracks`, `playbackBlockChanges`, `frameEntities`,
  `frameBlocks`, `entityReconstruction` and `blockReconstruction` for device diagnostics.

## JNI contract

`NativeReplayCore.initialize(version, force)`, `snapshot()`, `startRecording(path, headerJson)`,
`cancelArmedRecording()`, `stopAndFinalizeRecording()`, `preparePlayback(path)`,
`setPaused(bool)`, `seekToMs(ms)`, `setSpeed(x)`, `stopPlayback()`.

Recordings use the existing `ReplayFormat` `.rbr` layout. `ReplayStudioActivity` can list,
play, edit camera keyframes and inspect them; the in-game panel drives live native state.
