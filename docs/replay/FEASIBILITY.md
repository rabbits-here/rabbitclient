# Rabbit Replay — feasibility gate

> Phase 5 update: the native ReplayCore described here is now implemented in
> `app/src/main/cpp/replay` with MIT BedrockTools v1.5.18 signatures for Minecraft 1.26.71
> ARM64. See [NATIVE_REPLAY_CORE.md](NATIVE_REPLAY_CORE.md) for the hook set, temporary replay
> world flow and honest device-verification limits. The findings below remain the historical
> Phase 1 gate for the preloader-only state.

Checked on branch base `main` at `550eb2d` (then merged into `feat/rabbit-replay-core`).
Everything below comes from reading this checkout. No offsets, JNI names or packet IDs were guessed.

## 1. Minecraft startup and native loading pipeline

```
MainActivity.launchGame()
  -> MinecraftLauncher.launch(intent, version, callback)
       -> GamePackageManager / MinecraftRuntimePreparer prepare the version libraries
       -> MinecraftActivity (app/src/main/java/org/levimc/launcher/core/minecraft/MinecraftActivity.kt)
            -> runs the Bedrock runtime (minecraft/ module library + extracted game libs)
            -> ModManager.ensurePreloaderLoaded() loads libpreloader.so (CMake: app/src/main/cpp/preloader)
                 -> PreLoader.cpp JNI_OnLoad / nativeLoadMods -> ModManager::LoadModLibrary
                 -> Mods loaded through the Gloss hook library (preloader/lib/ARM64/libGlossHook.a)
                 -> native mods:
                      libgxcore.so          (prebuilt, app/src/main/jniLibs/arm64-v8a)
                      libinbuiltmods.so     (prebuilt, app/src/main/jniLibs/arm64-v8a)
                      plus external mods in the instance mods directory
```

`app/src/main/cpp/CMakeLists.txt` builds only `preloader`, `libHttpClient`, `worldtools` and
`discordrpc`. `libgxcore.so`, `libinbuiltmods.so`, `libPlayFabMultiplayer.so` and `libmaesdk.so`
are checked-in binaries with **no source in this repository**.

## 2. What the preloader source exposes

Source is in `app/src/main/cpp/preloader`.

- `src/pl/PreLoader.cpp`: exports `JNI_OnLoad`, mod loading and unload entry points. No game
  event, world or camera API.
- `src/pl/runtime/GameHooks.h`: `ConfigureGameHooks(rulesPath, minecraftVersion)`, `InitGameHooks()`,
  `IsPauseMenuOpen()`, `IsHudScreenOpen()`, `IsShowingMenu()`, `ShouldForceGlobalModMenu()`.
  The hooks are for pause/menu/HUD detection and mod-menu visibility.
- `src/pl/runtime/ExternalModBridgeJni.cpp`: the Java/JNI seam `ExternalModBridge`. It exports
  module count/info, enable/disable, config get/set, button metadata, button icon bytes, button
  events, HUD editor element list, HUD surface size, draw commands, registered fonts and
  registered images. None of these observe world, packet, entity or block data, and none control
  the game camera.
- `src/pl/runtime/InputBridge.*`, `InputJni.cpp`: key/pointer input forwarding for overlays.
- `src/pl/runtime/ModMenuBridge.*`: mod menu state bridge.
- `src/pl/memory/*`: Gloss hook helpers (signatures, patches, vtable hooks) used by preloader
  modules. Hook rules are data-driven, but the repository ships no rule for replay events.

A text search for `replay` in `app/src/main/cpp/preloader` returns no matches. A string search in
`libgxcore.so` and `libinbuiltmods.so` returns no replay symbols or strings.

## 3. Vanilla Bedrock modules in this repo

`minecraft/` is a runtime compatibility library (Java sources under `com.mojang.*`,
`com.microsoft.xbox.*`, etc.) plus `org/fmod`. It does not expose a world event bus, packet tap
or camera API that a launcher-side replay recorder could subscribe to.

`app/src/main/java/org/levimc/launcher/core/content/world/WorldSession.java` is an **offline**
world editor. It refuses to run while `MinecraftActivityState.isRunning()` and edits save data
on disk. It is not a live recorder and was left unchanged.

## 4. Version, ABI and lifecycle facts checked

