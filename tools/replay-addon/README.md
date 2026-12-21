# Rabbit Replay add-on recorder (prototype)

A Bedrock **behavior pack** that records a partial trace with the official
`@minecraft/server` Script API, and a converter in Rabbit Client that turns the trace into a
Rabbit `.rbr` recording. This is the supported data source for Phase 3. It is **not** a full
replay: see [../../docs/replay/PHASE3_DATA_SOURCE.md](../../docs/replay/PHASE3_DATA_SOURCE.md).

## Requirements

- Minecraft: Bedrock Edition **1.21.60 or newer** (script module `@minecraft/server` 1.17.0).
- Cheats on in the world, so `/scriptevent` works.
- Android ARM64 is supported by the game; the pack is platform-neutral.

## Install

Easiest path: open **Mod Menu → Replay** (or **Rabbit Replay Studio**) and tap
**Install or export behavior pack**. Rabbit writes `RabbitReplayRecorder.mcpack` and, when
Minecraft's `development_behavior_packs` folder is writable, installs the pack there. If not,
open the shared `.mcpack` with Minecraft or copy it into the folder manually.

Manual install:

1. Copy `rabbit_replay_bp` into the Minecraft `development_behavior_packs` folder, or zip its
   contents into `RabbitReplayRecorder.mcpack` and open it.
   - External storage path on Android:
     `/storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/development_behavior_packs/`
   - Internal storage path on Android:
     `/data/user/0/com.mojang.minecraftpe/games/com.mojang/development_behavior_packs/`
2. Create or edit a world and enable **Rabbit Replay Recorder** in Behavior Packs.
3. Turn **Activate Cheats** on.

The app checks the selected Minecraft version against **1.21.60** in Replay Studio and the
Mod Menu Replay section. Older versions are reported as not supported (the pack needs
`@minecraft/server` 1.17.0). Unknown versions are reported as unknown, not supported.

No experiments are needed. All used APIs are on the stable track.

## Use

In game chat (commands):

| Command | What it does |
|---|---|
| `/scriptevent rbr:start` | Start a trace for the first player in the world. |
| `/scriptevent rbr:stop` | Stop and save the trace in the world's dynamic properties. |
| `/scriptevent rbr:status` | Show state, player, event count and size. |
| `/scriptevent rbr:export` | Print the trace to chat as numbered `RBR|1/N|...` lines (`RBR+|2/N|...` continues a long line; `RBR|END` ends it). The summary reports the exact `RBR|` and `RBR+|` chunk counts. |
| `/scriptevent rbr:export <start> [end]` | Print a 1-based chunk range for long traces (for example `rbr:export 1 20`). Every chunk still carries its number and the total (`1/N`, `2/N`, ...), so pages can be joined in any order. A range that does not reach the last chunk omits `RBR|END` and tells you the next range. |
| `/scriptevent rbr:clear` | Delete the stored trace. |
| `/scriptevent rbr:help` | List the commands. |

Export steps:

1. Run `/scriptevent rbr:export` (or page with `/scriptevent rbr:export 1 20` when chat is long).
2. Copy every chat line that starts with `RBR|` or `RBR+|` into a text file. Keep the chunk
   numbers (`1/N`, `2/N`, ...) unchanged. The last `RBR|END` line is optional. Save it as
   `something.rbrtrace` (or `.txt`; Studio also checks the content).
3. In Rabbit Replay Studio, tap **Import replay** and pick the file, or tap **Paste chat
   export** and paste the copied lines. Rabbit converts the trace into a `.rbr` recording in
   the library. Exact duplicate chunks are ignored, out-of-order pages are sorted, missing
   chunks are reported by number (for example `missing chunk(s): 3-4`), and conflicting
   duplicates or damaged JSON fail with a clear error. Old unnumbered `RBR|` / `RBR+|`
   exports are still accepted.
4. Open the `.rbr` in the editor. The timeline and camera path editor work as before.

Saved data: `/scriptevent rbr:stop` stores the trace in world dynamic properties
(`rbr:count`, `rbr:c0`, ...). It survives world reloads up to 400,000 characters. Bigger traces
stay in memory only until you export them or leave the world.

## What is recorded

- Player pose every 2 ticks (10 samples per second): `x`, `y`, `z`, `yaw`, `pitch`, dimension,
  velocity, selected hotbar slot.
- Block broken and block placed by the recording player (block id and block position).
- Entity spawn and hurt within 64 blocks of the recording player.
- Entity removals of entities tracked within 64 blocks of the recording player.
  `EntityRemoveAfterEvent` in `@minecraft/server` 1.17.0 has only `removedEntityId` and
  `typeId`, no location. The recorder tracks nearby entity ids from spawn/hurt events and
  from `Dimension.getEntities` snapshots at start and every 20 ticks. It skips removals of
  untracked or out-of-range entities and never guesses a position.
