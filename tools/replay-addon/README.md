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

1. Copy `rabbit_replay_bp` into the Minecraft `development_behavior_packs` folder, or zip its
   contents into `RabbitReplayRecorder.mcpack` and open it.
   - External storage path on Android:
     `/storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/development_behavior_packs/`
   - Internal storage path on Android:
     `/data/user/0/com.mojang.minecraftpe/games/com.mojang/development_behavior_packs/`
2. Create or edit a world and enable **Rabbit Replay Recorder** in Behavior Packs.
3. Turn **Activate Cheats** on.

No experiments are needed. All used APIs are on the stable track.

## Use

In game chat (commands):

| Command | What it does |
|---|---|
| `/scriptevent rbr:start` | Start a trace for the first player in the world. |
| `/scriptevent rbr:stop` | Stop and save the trace in the world's dynamic properties. |
| `/scriptevent rbr:status` | Show state, player, event count and size. |
| `/scriptevent rbr:export` | Print the trace to chat as `RBR|...` lines (`RBR+|...` continues a long line). |
| `/scriptevent rbr:clear` | Delete the stored trace. |
| `/scriptevent rbr:help` | List the commands. |

Export steps:

1. Run `/scriptevent rbr:export`.
2. Copy every chat line that starts with `RBR|` or `RBR+|`, in order, into a text file. Keep
   the last `RBR|END` line optional. Save it as `something.rbrtrace`.
3. In Rabbit Replay Studio, tap **Import replay** and pick the `.rbrtrace` file.
   Rabbit converts it into a `.rbr` recording in the library.
4. Open the `.rbr` in the editor. The timeline and camera path editor work as before.

Saved data: `/scriptevent rbr:stop` stores the trace in world dynamic properties
(`rbr:count`, `rbr:c0`, ...). It survives world reloads up to 400,000 characters. Bigger traces
stay in memory only until you export them or leave the world.

## What is recorded

- Player pose every 2 ticks (10 samples per second): `x`, `y`, `z`, `yaw`, `pitch`, dimension,
  velocity, selected hotbar slot.
- Block broken and block placed by the recording player (block id and block position).
- Entity spawn, remove and hurt within 64 blocks of the recording player.
- World time of day every 20 ticks.

## What is not recorded

- Full world state (chunks, block states, inventory, health, weather).
- Entities outside the loaded area or beyond 64 blocks.
- Blocks changed by anything except the recording player (explosions, pistons, mobs, commands).
- Client-only things: particles, sounds, UI, hand item animation, first-person FOV.
- The exact Minecraft version (the Script API does not expose it).
- Anything about the camera preset or FOV in use.

## Limits

- Max 6,000 events per trace. Sample events take one slot each, so roughly 8 minutes at
  10 samples per second with no other events.
- Trace is a 20 Hz tick-sampled log, not every engine frame.
- Chat export is chunked at 200 characters per message (`RBR|` starts a trace line, `RBR+|`
  continues it). Short traces are easy to copy.

## Files

- `rabbit_replay_bp/manifest.json` — pack manifest (UUIDs, module, script entry).
- `rabbit_replay_bp/scripts/trace.js` — trace format logic, no Minecraft imports.
- `rabbit_replay_bp/scripts/main.js` — Script API event listeners and commands.
- `test_trace.mjs` — Node test of `trace.js`.