- ABI: `arm64-v8a` only (`app/build.gradle` `abiFilters`).
- Minecraft versions: detected from the installed package or imported APK; content and the
  runtime library are version-aware (`GamePackageManager.requiredLibraries`, HTTP client and
  malloc redirect thresholds at `1.21.130` / `1.26.70.00`).
- Process lifecycle: Minecraft runs inside the launcher process through `MinecraftActivity`;
  `MinecraftActivityState` records whether it is running.
- Existing Mod Menu: `InbuiltModuleProvider` + `ExternalModuleProvider` + `UnifiedMod`;
  `ModMenuOverlay` / `ModMenuAdapter` render modules. The old "Bedrock Replay" informational row
  was removed in commit `f008dc7` ("drop the CurseForge and Bedrock extras"); the README still
  mentioned it. That stale row was replaced by a real tools entry, `Rabbit Replay`
  (`ModIds.RABBIT_REPLAY`), which opens Rabbit Replay Studio.

## 5. Route evaluation

### Route A — native Rabbit ReplayCore (blocked)

There is no verified, source-backed hook for:

1. world/session start, ready and clean exit;
2. player transforms and rotation;
3. entity spawn/despawn/state/movement;
4. block changes;
5. dimension/time/weather and other world state;
6. network/game events;
7. camera pose control and input capture.

`libgxcore.so` and `libinbuiltmods.so` are binaries without source. The preloader source only
offers UI/input/mod-menu hooks. Writing native hooks would require reverse-engineering game
binaries (fragile and against the no-memory-tampering / no-unknown-offsets rule) or upstream
source/permission. Therefore **no native JNI replay API was added** and no fake native functions
were created.

### Route B — Bedrock Script API add-on (possible companion, not implemented here)

A behavior pack using `@minecraft/server` / `@minecraft/server-ui` can record some in-world
events and replay them in a world. It cannot observe arbitrary client packets or control the
client's internal camera the way a native replay camera can. ReplayCraft
(https://github.com/darkblockgaming/ReplayCraft) is GPL-3.0; its source was not copied into this
Apache-2.0 repository. Users can install such add-ons through Rabbit Client's existing content
import / CurseForge flow. No add-on was bundled.

### Route C — foreign replay formats (import only)

Flarial's public docs (`https://github.com/flarialmc/replay-docs`) describe `.flrreplay`
behaviour (arm next world, record, finalize on clean exit, temporary replay world, play/pause,
seek, speed, replay camera). They do **not** publish the binary layout, an Android API or a
generic ReplayCore contract. `.flrreplay` is therefore imported and stored as an opaque file and
is **not** parsed or played. Rabbit uses its own documented `.rbr` format.

## 6. What was built instead (honest scope)

| Piece | State |
|---|---|
| `.rbr` versioned file format (header, events, checkpoints, index, CRC32, trailer) | Implemented and unit-tested |
| Atomic finalization (`.partial` → sync → validate → rename) and crash recovery | Implemented and unit-tested |
| Bounded recorder queue with monotonic timestamps and size limits | Implemented and unit-tested (needs an event source) |
| Deterministic playback transport (play/pause/stop/seek/step/speed, checkpoint restore + fast-forward) | Implemented and unit-tested against a sink interface |
| Replay library: SAF import, duplicate names, size limit, safe delete | Implemented and unit-tested |
| Camera path math (linear/smoothstep, shortest-angle yaw, FOV clamp) and keyframe editor with undo/redo | Implemented and unit-tested |
| Rabbit Replay Studio screen + Mod Menu tool entry | Implemented |
| Native recording/playback into Minecraft, camera injection | **Blocked** by missing verified hooks; runtime reports `UNAVAILABLE` |

## 7. What is needed to finish Route A

- Written permission and source (or a documented, versioned hook API) for `libgxcore.so` /
  `libinbuiltmods.so`, or an upstream Bedrock hook surface that exposes world lifecycle, event
  streams and camera control on ARM64 for supported versions.
- A clean-room hook test on a physical ARM64 device with a pinned Minecraft version.
- Then: implement `ReplayRuntime` on top of that hook, feed `ReplayRecorder`, and drive
  `ReplayPlayer` into an isolated temporary replay world (never the user's save).
