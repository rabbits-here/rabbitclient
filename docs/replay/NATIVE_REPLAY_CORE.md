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

### Honest limits (not device-verified)

- This environment has no ARM64 Minecraft device or `libminecraftpe.so`, so the hook
  addresses, offsets and final playback behavior have **not** been run on-device.
  The runtime records the exact signature match result in its status message.
- Blocks and actors are recorded, but this native build does not reconstruct them during
  playback. Those events stay in the `.rbr` file and remain usable by the optional Script
  API fallback. Only player pose/camera follow, time and weather are applied natively.
- Full world copy, server-side entities not sent to the client, client-only particles and
  inventory/UI state are not reconstructed.
- Native header `playerName` / `worldName` are blank; recordings are named by file name.
- The Script API behavior pack is kept only as an optional fallback for other versions and
  for full block/entity teleport-based playback in a test world.

## JNI contract

`NativeReplayCore.initialize(version, force)`, `snapshot()`, `startRecording(path, headerJson)`,
`cancelArmedRecording()`, `stopAndFinalizeRecording()`, `preparePlayback(path)`,
`setPaused(bool)`, `seekToMs(ms)`, `setSpeed(x)`, `stopPlayback()`.

Recordings use the existing `ReplayFormat` `.rbr` layout. `ReplayStudioActivity` can list,
play, edit camera keyframes and inspect them; the in-game panel drives live native state.
