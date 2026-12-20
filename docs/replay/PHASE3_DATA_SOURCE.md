# Rabbit Replay — Phase 3 real data source research

Date: 2026-12-20. Branch: `feat/rabbit-replay-core` (not merged into `main`).
Rules followed: no disassembly or reverse-engineering of proprietary binaries, no invented
hooks or JNI functions, no changes to `WorldSession`, no changes to existing Minecraft
integration, no GPL code copied, no secrets.

## 1. Summary

There are two possible routes for real replay data:

1. **Native ReplayCore** (inside the game process): still blocked. No verified hook or
   authorized interface exists for player, entity, block, camera or tick data. See Phase 2
   (`PHASE2_HOOKS.md`).
2. **Official Bedrock Script API add-on**: supported. An add-on can read player pose,
   rotations and velocity every tick, and can subscribe to block and entity events with tick
   timestamps. It cannot write files, capture client-only state, or snapshot the full world.

Phase 3 therefore delivers a **working add-on prototype** and a **real converter** from the
add-on trace into the existing `.rbr` format. The result is an honest **partial recording**:
playback and camera injection stay disabled, because the data is not complete enough to
rebuild a world.

Architecture (details in section 7):

```mermaid
flowchart LR
    A["Minecraft Bedrock 1.21.60+<br/>(Android ARM64 / any platform)"] --> B["Rabbit Replay Recorder<br/>behavior pack (Script API)"]
    B -->|"samples + events<br/>(tick timestamps)"| C["Trace text RBRTRACE1<br/>JSON lines"]
    C -->|"world dynamic properties<br/>(saved, max 400k chars)"| D["/scriptevent rbr:export<br/>RBR| chunks in chat"]
    C -->|"copy from chat<br/>or file"| E[".rbrtrace file"]
    D --> E
    E -->|"Rabbit Replay Studio<br/>Import replay"| F["AddonTraceImporter (Kotlin)<br/>validates + maps events"]
    F --> G["ReplayFormat.Writer"]
    G --> H["Library .rbr recording<br/>(header says: partial data)"]
    H --> I["Replay Studio:<br/>library + camera path editor"]
    H -.->|"no sink yet"| J["ReplayPlayer<br/>(playback disabled)"]
    K["Native preloader hooks<br/>menu/HUD only"] --> L["ReplayRuntime<br/>UNAVAILABLE"]
    J --> L
```

## 2. Official Minecraft Bedrock Script API: capabilities and limits

Sources checked (December 2026):

- Microsoft Learn, `@minecraft/server` stable API reference: `WorldAfterEvents`,
  `Entity`, `Player`, `Camera`, `System`, `Script Module Versioning`, `Performance in
  Scripting`, custom commands.
- Minecraft Bedrock 1.21.90 changelog: `@minecraft/server` 2.0.0 released stable.
- Bedrock Wiki: script watchdog, dynamic properties, pack storage paths.
- `@minecraft/server` npm package: latest stable `2.12.0` (beta `2.14.0-beta.1.27.0-preview.22`).

Module-to-game version mapping (official table): `1.11.0` = 1.21.0, `1.16.0` = 1.21.50,
`1.17.0` = 1.21.60. `2.0.0` = 1.21.90.

### What an add-on can read

| Data | API | Notes |
|---|---|---|
| Player position | `player.location` | Current position, sampled when called. |
| Player rotation | `player.getRotation()` | Vector2: `x` = pitch, `y` = yaw, degrees. |
| Head position | `player.getHeadLocation()` | Current head position. |
| Velocity | `player.getVelocity()` | Current velocity vector. |
| Dimension | `player.dimension.id` | `minecraft:overworld`, `minecraft:nether`, `minecraft:the_end`. |
| Held slot | `player.selectedSlotIndex` | Slot index only, not full inventory state. |
| World time | `world.getTimeOfDay()` | Time of day in ticks. |
| Nearby entities | `dimension.getEntities(options)` | Loaded entities only, with type, id, location. |
| Tick counter | `system.currentTick` | Monotonic game tick. |
| Game tick loop | `system.runInterval(cb, ticks)` | 20 ticks per second; `1` = every tick. |

### Script events usable for recording

