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
| Entity remove within 64 blocks (tracked ids) | Event | `entity_remove` (`EntityRemoveAfterEvent` has no location in 1.17.0; nearby entity ids come from spawn/hurt events and `Dimension.getEntities` snapshots at start and every 20 ticks) |
| Entity hurt within 64 blocks | Event | `entity_hurt` |
| World time of day | Every 20 ticks | `world` |
| Recorder markers (start/stop/limit) | Start (`recording_started`), stop (`recording_stopped`), limit (`event_limit_reached`) | `note` |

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
| `tools/replay-addon/test_main.mjs` | Node runtime test of the real `main.js` (lifecycle and edge cases) |
| `tools/replay-addon/test/mock_minecraft_server.mjs` | Mock `@minecraft/server` 1.17.0 (official event and API shapes) used by `test_main.mjs` |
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
| Verified on a real Minecraft device | **No.** This environment has no ARM64 device with Minecraft. Verified by Node tests (trace logic and `main.js` against a mock `@minecraft/server` 1.17.0), JVM unit tests (converter and `.rbr` format), and a Gradle debug build. |

Honest claim: **partial event recording and `.rbr` import work in code and tests**. The Node
runtime test harness runs the real `main.js` against a mock Script API, but it is not
Minecraft. There is no full replay claim. No camera injection, no playback, no world
reconstruction.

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

## 11. Phase 3.1: full script runtime testing

Before this phase, `test_trace.mjs` tested only `trace.js`, and `node --check main.js` checked
only syntax. The Script API glue in `main.js` (listeners, timers, storage, commands) had
never run.

### Harness

- `tools/replay-addon/test_main.mjs` registers a Node ESM loader hook
  (`module.registerHooks`, Node 22.15+) that maps `@minecraft/server` to
  `tools/replay-addon/test/mock_minecraft_server.mjs`. It then imports the **real**
  `rabbit_replay_bp/scripts/main.js` with a fresh module query per scenario, so module state
  (`trace`, `active`, interval handles) is new each time. No recorder logic is copied into
  the tests.
- The mock follows the official `@minecraft/server@1.17.0` `index.d.ts` shapes (fetched from
  npm during development): `playerBreakBlock`, `playerPlaceBlock`, `entitySpawn`,
  `entityRemove` (`removedEntityId`, `typeId` only, no location), `entityHurt`,
  `playerLeave` (`playerId`, `playerName`), `scriptEventReceive`, `system.currentTick`,
  `system.runInterval` / `clearRun`, `world.getAllPlayers`, `getDynamicProperty` /
  `setDynamicProperty` (32,767-char string limit enforced), `sendMessage`, `getTimeOfDay`.
- The mock has a fake tick clock: `advance(n)` fires scheduled intervals at their due ticks,
  so the 2-tick player sampler and 20-tick world sampler run as scheduled. It also supports
  failure injection: missing signal, `subscribe` throwing, removed `getTimeOfDay`,
  `getAllPlayers` throwing, `getVelocity` / `getRotation` throwing, and dynamic property
  write failure.

### Scenarios covered (17 tests)

1. Full lifecycle: load, `/scriptevent rbr:start`, movement/rotation/velocity/slot samples,
   world time sample, block break and place, near entity spawn/hurt/remove, far and
   player-entity and other-player filtering, stop, save in dynamic properties, export as
   `RBR|` / `RBR+|` chat lines, reconstruct with `joinExportLines` + `parseTraceText`,
   fresh-module restore from dynamic properties, status, export after reload, clear.
2. Start while already recording (no extra intervals).
3. Stop while idle (also `playerLeave` while idle).
4. Start with no players in the world.
5. Owner leaves during recording (saves and stops); other player leaves (does not stop).
6. Event limit reached (auto stop, limit note, chat notice, too-large save notice,
   in-memory export still works, later events ignored).
7. Dynamic property save failure (reported, no crash, stop still completes).
8. Corrupted saved trace: bad JSON, absurd `rbr:count` (999999999), missing chunk,
   non-numeric count, valid header with bad event line; safe load, clear and next save.
9. Missing or throwing signals and failing APIs (`playerPlaceBlock`, `entitySpawn`,
   `entityHurt`, `entityRemove`, `playerLeave`, `getTimeOfDay`, `getAllPlayers`,
   `getVelocity`, `getRotation`).
10. Multiple players in one world (only the owner is sampled; other player's block events
    and entities near the other player are ignored).
11. Stop cancels every interval (`clearRun` for both handles, no callbacks after stop) and a
    second recording starts with new interval handles.
12. Clear while recording (stops without saving and removes old saved trace).
13. Malformed events and unrelated `/scriptevent` ids are ignored.
14. Multi-chunk persistence (320 break events > 28,000 chars): chunks stay within limits,
    and a later short save removes stale chunks.
15. Entity removal tracking: entities near at start (via `Dimension.getEntities`), near
    spawn, near hurt and near spawn-then-remove are tracked; far entities, entities that
    move out of range before the next 20-tick scan, and a duplicate removal are ignored.
    No position is guessed for `EntityRemoveAfterEvent`.
16. Failed `getEntities` scan: start and world scans fail safely; spawn/hurt events still
    track nearby entities; pre-existing entities are not tracked; recording still works.
17. Export chunk counting: reported `RBR|` and `RBR+|` counts match the sent chunks;
    `RBR|END` is not counted; joined chunks equal the saved trace.

### Bugs found and fixes