- World time of day every 20 ticks, plus world day when `world.getDay()` is available.
- Weather changes from `world.afterEvents.weatherChange` for the recording player's dimension
  (`weather`, `previous`, `dim`). `@minecraft/server` 1.17.0 has no `Dimension.getWeather()`,
  so only changes are recorded, not the weather at start.
- Recorder markers (`note`): `recording_started`, `recording_stopped`, `event_limit_reached`.

## What is not recorded

- Full world state (chunks, block states, inventory, health, weather).
- Entities outside the loaded area or beyond 64 blocks, including their removals.
- Blocks changed by anything except the recording player (explosions, pistons, mobs, commands).
- Client-only things: particles, sounds, UI, hand item animation, first-person FOV.
- The exact Minecraft version (the Script API does not expose it).
- Anything about the camera preset or FOV in use.

## Limits

- Max 6,000 events per trace. Sample events take one slot each, so roughly 8 minutes at
  10 samples per second with no other events.
- Trace is a 20 Hz tick-sampled log, not every engine frame.
- Chat export is chunked at 200 characters per message (`RBR|` starts a trace line, `RBR+|`
  continues it, `RBR|END` ends the export). Each chunk also carries `<seq>/<total>|` before
  the 200-char text so missing or duplicate pages can be detected. The export summary counts
  `RBR|` and `RBR+|` chunks separately and does not count `RBR|END` as a chunk. Short traces
  are easy to copy.

## Tests

Run all Node checks:

```bash
node --check tools/replay-addon/rabbit_replay_bp/scripts/main.js
node tools/replay-addon/test_trace.mjs
node tools/replay-addon/test_main.mjs
node tools/replay-addon/test_pack.mjs
```

- `test_pack.mjs` checks the pack manifest (`format_version` 2, v4 UUIDs unique across header
  and modules, data + script modules, script entry, `@minecraft/server` 1.17.0,
  `min_engine_version` 1.21.60), `trace.js` version constants, and that the bundled copy in
  `app/src/main/assets/replay/rabbit_replay_bp` is byte-identical to the source pack.
- `test_trace.mjs` tests the pure trace format (`trace.js`): create, add, serialize,
  numbered `RBR|` / `RBR+|` chat chunks (including equal 200-char chunks, long-line
  continuation and multi-line traces), out-of-order pages, exact duplicate dedupe, missing
  chunk errors, conflicting duplicates, damaged JSON, legacy unnumbered exports and orphan
  continuation rejection, join, parse, limits.
- `test_main.mjs` runs the real `scripts/main.js` with a Node mock of `@minecraft/server`
  1.17.0. An ESM loader hook maps the import to `test/mock_minecraft_server.mjs`. The mock
  uses the official event shapes: `playerBreakBlock`, `playerPlaceBlock`, `entitySpawn`,
  `entityRemove` (no location), `entityHurt`, `playerLeave`, `weatherChange`,
  `scriptEventReceive`, `system.currentTick`, `runInterval`, `clearRun`,
  `world.getAllPlayers`, `getEntities` (`EntityQueryOptions`: `location`, `maxDistance`,
  `excludeTypes`), `getDynamicProperty`, `setDynamicProperty`, `sendMessage`,
  `getTimeOfDay` and `getDay`.
- The harness covers: full recorder lifecycle (start, movement and world-time samples,
  block and entity events, far/other-player/player-entity filtering, stop, save, restore,
  export, reconstruct, clear), start while recording, stop while idle, no players, owner
  leaves, event limit, dynamic property save failure, corrupted saved trace (bad JSON,
  missing chunk, absurd count, non-numeric count), missing or failing signals and APIs,
  multiple players, malformed events, interval cancellation, restart, clear while active,
  multi-chunk save with stale chunk cleanup, nearby entity id tracking for removals (start
  scan, spawn/hurt tracking, out-of-range pruning, duplicate removal, failed scan), exact
  export chunk counts for `RBR|` and `RBR+|`, paged export ranges (invalid range, pages,
  exact join), and weather/world-day recording (owner dimension filter, missing `getDay`).
- `test_main.mjs` needs Node 22.15 or newer for `module.registerHooks` (tested on Node
  24.22.1). At the time of writing, `test_main.mjs` has 19 runtime tests.

**This is not a device test.** The Node mock runs in Node, not Minecraft. It does not prove
in-game behavior. Use `docs/replay/DEVICE_TEST_GUIDE_PHASE3_4.md` on a real device.

## Files

- `rabbit_replay_bp/manifest.json` — pack manifest (UUIDs, module, script entry).
- `rabbit_replay_bp/scripts/trace.js` — trace format logic, no Minecraft imports.
- `rabbit_replay_bp/scripts/main.js` — Script API event listeners and commands.
- `test_trace.mjs` — Node test of `trace.js`.
- `test_pack.mjs` — Node test of the manifest, UUIDs, dependencies and asset copy.
- `test_main.mjs` — Node runtime test of the real `main.js` with the mock Script API.
- `test/mock_minecraft_server.mjs` — mock `@minecraft/server` 1.17.0 for `test_main.mjs`.