| Event | Signal | What it gives |
|---|---|---|
| Block broken by player | `world.afterEvents.playerBreakBlock` | player, block, broken block permutation |
| Block placed by player | `world.afterEvents.playerPlaceBlock` | player, block, hand slot (hand slot is pre-release) |
| Entity spawn | `world.afterEvents.entitySpawn` | entity (type, id, location, dimension) |
| Entity remove | `world.afterEvents.entityRemove` | removed entity id and type |
| Entity hurt | `world.afterEvents.entityHurt` | hurt entity, damage, damage source cause |
| Player leave | `world.afterEvents.playerLeave` | player name and id |
| Player spawn | `world.afterEvents.playerSpawn` | player, initial spawn flag |
| Script command | `system.afterEvents.scriptEventReceive` | `/scriptevent` id, message, source |

All are stable-track events. `/scriptevent` requires cheats. No experiment toggle is needed.

### Hard limits found

| Limit | Evidence | Effect on replay |
|---|---|---|
| No file system access | Script API has no file write API for behavior packs. `@minecraft/server-net` and `@minecraft/server-admin` are dedicated-server only. | Data leaves the game only through chat (`world.sendMessage`), dynamic properties in the world save, or scoreboard. |
| Dynamic property string limit | 32,767 characters per string property (Bedrock Wiki). | Trace is split into 28,000-character chunks (`rbr:c0..cN`). The prototype caps saved traces at 400,000 characters. |
| Script watchdog | Single-tick hang 3,000 ms, spike 100 ms, slow 2 ms average, memory 250 MB defaults (Bedrock Wiki). | Recorder does light work per tick and caps events at 6,000. A heavy loop can stop scripts. |
| Tick-sampled only | Everything runs inside game ticks (20 Hz). | Positions are samples every N ticks, not every rendered frame. |
| No full world snapshot | No API gives all blocks in a radius quickly; `getBlock` is per block. | No world bootstrap checkpoint; `.rbr` has 0 checkpoints from add-on import. |
| Non-player block changes | Only `playerBreakBlock` / `playerPlaceBlock` exist. Explosions, pistons, mobs, commands and block ticks are not exposed. | Block tracking is incomplete even for the recording player's view. |
| Client-only state absent | No FOV, camera preset, particles, sounds, UI, first-person hand, key/pointer input. | No camera FOV accuracy, no client effects. |
| No Minecraft version string | Script API has no "game version" getter. | Header `minecraftVersion` is empty; importer stores "unknown (Bedrock Script API)". |
| No world name | Script API does not expose the save name. | Header `world` is empty; library uses the file name. |
| Multiplayer scope | `playerLeave`, `playerSpawn` are available, but the prototype records one player. | Other players are not recorded. |

### Camera control: partial, not a replay camera

- `player.camera.setCamera("minecraft:free", { location, rotation })`,
  `player.camera.playAnimation(...)` and `player.inputPermissions` exist on the stable track.
- These change the **player's client camera** with a preset, and can disable movement/camera
  input. They do **not** read the current FOV or camera preset, so a recorded trace cannot
  reproduce the original camera exactly.
- A full replay would still need a separate replay world (blocks and entities rebuilt from
  the trace) and input capture. That is out of scope for this phase; playback stays disabled.

## 3. What an add-on can record (implemented)

`tools/replay-addon/rabbit_replay_bp` (`@minecraft/server` 1.17.0, Minecraft 1.21.60+):

| Recorded item | Rate / trigger | Trace kind |
|---|---|---|
| Player position, yaw, pitch, dimension | Every 2 ticks (10 Hz), and at start | `player` |
| Velocity | With each player sample | `player` (`vx`, `vy`, `vz`) |
| Selected hotbar slot | With each player sample | `player` (`slot`) |
| Block broken by the recording player | Event | `break` |
| Block placed by the recording player | Event | `place` |
| Entity spawn within 64 blocks | Event | `entity_spawn` |
| Entity remove within 64 blocks | Event | `entity_remove` |
| Entity hurt within 64 blocks | Event | `entity_hurt` |
| World time of day | Every 20 ticks | `world` |
| Recorder markers (start/stop/limit) | Start, stop, limit | `note` |

Not recorded: full inventory, health, weather, entities farther than 64 blocks, other
players, non-player block changes, block states, particles, sounds, UI, FOV, camera preset,
client packets, key/pointer input.

## 4. Import into the existing `.rbr` format (implemented)

`AddonTraceImporter` (Kotlin, `org.levimc.launcher.core.replay`) converts trace text to
`.rbr` through the existing `ReplayFormat.Writer`. Timestamps are `tick * 1_000_000 /
tickRate` microseconds (20 ticks/s default); out-of-order or negative ticks are clamped so
the file stays valid. The original trace is not modified.