| Bug found by the harness / review | Fix |
|---|---|
| Docs said the trace has a start marker, but `main.js` never wrote one (only stop/limit notes) | `startRecording` now adds `recording_started` note at `t=0` |
| Export chat message told users to copy lines starting with `RBR|`, which skips `RBR+|` continuation lines | Message now says `RBR|` or `RBR+|` |
| A corrupted or huge `rbr:count` dynamic property could make `clearPersisted` or `persistTrace` loop billions of times and hang the script | New `persistedCount()` validates and clamps to 15 chunks (`ceil(400000 / 28000)`); `clearPersisted` clears all 15 possible chunk slots |
| A corrupted saved trace was reported as "No trace to export" | Export now reports "Saved trace is corrupted..." and points to `/scriptevent rbr:clear` |
| An empty/malformed `entityRemove` event recorded an empty event | Ignore events with neither `removedEntityId` nor `typeId` |
| `EntityRemoveAfterEvent` in official 1.17.0 has no location, so the "within 64 blocks" claim for removals was false | Phase 3.2: recorder now tracks nearby entity ids (spawn/hurt events, `Dimension.getEntities` at start and every 20 ticks) and skips untracked or out-of-range removals; optional `entityLocation` guard kept for a future API |
| Entity remove handler still recorded removals of all loaded entities, not just nearby ones | Fixed in Phase 3.2 with the tracked nearby id set; the id is deleted after the removal and when an entity leaves the radius |
| Export summary used `lines.length - 1`, which did not name or check the `RBR|` and `RBR+|` chunk counts | Phase 3.2 audit: summary counts each sent line by prefix (`RBR|` start lines, `RBR+|` continuation lines), excludes `RBR|END`, and tests assert both counts against the actual sent chunks |

## 12. Build and test results

Results after Phase 3.1 and the Phase 3.2 follow-up fixes:

- Node syntax: `node --check tools/replay-addon/rabbit_replay_bp/scripts/main.js` and
  `trace.js` passed.
- Node trace tests: `node tools/replay-addon/test_trace.mjs` passed
  (`4 events, 6 chat chunks`).
- Node runtime tests: `node tools/replay-addon/test_main.mjs` passed — **17 tests, 0 failed**
  (tested on Node 24.22.1).
- Gradle: `./gradlew testDebugUnitTest assembleDebug --no-daemon -x uploadCrashlyticsMappingFileDebug`
  — **BUILD SUCCESSFUL** (149 tasks, 9m 54s).
- Unit tests: **308 tests, 0 failures, 0 errors, 0 skipped** (`AddonTraceImporterTest`: 8
  tests; `ReplayRuntimeTest` still checks that native recording, playback and camera control
  stay off).
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (31,688,504 bytes).
- No changes to `WorldSession`, game launch, Flarial/Rabbit integration, Java/Kotlin app code,
  Gradle files or resources in Phase 3.1/3.2.
- Not run: any real Minecraft device or emulator test (no ARM64 device with Minecraft here).
  The Node mock harness is **not** a substitute for running the behavior pack inside
  Minecraft, and it does not prove in-game behavior. Items in `DEVICE_TEST_CHECKLIST.md`,
  section C, cover that device test.

## 13. Phase 3.2: entity-remove tracking and export count audit

Commits on `feat/rabbit-replay-core` (not merged into `main`):

- `bd6959b`: Phase 3.1 runtime tests, mock Script API, bug fixes and docs.
- Phase 3.2 (commit after `bd6959b`, branch head at this report): nearby entity id tracking
  for removals, exact chat chunk count reporting, extra Node tests and docs.

Changes:

- **Entity remove filtering without fake positions.** `main.js` now keeps a map of nearby
  entity ids to type ids. It fills the map from `entitySpawn` and `entityHurt` events within
  64 blocks, and from `Dimension.getEntities({ location, maxDistance: 64, excludeTypes:
  ["minecraft:player"] })` at recording start and in the 20-tick world sample. An
  `entityRemove` event is recorded only if `removedEntityId` is in that map and the player is
  still the owner; the id is removed after the removal and when the entity leaves the radius.
  Untracked and out-of-range removals are skipped. No position is invented for
  `EntityRemoveAfterEvent`, which has only `removedEntityId` and `typeId` in 1.17.0. The map
  is cleared on start, stop and clear. If `getEntities` fails or is missing, event tracking
  still works.
- **Export chunk count audit.** The old summary used `lines.length - 1` without naming or
  checking chunk prefixes. The new summary counts each sent chat line by prefix: `RBR|`
  start lines, `RBR+|` continuation lines, and the `RBR|END` marker is excluded from the
  chunk total. The message shows the chunk total and both prefix counts. `chatLines` behavior
  was audited: each trace source line starts with `RBR|`, extra 200-character pieces use
  `RBR+|`, and `joinExportLines` rebuilds the exact original text.
- **Tests added (Phase 3.2):** 3 new runtime tests in `test_main.mjs` (17 total): nearby
  removal tracking with start scan, spawn/hurt tracking, out-of-range pruning, duplicate
  removal, and far/untracked filtering; failed `getEntities` fallback; exact export chunk
  counts. `test_trace.mjs` now also checks a 200-character boundary, `RBR|` vs `RBR+|`
  placement on multi-line text, and the exact chunk count without `RBR|END`.
- **Mock updates:** `test/mock_minecraft_server.mjs` now has dimension `getEntities` with
  `EntityQueryOptions` filtering, entity state that follows spawn/remove events, entity
  setup helpers, and `getEntities` failure injection.

Remaining real-device limits (unchanged): native ReplayCore is still blocked; no native
recording, playback or camera injection exists; the add-on is still a partial recorder
(sampled pose, player block edits, nearby entity events, world time only, no world snapshot,
no FOV, no client-only state); and the behavior pack has **not** been run inside Minecraft.

## 14. Phase 3.3: Mod Menu integration, status panel, install/import, paged export, compatibility

