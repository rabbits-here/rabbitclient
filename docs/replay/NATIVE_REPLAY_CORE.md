# Native Rabbit ReplayCore (Phase 5)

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
| RBR1 playback reader | Streams player/world samples from native `.rbr` files. |
| JNI bridge | `org.levimc.launcher.core.replay.NativeReplayCore` exposes initialize, status, record, playback transport. |

### Version and hook gate

The copied signature rules come from QYCottage/BedrockTools v1.5.18 (MIT), which targets
Minecraft **1.26.71** ARM64. Rabbit enables the core only when:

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
- `ENTITY_STATE` at 4 Hz for up to 32 nearby actors within 32 blocks, plus
  `ENTITY_SPAWN` / `ENTITY_DESPAWN` markers. Actor identity is the runtime actor pointer
  fingerprint; the actor type is recorded as its categories mask because a safe type-name
  getter is not verified.
- `BLOCK_CHANGE` from the local GameMode hooks (break/place), with block name read through
  the resolved `BlockSourceGetBlock` signature. The place event records the clicked block
  position, not a full post-placement server snapshot.

No incoming or outgoing network packet payload is recorded: no verified generic packet
capture hook is available in this public hook set. No behavior pack, chat command or server
modification is used. Works on any multiplayer server because capture is client-side.

### Playback

1. Replay Studio creates a fresh local flat world under the selected profile's
   `minecraftWorlds` directory with `FlatWorldGenerator`, placing spawn at the first recorded
   player pose.
2. It stores the replay path in `NativeReplayBoot` and opens the world with the existing
   `minecraft://connect/?localWorld=<folder>` flow.
3. When `MinecraftActivity` resumes, `NativeReplayBoot` initializes native hooks and calls
   `preparePlayback`.
4. On each `ClientInstanceUpdate`, native playback steps recorded time by speed, interpolates
   the player pose and writes the resolved `StateVectorComponent` position and
   `ActorRotationComponent` rotation every frame. It also applies recorded time through the
   `Time` hook and weather levels through the resolved weather fields. Turn delta is zeroed
   during playback so input cannot fight the recording.
5. The in-game Mod Menu Replay panel provides real clickable Pause/Play, ±5 s / ±15 s seek,
   speed 0.25/0.5/1/2/4x and Stop controls. Leaving the replay world ends playback.

This is direct engine-state reconstruction in a separate copy world, not a teleport command
or `/scriptevent` playback.

### Phase 4.2 forensic validation status

- **Source audit (verified here):** all 13 Rust/C++ signature strings and their `-36` /
  `-32` adjustments match `QYCottage/BedrockTools` v1.5.18 `src/sdk/memory/Signatures.cpp`
  exactly. All field offsets match `include/bedrocktools/sdk/offsets/World.hpp` and
  `Render.hpp`. The hook ABIs match BedrockTools usages: `ClientInstanceUpdate` bool,
  `Time` int, `SetTime` void(void*, int), `LocalPlayerApplyTurnDelta` void(void*, Vec2*),
  `GameMode*` block functions, `BlockSourceGetBlock` void*(void*, const BlockPos&),
  `ActorFetchNearbyActorsSorted` returns a 24-byte hidden-buffer `NativeVector` of 16-byte
  `DistanceSortedActor` entries, freed with `operator delete` (`_ZdlPv`), exactly as in
  `NearbyActors.cpp`. Static assertions record the Vec3/Vec2/BlockPos/actor-vector sizes.
- **Hook safety:** every hook address must lie in an executable segment of
  `libminecraftpe.so`. The required `ClientInstanceUpdate` hook must return a handle and
  trampoline or hooks are not enabled. Optional hooks keep the raw entry point when
  installation fails. Failed or duplicate required signatures leave recording and playback
  `UNAVAILABLE`. Accepted hook handles are deleted through `GlossHookDelete` on forced
  reinitialization (`removeHooks`).
- **Device validation: UNTESTED.** This environment has no physical Android device, adb or
  `libminecraftpe.so`, so hook installation, runtime addresses, crashes, real recording and
  visible playback could not be executed. Logcat tag `RabbitReplay` records initialization,
  signature results, installed hook flags, recording start/finalize and playback start.
- Blocks and actors are recorded (block events are confirmed only when a before/after block
  name change is observed; nearby actors use the verified BedrockTools query), but this native
  build does not reconstruct them during playback. Those events stay in the `.rbr` file and
  remain usable by the optional Script API fallback. Player pose/camera follow, time (getter
  override plus optional `SetTime`) and weather are applied natively.
- Replay Studio refuses to launch while the native core reports a loaded world, and playback
  is prepared only when the activity was opened with the matching temporary-world
  `localWorld` URI and no world is loaded. This prevents playback from being injected into a
  server world.
- Full world copy, server-side entities not sent to the client, client-only particles and
  inventory/UI state are not reconstructed. Dimension switching is not applied; the temporary
  world is a flat overworld.
- Native header `playerName` / `worldName` are blank; recordings are named by file name.
- The Script API behavior pack is kept only as an optional fallback for other versions and
  for full block/entity teleport-based playback in a test world.

## JNI contract

`NativeReplayCore.initialize(version, force)`, `snapshot()`, `startRecording(path, headerJson)`,
`cancelArmedRecording()`, `stopAndFinalizeRecording()`, `preparePlayback(path)`,
`setPaused(bool)`, `seekToMs(ms)`, `setSpeed(x)`, `stopPlayback()`.

Recordings use the existing `ReplayFormat` `.rbr` layout. `ReplayStudioActivity` can list,
play, edit camera keyframes and inspect them; the in-game panel drives live native state.