| Trace kind | `.rbr` event type | Payload |
|---|---|---|
| `player` | `PLAYER_STATE` | `x`, `y`, `z`, `yaw`, `pitch`, `dim`, `vx`, `vy`, `vz`, `slot` |
| `break` / `place` | `BLOCK_CHANGE` | `block`, `x`, `y`, `z`, `dim`, `player`, `action` |
| `entity_spawn` | `ENTITY_SPAWN` | `id`, `type`, `x`, `y`, `z`, `dim` |
| `entity_remove` | `ENTITY_DESPAWN` | `id`, `type`, `dim` |
| `entity_hurt` | `ENTITY_STATE` | `id`, `type`, `damage`, `cause`, `dim` |
| `world` | `WORLD_STATE` | `timeOfDay`, `dim` |
| `note` | `RECORDER_NOTE` | `note` |

Header fields: `app` = Rabbit Client, `playerName`, `dimension`, `recordedAtEpochMs`,
`minecraftVersion` (or "unknown (Bedrock Script API)"), and `notes` that state the data is
partial (sampled pose and script events only; no camera control, no world snapshot, no full
tick-accurate state). No checkpoints are written, because no world snapshot exists.

Import paths:

1. Raw trace file `name.rbrtrace` chosen in **Rabbit Replay Studio → Import replay**.
2. Copied chat export text (lines containing `RBR|` up to `RBR|END`), saved with `.rbrtrace`.

The importer is a real, unit-tested conversion. It does not claim full replay support: the
imported `.rbr` is a library and camera-editor item, and playback stays disabled
(`ReplayRuntime` remains `UNAVAILABLE`).

## 5. Native integration options with the existing preloader

Checked again for Phase 3:

- `app/src/main/cpp/preloader` is the upstream submodule `LiteLDev/preloader-android`
  (commit `cc08b40`). Its public headers (`include/pl`) and source expose lifecycle, config,
  input, logging, mod paths, 2D mod menu/HUD bridge and memory helpers. No world, player,
  entity, block, camera or tick API.
- Signature rules (`resources/preloader/preloader_signature_rules_source.json`, upstream
  revision 7) contain only pause menu, HUD screen, and `isShowingMenu` signatures. No rules
  for game state.
- A new signature hook for world data would have to target proprietary
  `libminecraftpe.so` functions whose signatures are not documented or authorized. That is
  reverse-engineering and is not allowed by the task rules. No such hook was written.

## 6. `libgxcore.so` and `libinbuiltmods.so`

- `libgxcore.so`: closed prebuilt, no source. Upstream `e2e/README.md` states it is a closed
  prebuilt. `NativeBridgeHelper.kt` only calls `nativeLoadMinecraftRuntime` and preferences.
- `libinbuiltmods.so`: prebuilt, no source in this repository. Its Java wrappers expose FPS,
  gyro, hotbar slot, auto-sprint, zoom, snap-look, input bridging and item counts.
  `HotbarSlotMod.java` says to rebuild it together with launcher changes.
- Neither binary was disassembled, scanned or patched. Neither authors' repositories provide
  source or a documented replay interface. No replay hook was added to them.

## 7. Native vs add-on on Android ARM64

| Point | Native ReplayCore | Bedrock Script API add-on |
|---|---|---|
| Works on Android ARM64 today | No verified hook | Yes, standard behavior pack |
| Needs reverse-engineering | Yes | No, official stable API |
| Player position / rotation | Would be frame or tick exact | Sampled every 2 ticks (configurable to 1) |
| Entity state | Full if hooked | Loaded entities within 64 blocks, events only |
| Block changes | Full if hooked | Player break/place only |
| Camera / FOV / input | Possible if hooked | Preset camera only; no FOV read; input can be disabled only |
| World snapshot / replay world | Possible if hooked | Not practical (no bulk block read/snapshot) |
| Data export | Direct file write | Chat export or world dynamic properties |
| Performance | Native speed | Bounded by watchdog and per-tick JS cost |
| Version fragility | Depends on game binary layout | Depends on script module version (stable track) |
| Status | Blocked | Prototype working; partial data only |

Conclusion: the add-on route is the only supported real data source now. It is good for
recording movement, views, player edits and nearby entity events. It is not enough for a
pixel-perfect replay or for playback that rebuilds the world.

## 8. Prototype files