Date: 2026-12-21. Branch: `feat/rabbit-replay-core` (not merged into `main`).

### 14.1 Preloader submodule change (investigated, kept)

- `git -C app/src/main/cpp/preloader status --short` shows three modified files:
  `src/pl/runtime/GameHooks.cpp`, `src/pl/runtime/GameHooks.h` and
  `src/pl/runtime/InputJni.cpp` (+18 lines). They add `AreGameHooksInstalled()` and the JNI
  method `nativeAreGameHooksInstalled`, which `PreloaderInput.java` already calls.
- The submodule diff is byte-identical to
  `docs/replay/patches/preloader-hook-state.patch` (sha256
  `da37a07c0365eab9454d73931cd28c76f57d836de72469e65e7019d19d739103` for both).
- The change was **kept, not discarded**. CMake builds the submodule working tree into
  `libpreloader.so`, so the debug APK includes the hook-state query. The submodule pointer
  itself is not committed because this branch has no push access to
  `LiteLDev/preloader-android`; the patch in `docs/replay/patches/` remains the shipped
  record. No other preloader files were touched.

### 14.2 Rabbit Client Mod Menu and Flarial-style UI integration

- New **Replay** sidebar section in `overlay_mod_menu.xml`, `ModMenuOverlay.java` and
  `ReplayMenuPanel.java`. It uses the existing Flarial-style `ModMenuTheme` cards, palette,
  radii, text scale and compact sidebar behavior.
- Existing sections (Modules, HUD Editor, Customize) and the old Tools → Rabbit Replay module
  were preserved. The new section is added to section restore, navigation highlighting,
  compact mode and geometry handling.
- The section shows the recorder status panel and two real actions: **Open Rabbit Replay
  Studio** and **Install or export behavior pack**.

### 14.3 In-game Replay status panel (honest state only)

- `ReplayRecorderStatus` and `ReplayRecorderStatusStore` hold the last real imported trace
  metadata (file name, event count, duration, end note and active-at-end flag) and the last
  behavior-pack export path. Values are stored only after a real import or export.
- The panel in Replay Studio and the Mod Menu Replay section shows:
  - Script API recorder: `Bedrock Script API add-on (@minecraft/server 1.17.0)` and the saved
    pack file name when one was exported.
  - Active recording: `Unknown (no live link)`. The stable Script API has no channel to send
    live state to the launcher; the panel also shows whether the last imported trace was still
    recording or ended cleanly, and in both cases playback stays disabled.
  - Recorded event count and current recording duration: from the last imported trace only,
    or “No imported trace” / “—” when nothing was imported.
  - Partial-data warning: always visible in both places.
- No fake live counters, no simulated recording state, no fake buttons.

### 14.4 Behavior-pack install/export and import workflow

- The behavior pack is bundled in `app/src/main/assets/replay/rabbit_replay_bp/` with the
  exact same files as `tools/replay-addon/rabbit_replay_bp/`.
- `ReplayAddonInstaller` writes `RabbitReplayRecorder.mcpack` (zip with `manifest.json`,
  `scripts/main.js`, `scripts/trace.js`) to the app external files folder `replay-addon/`. It
  tries to copy the unpacked pack into the known Minecraft `development_behavior_packs`
  folders when they exist and are writable. On failure it returns the `.mcpack` and Studio
  opens the Android share chooser for it.
- Studio adds **Install or export behavior pack**, **Paste chat export** (multi-line dialog
  -> `ReplayCatalog.importTraceText` -> `.rbr`) and **Add-on install and export help**. The
  existing file picker also accepts `text/plain` and `text/*` files.
- `AddonTraceImporter` maps the new `weather` trace kind to `WORLD_STATE` and reports
  `activeAtEnd` and `lastNote` in its result.

### 14.5 Reliable trace export/import

- `/scriptevent rbr:export` still prints all chunks and the exact summary.
- New `/scriptevent rbr:export <start> [end]` prints a 1-based chunk range. Invalid ranges
  send a usage message and no trace lines. A range that does not reach the last chunk omits
  `RBR|END` and tells the next range; the final range includes `RBR|END`. Joined pages
  rebuild the exact saved trace (tested).
- `/scriptevent rbr:help` shows the range syntax. Import works from a `.rbrtrace` file or from
  pasted `RBR|` / `RBR+|` chat lines.

### 14.6 Bedrock version compatibility

- `ReplayCompatibility` checks the selected Minecraft version against minimum **1.21.60**
  (`@minecraft/server` **1.17.0** stable track, official module version table). It uses the
  existing `MinecraftVersion.isAtLeast` parser.
- Supported reports `Supported: <version> (@minecraft/server 1.17.0)`; older versions report
  `Not supported`; empty, missing, `unknown`, `null` and `Unknown version` report unknown
  (not supported). Studio and the Mod Menu Replay section both show the result.
- The add-on manifest keeps `min_engine_version: [1, 21, 60]` and dependency `1.17.0`.

### 14.7 Documented permitted APIs investigated (official `@minecraft/server` 1.17.0)

Checked the published `@minecraft/server@1.17.0` `index.d.ts` (same stable module the pack
uses) and Microsoft Learn:

- **Added to the recorder:** `world.afterEvents.weatherChange` -> `weather` event (`weather`,
  `previous`, `dim`; owner dimension only). `world.getDay()` -> `day` field in the 20-tick
  world sample when the function exists. Both are guarded and covered by Node tests.
- **Verified present in 1.17.0, documented, not recorded:** `Player.camera`
  (`setCamera`/`clear`/`fade` are write-only presets; no FOV or preset read),
  `Player.inputPermissions`, `Player.inputInfo`, `Player.getHeadLocation()`,
  `Player.isGliding`, `Player.isJumping`, `Entity.isSneaking`, `Entity.isSprinting`,
  `Entity.isSwimming`, `Entity.isFalling`, `Entity.isOnGround`, `EffectAddAfterEvent`,
  `ItemUseAfterEvent`, `PlayerSpawnAfterEvent`, `WeatherChangeBeforeEvent`,
  `Dimension.setWeather`, `Dimension.getBlock`, `Dimension.containsBlock`.
- **Verified absent in 1.17.0:** `Dimension.getWeather()` (only `setWeather` exists, so the
  recorder cannot read the weather at recording start), any script file-write API, a
  Minecraft version string getter and a world name getter.
- No proprietary binary was inspected or modified. No reverse-engineering. Native playback,
  camera injection and unsupported controls stay disabled; partial add-on data is still not
  enough to rebuild a world.

### 14.8 Phase 3.3 tests and build results

- Node syntax: `node --check tools/replay-addon/rabbit_replay_bp/scripts/main.js` and
  `trace.js` passed.
- Node trace tests: `node tools/replay-addon/test_trace.mjs` passed
  (`4 events, 6 chat chunks`).
- Node runtime tests: `node tools/replay-addon/test_main.mjs` passed — **19 tests, 0 failed**
  (17 from Phase 3.2 plus paged export and weather/world-day tests; Node 24.22.1).
- Gradle: `./gradlew testDebugUnitTest assembleDebug --no-daemon -x uploadCrashlyticsMappingFileDebug`
  — **BUILD SUCCESSFUL** (149 tasks, 4m 31s).
- Unit tests: **314 tests, 0 failures, 0 errors, 0 skipped** (43 result files; +5
  `ReplayCompatibilityTest`, +1 `AddonTraceImporterTest`).
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (31,739,091 bytes).
- Remaining real-device limits: no Minecraft device or emulator test was run here. The Node
  mock runs the real `main.js`, not Minecraft. Section A and C of
  `DEVICE_TEST_CHECKLIST.md` cover the Studio UI, Mod Menu section, pack install/export,
  paged export, weather event and status panel on a real device. Native playback and camera
  injection remain blocked. The preloader submodule stays locally modified as described in
  14.1.
- Phase 3.3 commit is the commit after `89587cc` on `feat/rabbit-replay-core` (not merged
  into `main`).

## 15. Phase 3.4: device validation and integration audit

Phase 3.4 starts from commit `c651139dd0337a283181b8b4c452244122db1db1` on
`feat/rabbit-replay-core`. It audits the Phase 3.3 integration and adds tests for the bugs
found. **No Android device or Minecraft runtime test was performed for Phase 3.4.** The
automated checks run on the JVM and Node only; every on-device result is still unverified.

### 15.1 Integration bugs found and fixed

1. **Paged export had no chunk numbers.** A copied page set could lose a middle page and still
   join into a cut trace, duplicate pages duplicated data, and pasted pages out of order
   corrupted the join. Numbered chat chunks now use `RBR|<seq>/<total>|<text>` and
   `RBR+|<seq>/<total>|<text>` with `RBR|END`. The add-on and the Kotlin importer both sort
   pages, ignore exact duplicates, reject conflicting duplicates, reject mixed numbered and
   legacy lines, and report missing chunk numbers (`missing chunk(s): ...`). Legacy unnumbered
   exports still import. Tests: `test_trace.mjs`, `test_main.mjs`,
   `AddonTraceImporterTest.numberedChatExportDeduplicatesSortsAndRejectsMissingOrConflictingChunks`.
2. **Orphan continuation chunks were accepted.** A pasted `RBR+|...` line without its
   starting `RBR|...` line used to be treated as a trace. It now fails with
   `missing earlier chunks`. Tests: `test_trace.mjs`, Kotlin numbered chat test.
3. **Damaged or skipped trace lines could wrongly report a finished/active trace.** The
   importer reset the last recorder note on skipped/damaged lines, so the end state becomes
   unknown instead of a false `ended cleanly` or `still recording`. It also keeps the last
   valid note across normal events, so a trace with `recording_started` and player samples
   still reports `still recording` at export time. Tests:
   `AddonTraceImporterTest.damagedLineAfterStartNoteMakesEndStateUnknown` and
   `convertsWeatherEventsAndReportsTraceEndState`.
4. **Tick clamping was silent.** Out-of-order and negative trace ticks were clamped to keep
   `.rbr` valid, but the import reported no warning. The importer now reports how many event
   ticks were clamped. Test: `AddonTraceImporterTest.clampsOutOfOrderAndNegativeTicks`.
5. **SAF import trusted only the filename extension.** A `.txt` or no-name provider trace was
   rejected as an unsupported file. `ReplayCatalog` now reads a bounded prefix and sniffs
   `RBR|` chat lines or the `RBRTRACE1` JSON header, imports it as an add-on trace, and still
   rejects plain text notes. Test:
   `AddonTraceImporterTest.contentSniffRecognizesTraceAndChatButNotBinary`.
6. **Studio background callbacks could run after shutdown.** Async pack/import/library work
   could post UI updates or submit to a shut-down executor after the activity was destroyed,
   causing `RejectedExecutionException` or stale UI. Studio now tracks `destroyed`, uses
   guarded `runIo` / `postUi`, drops stale callbacks, and guards the pack button against
   double taps. The pack export uses the application context.
7. **Mod Menu Replay export had no lifecycle or concurrency guard.** A double tap could start
   two exports, and the async callback could touch an activity after it finished/destroyed.
   `ReplayMenuPanel` now disables the button while exporting, uses the application context,
   and posts the result through a main `Handler` only when the overlay activity is still alive.