| File | Purpose |
|---|---|
| `tools/replay-addon/rabbit_replay_bp/manifest.json` | Behavior pack manifest (UUIDs, module, `@minecraft/server` 1.17.0, min engine 1.21.60) |
| `tools/replay-addon/rabbit_replay_bp/scripts/trace.js` | `RBRTRACE1` format: create, add, serialize, chat chunks, join, parse |
| `tools/replay-addon/rabbit_replay_bp/scripts/main.js` | Script API listeners, sampling loops, commands, dynamic property storage |
| `tools/replay-addon/test_trace.mjs` | Node test of `trace.js` |
| `tools/replay-addon/sample_trace.rbrtrace` | Small sample trace for import tests and manual checks |
| `tools/replay-addon/README.md` | Install, commands, limits |
| `app/src/main/java/org/levimc/launcher/core/replay/AddonTraceImporter.kt` | Trace → `.rbr` converter |
| `app/src/main/java/org/levimc/launcher/core/replay/ReplayCatalog.kt` | `.rbrtrace` import wiring in Studio |
| `app/src/test/java/org/levimc/launcher/core/replay/AddonTraceImporterTest.kt` | Converter unit tests |

Recording commands: `/scriptevent rbr:start`, `stop`, `status`, `export`, `clear`, `help`.
Trace is saved in world dynamic properties on stop (`rbr:count`, `rbr:c0..`), up to 400,000
characters. `/scriptevent rbr:export` prints `RBR|` chunks (200 chars each) to chat, ending
with `RBR|END`. Copy those lines to a `.rbrtrace` file and import it in Rabbit Replay Studio.

## 9. Supported versions and features

| Item | Supported |
|---|---|
| Minecraft Bedrock | **1.21.60 or newer** (`@minecraft/server` 1.17.0 stable, `min_engine_version` 1.21.60) |
| APIs newer than 1.21.60 | `playerPlaceBlock`, `entityRemove` are guarded and skipped if absent; everything else is older stable API |
| Platforms | Any Bedrock platform with behavior packs; Android ARM64 included |
| Experiments | None needed (stable track only) |
| Verified on a real Minecraft device | **No.** This environment has no ARM64 device with Minecraft. Verified by Node tests (add-on trace logic), JVM unit tests (converter and `.rbr` format), and a Gradle debug build. |

Honest claim: **partial event recording and `.rbr` import work in code and tests**. There is
no full replay claim. No camera injection, no playback, no world reconstruction.

## 10. Missing API list

For complete recording and playback via add-ons:

1. File write / export API for behavior packs (streaming to a file or shared folder).
2. A way to read the Minecraft version and world name from script.
3. Full world snapshot or bulk block read/write (for `.rbr` checkpoints and replay worlds).
4. Block change events for non-player causes (explosions, pistons, mobs, commands, block
   ticks, block states).
5. Full inventory, health, abilities, effects and weather state.
6. Read access to the current camera state: FOV, active camera preset, third-person mode.
7. Input capture: raw key/pointer/touch and look input for camera control.
8. Client-only effects: particles, sounds, animations, UI.
9. All entities in range and all players, not only loaded entities near one player.
10. A server-only replay option (`@minecraft/server-net` / `server-admin` exist only on
    dedicated servers, not on Android client worlds).
11. Larger persistent storage for long traces without chat copy.

For native integration:

12. Source or a documented, versioned interface for `libgxcore.so` and `libinbuiltmods.so`.
13. Authorized game hook surface for player, entity, block, camera and tick data on ARM64,
    with permitted signatures for supported Minecraft versions.
14. A physical ARM64 device with a pinned Minecraft version for hook and device tests.

## 11. Build and test results

- Node: `node --check` on `trace.js` and `main.js` passed; `node tools/replay-addon/test_trace.mjs`
  passed (trace round trip, `RBR|` / `RBR+|` chat chunks, limits). Manifest JSON parses.
- Gradle: `./gradlew testDebugUnitTest assembleDebug --no-daemon -x uploadCrashlyticsMappingFileDebug`
  — **BUILD SUCCESSFUL** (149 tasks, 7m 41s).
- Unit tests: **308 tests, 0 failures, 0 errors, 0 skipped**. New file
  `AddonTraceImporterTest`: 8 tests (event mapping, chat join, tick clamping, warnings, bad
  input reject, duplicate/unsafe names, tick rate). `ReplayRuntimeTest` still checks that
  native recording, playback and camera control stay off.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (31,688,504 bytes).
- Not run: any real Minecraft device or emulator test (no ARM64 device with Minecraft here).
  The add-on scripts were not executed inside Minecraft in this environment. Items in
  `DEVICE_TEST_CHECKLIST.md`, section C, cover that device test.