8. **Mod Menu Replay re-render reset scroll.** Re-tapping Replay rebuilt the panel and jumped
   to the top. `ModMenuOverlay` now saves and restores the scroll position.
9. **`.mcpack` sharing lacked URI permission grant.** The share/chooser code now uses
   `ReplayPackSharing` with `ClipData`, `Intent.FLAG_GRANT_READ_URI_PERMISSION` and the FileProvider
   URI, so receiving apps can read the exported pack.
10. **Pack export and direct install were not atomic.** Export now writes a temp file and
    atomically moves it into place. Direct install now writes a staging folder, moves the old
    pack to a backup, swaps the staging folder in, and restores the backup on failure. The
    backup is not deleted when a rollback fails.

### 15.2 Manifest, UUID and API compatibility (verified offline)

- `tools/replay-addon/test_pack.mjs` checks `format_version` 2, header/module UUID format and
  uniqueness, data + script modules, script entry `scripts/main.js`, `@minecraft/server`
  `1.17.0` dependency, `min_engine_version` `[1, 21, 60]`, trace version constants, and that
  the three bundled asset files in `app/src/main/assets/replay/rabbit_replay_bp` are
  byte-identical to the source pack.
- Web verification: `@minecraft/server` 1.17.0 is the script API for Minecraft Bedrock
  1.21.60; `WeatherChangeAfterEvent.dimension` is a string; a `.mcpack` must have
  `manifest.json` at the ZIP root. The export code zips the three files at the root.
- The Android manifest targets SDK 35, minimum SDK 28, and declares no broad storage
  permission. The installer tries the two known `development_behavior_packs` locations only
  when the directory exists and is writable, then falls back to the app-specific exported
  `.mcpack` and the share chooser. This is the expected behavior under Android 11+ scoped
  storage. None of this proves real device behavior; see the guide checkpoints B1-B4 and
  D1-D10.

### 15.3 Verified, unverified and blocked (Phase 3.4)

Verified offline or by automated test:

- Manifest, UUIDs, dependency, version and bundled asset equality.
- Node add-on export/import logic with the Script API mock: numbered chunks, paged ranges,
  missing chunk errors, duplicates, out-of-order pages, damaged JSON, legacy traces.
- JVM importer, catalog content sniffing, trace tick clamping, end-state metadata and
  existing replay library/editor/recovery tests.
- APK compiles and packages with the Phase 3.4 changes.

Unverified (needs the manual Android guide):

- Real Minecraft behavior-pack import and script execution on 1.21.60+.
- Chat copy/join and real `/scriptevent` behavior inside Minecraft.
- Real Android scoped-storage behavior, FileProvider share grants, chooser targets, direct
  install on writable folders, SAF picker behavior with `.txt`, no-name and large files.
- Mod Menu touch, scrolling, compact mode, rotation, background/foreground and double-tap
  lifecycle behavior; Studio back/destroy lifecycle.
- Existing Flarial modules, HUD editor, Customize and Minecraft launch on a device.

Blocked:

- Native in-game recording, playback, camera control and `.flrreplay` playback. No native
  ReplayCore hook exists; Studio record/play controls stay disabled and nothing fakes them.
- The preloader submodule stays locally modified with the documented patch and is not staged
  or committed.

### 15.4 Phase 3.4 test and build results

- Node syntax: `node --check tools/replay-addon/rabbit_replay_bp/scripts/main.js` and
  `trace.js` passed.
- Node trace tests: `node tools/replay-addon/test_trace.mjs` passed
  (`trace.js tests passed: 4 events, 6 chat chunks`).
- Node runtime tests: `node tools/replay-addon/test_main.mjs` passed — **19 tests, 0 failed**
  (Node 24.22.1; paged export test now also checks numbered chunks, missing/duplicate pages,
  out-of-order pages and damaged JSON).
- Node pack tests: `node tools/replay-addon/test_pack.mjs` passed — **3 files**.
- Asset comparison: `cmp` for `manifest.json`, `scripts/main.js` and `scripts/trace.js`
  matched the source pack copies. No duplicate `trace.js` is stored at the pack root, and
  the bundled copy is the only asset copy.
- Gradle: `./gradlew testDebugUnitTest assembleDebug --no-daemon -x uploadCrashlyticsMappingFileDebug`
  — **BUILD SUCCESSFUL** (149 tasks, 4m 30s).
- Unit tests: **317 tests, 0 failures, 0 errors, 0 skipped** (43 result files; +3
  `AddonTraceImporterTest` tests).
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (31,749,411 bytes).
- Manual device guide: [`DEVICE_TEST_GUIDE_PHASE3_4.md`](DEVICE_TEST_GUIDE_PHASE3_4.md).
- Phase 3.4 commit is the commit after `c651139` on `feat/rabbit-replay-core` (not merged
  into `main`). The preloader submodule remains unstaged.

## 16. Phase 3.5: fix verified replay integration bugs

Phase 3.5 fixes the confirmed install bug in `ReplayAddonInstaller.kt` and adds regression
tests. It starts from commit `cb25b1c` on `feat/rabbit-replay-core`. **No Android device or
Minecraft runtime test was performed for Phase 3.5.**

### 16.1 Fixes

- **Staging and scripts directory checks**: `File.mkdirs()` returns false when a directory
  already exists. `installIntoRoot()` now checks `isDirectory` before `mkdirs()` for the
  staging folder and each pack file's parent folder. An existing staging folder is reused,
  and a missing `scripts/` folder is created. `exportMcpack()` and the trace importer's
  output directory use the same safe check.
- **Importer BOM and oversized chunks**: `extractText()` now strips a leading UTF-8 BOM so
  a raw trace with a BOM reaches the header parser. Added tests for invalid chunk numbers,
  chunk counts over `MAX_CHAT_CHUNKS`, conflicting export totals, conflicting
  start/continuation duplicates, numbered continuations without a start, oversized raw and
  chat traces, and an existing replay directory. No new importer parser bug was found beyond
  the BOM case; the new tests lock in the existing rejection paths.
- **ReplayPackSharing.kt audit**: FileProvider authority is `activity.packageName +
  ".fileprovider"`, matching `${applicationId}.fileprovider` in `AndroidManifest.xml` with
  `grantUriPermissions="true"`. `<external-files-path name="external_files" path="."/>`
  covers the exported `replay-addon/RabbitReplayRecorder.mcpack`. The intent sets
  `ClipData`, `EXTRA_STREAM`, `EXTRA_TITLE`, MIME type `application/octet-stream`, and
  `FLAG_GRANT_READ_URI_PERMISSION` on both the send intent and the chooser. No change was
  needed; real chooser grants still need device testing (D2, D5).
- **ReplayMenuPanel.java audit**: export runs on a named background thread with the
  application context. The UI callback is posted to the main `Handler` and checks
  `isFinishing()` / `isDestroyed()` before showing a toast, re-rendering or sharing. A
  static `AtomicBoolean` blocks double taps, and the flag resets on every callback path. No
  new lifecycle or thread bug was found; real lifecycle and double-tap behavior still need
  device testing (C10, D1, D2).
- **Mod Menu and Flarial**: no Mod Menu or Flarial module code changed in Phase 3.5.

### 16.2 Tests and build results

- New `ReplayAddonInstallerTest.kt` (6 tests): existing staging folder accepted; missing
  `scripts/` created; existing pack replaced and stale files removed; failed swap restores
  the old pack; failed install keeps the exported `.mcpack` with correct ZIP root files;
  second install root is used when the first fails.
- New `AddonTraceImporterTest` tests (2): malformed/conflicting/oversized chunk inputs and
  BOM plus existing output directory.
- Node checks: syntax passed; `test_trace.mjs` passed; `test_main.mjs` passed (19 tests);
  `test_pack.mjs` passed (3 files).
- Bundled pack assets: `cmp` matched for `manifest.json`, `scripts/main.js` and
  `scripts/trace.js`.
- Gradle: `./gradlew testDebugUnitTest assembleDebug --no-daemon -x uploadCrashlyticsMappingFileDebug`
  — **BUILD SUCCESSFUL** (149 tasks, 10m 49s).
- Unit tests: **325 tests, 0 failures, 0 errors, 0 skipped** (44 result files).
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (31,750,707 bytes).
- `git diff --check`: clean.
- Phase 3.5 commit is the commit after `cb25b1c` on `feat/rabbit-replay-core` (not merged
  into `main`). The preloader submodule remains unstaged. Real device behavior is still
  unverified; see section 15.3 and `DEVICE_TEST_GUIDE_PHASE3_4.md`.

## 17. Phase 3.6: replay integration audit and hardening

Phase 3.6 starts from commit `745afb639eab4a7dda9566f0b3add7615622a6dd` on
`feat/rabbit-replay-core`. It audits the replay integration and fixes the confirmed
staging, directory-check and tick-validation bugs. **No Android device or Minecraft
runtime test was performed for Phase 3.6.** Automated JVM and Node results are below.

### 17.1 Bugs found and fixed

1. **Existing staging folder kept stale files.** `ReplayAddonInstaller.installIntoRoot()`
   reused an existing staging folder and moved its old files into the installed pack. The
   staging path is now deleted and recreated before copying assets. If staging cleanup
   fails, the install returns null and never touches the old pack. Tests:
   `ReplayAddonInstallerTest.existingStagingDirectoryWithObsoleteFilesIsCleaned`,
   `failedStagingCleanupLeavesOldPackAndReturnsNull`,
   `corruptedStagingFileNameIsReplacedByDirectory`,
   `successfulReplacementRemovesStaleFilesFromOldPackAndStaging`.
2. **Interrupted earlier install left orphan staging/backup folders.** Orphan
   `.rabbit_replay_bp.old-*` backups are restored to the destination when it is missing,
   and orphan backups are deleted only after a destination pack exists. Orphan
   `.rabbit_replay_bp.tmp-*` folders are removed. A backup is still kept when rollback
   fails. Test: `interruptedPreviousInstallIsRecoveredAndCleaned`,
   `failedRollbackKeepsBackupWithOldPack`.
3. **Weak directory checks in the replay library, project store and format writer.**
   `ReplayLibrary`, `ReplayProjectFiles` and `ReplayFormat.Writer` checked `exists()`
   instead of `isDirectory`. An existing directory is now accepted and a plain file at the
   directory path fails with a clear error. Tests:
   `ReplayLibraryTest.existingDirectoryIsAcceptedAndNonDirectoryIsRejected`,
   `ReplayProjectStoreTest.existingProjectDirectoryIsAcceptedAndNonDirectoryIsRejected`,
   `ReplayFormatTest.writerRejectsNonDirectoryParent`.
4. **Invalid trace ticks and tick rates were silent.** A non-numeric `t` value reused the
   previous tick without a warning, an oversized tick was clamped without a warning, and
   an invalid `tickRate` was silently clamped. The importer now warns for each case and
   keeps every event. Test: `AddonTraceImporterTest.invalidTicksAndTickRateProduceWarnings`.
5. **Studio import button could open two system pickers on a double tap.** Studio now uses
   `ReplayActionGate` for the import action. The gate resets on success, cancel, missing
   result data and launch failure. Tests: `ReplayActionGateTest` and
   `AddonTraceImporterTest.multipleConsecutiveImportsKeepDistinctCompleteFiles`.

### 17.2 Audits with no code change needed

- **Android 11-15 install and sharing**: the manifest target is SDK 35 and declares no
  broad storage permissions (`MANAGE_EXTERNAL_STORAGE` and storage read/write are removed
  with `tools:node="remove"`). Direct install still tries only the two known
  `development_behavior_packs` paths and only when the folder exists and is writable.
  Under scoped storage the app's own files folder is normally the only writable place, so
  the `.mcpack` export and chooser are the reliable fallback. No Minecraft user data is
  overwritten except the app's own `rabbit_replay_bp` folder inside
  `development_behavior_packs`, after a staged copy and backup.
- **FileProvider**: authority is `${applicationId}.fileprovider`, matching
  `ReplayPackSharing` (`activity.packageName + ".fileprovider"`). The provider has
  `grantUriPermissions="true"` and `@xml/file_provider_paths` includes
  `<external-files-path name="external_files" path="."/>`, which covers
  `replay-addon/RabbitReplayRecorder.mcpack`. The share intent sets `ClipData`,
  `EXTRA_STREAM`, `EXTRA_TITLE`, MIME `application/octet-stream` and the read grant on
  both the send intent and the chooser. Real chooser and Minecraft import behavior is
  still unverified.
- **Replay Studio lifecycle**: rotation and other config changes are handled by
  `android:configChanges` in `AndroidManifest.xml`, so the activity is not recreated.
  `onDestroy` sets `destroyed` and shuts down the single-thread executor; `runIo` and
  `postUi` drop stale work after destroy, `refreshLibrary` uses a generation guard, and
  `openClip` callbacks check the selected file. Canceled SAF pickers reset the new import
  gate. Process-death recreation resets the selected clip and editor, as before.
- **Mod Menu**: the Replay section uses the same sidebar/compact navigation, scroll
  container and theme as the other sections. `ModMenuOverlay` saves and restores the
  Replay scroll position, preserves the modules scroll state across compact mode, and
  re-renders into the existing panel. `ReplayMenuPanel` calls only real code and keeps the
  partial-data warning and honest disabled controls.
- **Importer security and reliability**: missing numbered chunks, conflicting and exact
  duplicate chunks, out-of-order chunks, corrupted JSON, UTF-8 BOM, oversized input,
  malformed chat exports, legacy unnumbered exports and repeated imports are covered by
  existing and new importer tests. Incomplete or damaged traces fail or warn; they are
  not converted into apparently complete recordings.
- **Bundled assets**: all three pack files in `app/src/main/assets/replay/rabbit_replay_bp`
  match `tools/replay-addon/rabbit_replay_bp`. No native Minecraft hook or proprietary
  binary was modified. The preloader submodule stays untouched and unstaged.

### 17.3 Phase 3.6 test and build results

- Node syntax: `node --check tools/replay-addon/rabbit_replay_bp/scripts/main.js` and
  `trace.js` passed.
- Node tests: `test_trace.mjs` passed (`4 events, 6 chat chunks`); `test_main.mjs` passed
  (**19 tests, 0 failed**); `test_pack.mjs` passed (**3 files**).
- Asset comparison: `cmp` matched `manifest.json`, `scripts/main.js` and `scripts/trace.js`.
- Gradle: `./gradlew testDebugUnitTest assembleDebug --no-daemon -x uploadCrashlyticsMappingFileDebug`
  — **BUILD SUCCESSFUL** (149 tasks, 11m 6s).
- Unit tests: **337 tests, 0 failures, 0 errors, 0 skipped** (45 result files; +6
  `ReplayAddonInstallerTest`, +2 `AddonTraceImporterTest`, +1 each for `ReplayLibraryTest`,
  `ReplayProjectStoreTest`, `ReplayFormatTest` and `ReplayActionGateTest`).
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (31,752,675 bytes).
- `git diff --check`: clean.
- Phase 3.6 commit is on `feat/rabbit-replay-core` (not merged into `main`). Device
  behavior in guide checkpoints A1-G4 remains unverified. Native replay recording,
  playback, camera injection and `.flrreplay` playback remain disabled.

## 18. Phase 3.7: real Android and Minecraft validation preparation

Phase 3.7 starts from commit `0a578e3ae10240144fc3f57019e00cb515838689` on
`feat/rabbit-replay-core`. **No Android device, emulator or Minecraft runtime was
available in the preparation environment** (`adb` is not installed and no device is
connected). No real device result is claimed. All Phase 3.7 checkpoints stay `UNTESTED`
until a tester runs them.

- Testing build: `app/build/outputs/apk/debug/app-debug.apk`, 31,752,675 bytes,
  SHA-256 `95a4d62e8ac55ee8aaaa2a7c55eeacf8fec94f08ae260f5403c1c31ce0c06f56`.
- User-executable guide: [`DEVICE_TEST_GUIDE_PHASE3_7.md`](DEVICE_TEST_GUIDE_PHASE3_7.md).
  It covers Tests 1-5 from the Phase 3.7 request: APK launch and existing features,
  Replay Studio `.mcpack` export and sharing, Minecraft behavior-pack import and Script
  API recording, trace import and error cases, and stability/lifecycle/repeated install.
- The guide includes exact `adb` capture commands, expected messages, a fillable result
  table, and fields for the actual device, Android and Minecraft versions.
- No source code changed in this preparation step. Native playback, recording and camera
  controls remain disabled. The preloader submodule stays untouched and unstaged.

## 19. Phase 4: real Script API recording and playback

Phase 4 starts from commit `ff5f887f79cde9a1f28fbaf7ab51e0a9928738c7` on
`feat/rabbit-replay-core`. The native ReplayCore/JNI hook is still absent (no fake native
layer was added; the preloader submodule stays untouched and unstaged). Playback uses the
stable Bedrock Script API 1.17.0 (Minecraft 1.21.60+) inside a behavior pack.

### 19.1 Implemented architecture

- **Recorder (real data)**: `tools/replay-addon/rabbit_replay_bp/scripts/main.js` records
  sampled player pose/rotation plus movement flags (`onGround`, `jumping`, `falling`,
  `sprinting`, `sneaking`, `swimming`, `gliding`), nearby entity movement samples
  (`entity_move`, 4-tick interval, changed-position filter), block break/place, entity
  spawn/remove/hurt, world time/day, weather and recording notes with tick timestamps.
- **Playback core**: new pure `scripts/playback.js` validates/normalizes embedded
  `RBRPLAY1` or raw `RBRTRACE1` data, samples player pose with shortest-angle yaw,
  samples camera keyframes (linear/smoothstep) and implements the deterministic
  play/pause/resume/stop/seek/speed clock. Bad events are skipped safely.
- **Real in-game playback** in `main.js`: `/scriptevent rbr:play [startMs] [speed] [camera]`,
  `pause`, `resume`, `seek <ms>`, `speed <x>`, `camera <first_person|free|keyframes|off>`,
  `playinfo`, `stop`. Each game tick teleports the player with interpolated pose/rotation,
  disables movement/camera input, applies tracked block changes with original-block
  tracking and restore, spawns/teleports/damages/removes replay entities, applies recorded
  time/weather, drives `player.camera.setCamera("minecraft:free", ...)` and `/camera @s
  fov_set` for keyframes, and restores tracked state on stop/seek. Playback pauses at the
  end with final state; `rbr:stop` restores it. Embedded playback packs auto-start on
  first spawn when `autoPlay` is on.
- **Playback pack builder**: new `ReplayPlaybackPack.kt` converts `.rbr` recordings
  (player, blocks, entities, world/weather, notes) and Studio camera keyframes into
  `Rabbit Replay Player` (`rabbit_replay_player`) with unique UUIDs, playback options and
  12 MiB embedded-data limit. It exports `RabbitReplayPlayer.mcpack` atomically and installs
  into `development_behavior_packs` when writable. `ReplayAddonInstaller.kt` is generic over
  pack folder/assets so recorder and player packs do not overwrite each other.
- **Studio + Mod Menu**: `ReplayStudioActivity.java` now has real local timeline preview
  (play/pause/stop/step/speed), camera mode selector, playback pack install/export, copy
  record start/stop and playback commands, and playback pack status. Mod Menu Replay panel
  shows playback pack status and copies `/scriptevent rbr:play`. The recorder card's
  primary button copies the real start command when native recording is absent.
  `strings_replay.xml` and the guide text now describe the real Script API workflow.
  `AddonTraceImporter.kt` maps `entity_move` to `ENTITY_STATE`.

### 19.2 Tests and build (executed)

- Node syntax: `node --check main.js` and `playback.js` passed.
- Node tests: `test_trace.mjs` passed (4 events, 6 chat chunks); `test_pack.mjs` passed
  (5 files); `test_main.mjs` passed (**19 tests**); `test_playback.mjs` passed
  (**8 tests**, 0 failed). Playback tests run real `main.js`/`playback.js` against the
  expanded mock `@minecraft/server` 1.17.0 server, including record-then-play, embedded
  autoplay/keyframes/FOV, seek/pause/resume/speed, corrupt data and missing APIs.
- Kotlin/JVM tests: `./gradlew testDebugUnitTest assembleDebug --no-daemon
  -x uploadCrashlyticsMappingFileDebug` — **BUILD SUCCESSFUL**. Unit tests: **345 tests,
  0 failures, 0 errors, 0 skipped** (46 result files, +7 `ReplayPlaybackPackTest`, +1
  `AddonTraceImporterTest`).
- `ReplayPlaybackPackTest` covers real recorded event payloads into playback data,
  manifest/UUID/dependency checks, options/keyframes, corrupt/unsupported event skipping,
  no-event rejection, oversized rejection, 20,000-event large replay, atomic `.mcpack`
  export, install into the player folder without touching the recorder folder, and
  `ReplayPlayer` transport consuming an actual `.rbr` file.
- Bundled assets: all five files in `app/src/main/assets/replay/rabbit_replay_bp` match
  `tools/replay-addon/rabbit_replay_bp` (`cmp` OK).
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`, **31,789,640 bytes**, SHA-256
  `1b22854cb8b100e873f09469569edea6de8cbef792d8b5c0a7709532b5643869`.
- `git diff --check`: clean.

### 19.3 Verified, unverified and limitations

- **Verified here (unit/mock level)**: `.rbr` read/write and playback pack embed, playback
  clock/seek/pause/speed/interpolation/keyframes, recorder script logic and mock playback
  transitions, corrupt/missing/oversized handling, atomic pack export/install.
- **Not verified here**: real Android device behavior and real Minecraft 1.21.60+ rendering,
  teleport feel, free camera/FOV behavior, input permission commands, entity restore and
  visual state. No device, emulator, `adb` or Minecraft runtime exists in this environment.
  Follow [`DEVICE_TEST_GUIDE_PHASE4.md`](DEVICE_TEST_GUIDE_PHASE4.md); all checkpoints are
  UNTESTED.
- **API limitations (exact)**: no native ReplayCore/JNI hook, no saved-world copy/isolated
  world creation in Script API, no client-only effects/inventory/packets, no live
  launcher→Minecraft channel, no weather restore API used on stop, and `.flrreplay` layout
  is unpublished. Playback therefore runs in the current test world (back it up) and
  restores only tracked blocks, replay entities, input, camera and time. Use a test world.
