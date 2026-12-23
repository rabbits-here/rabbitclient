# Rabbit Replay

Rabbit Replay is a feature inside Rabbit Client, not a separate app. It has four parts:

1. **Native ReplayCore (primary)** — `librabbitreplay.so` records gameplay client-side from
   any multiplayer server using version-gated, uniquely signature-checked native hooks.
   No behavior pack, chat command or server change is required. Recordings are `.rbr` files
   written by the native RBR1 writer. Play in Replay Studio creates an isolated temporary
   flat replay world and native playback applies recorded player pose, camera follow, time
   and weather with real in-game Pause/Play, seek, speed and Stop controls. Native rules
   target Minecraft 1.26.71 ARM64 from BedrockTools v1.5.18 and report `UNAVAILABLE`
   honestly on other versions or failed signature checks. See
   [NATIVE_REPLAY_CORE.md](NATIVE_REPLAY_CORE.md).
2. **Replay library** — import and manage `.rbr` (Rabbit) and `.flrreplay` (opaque) files locally.
3. **Camera path editor** — real keyframe editing (position, yaw, pitch, FOV, linear/smoothstep
   easing, shortest-angle yaw), path preview, undo/redo, and projects saved separately from the
   recording.
4. **Optional Script API fallback** — the bundled Bedrock behavior pack records player, block,
   entity, world, time and weather data in a test world and exports a trace. Studio imports
   that trace into `.rbr`; `Rabbit Replay Player` can still play full block/entity events by
   teleport in a test world. It is not used by the primary native workflow.

Native playback currently applies player pose/camera follow, time and weather in the
isolated temporary world. Blocks and entity events are recorded in the `.rbr` file but are
not reconstructed by the native build yet; the Script API pack remains the optional fallback
for those. Native hooks and playback have not been run on a physical ARM64 device in this
environment. Full Flarial `.flrreplay` files remain opaque.

Read [FEASIBILITY.md](FEASIBILITY.md) for the verified repository findings behind that limit.
Read [PHASE2_HOOKS.md](PHASE2_HOOKS.md) for the Phase 2 hook investigation, which hooks exist
and which are missing. Read [PHASE3_DATA_SOURCE.md](PHASE3_DATA_SOURCE.md) for the Phase 3
data source research, the add-on recorder prototype and the `.rbrtrace` importer; its section
15 records the Phase 3.4 audit. For the exact manual Android test plan, use
[`DEVICE_TEST_GUIDE_PHASE4.md`](DEVICE_TEST_GUIDE_PHASE4.md) for recording and Script API
playback, or [`DEVICE_TEST_GUIDE_PHASE3_4.md`](DEVICE_TEST_GUIDE_PHASE3_4.md).

## Setup

No API key, token or server is needed. Do not add a `REPLAY_API_KEY`. Replay data stays on the
device (app-specific storage). Nothing is uploaded.

Build (JDK 21, Android SDK 36, NDK, ARM64):

```bash
./gradlew testDebugUnitTest assembleDebug --no-daemon \
  -x uploadCrashlyticsMappingFileDebug
```

Where to find it in the app:

- **Mod Menu → Replay** — dedicated Replay section with the in-game status panel, version
  check, behavior-pack install/export and a button to open Rabbit Replay Studio.
- **Mod Menu → Tools → Rabbit Replay** — toggle on to show the floating Replay button, or open
  the Replay Studio from the module entry.
- **Rabbit Replay Studio** shows the recorder status panel, compatibility check, engine
  status, the replay library, add-on install/paste import actions and the editor.

## Capability matrix

| Feature | State | Notes |
|---|---|---|
| Import `.rbr` / `.flrreplay` | Implemented | SAF picker; file copied into app storage |
| List / delete replays | Implemented | Delete is limited to the library directory |
| `.rbr` read/write with checksum | Implemented | Version 1 format, unit-tested |
| Crash recovery for `.rbr.partial` | Implemented | Complete files are renamed; partial events are salvaged |
| Camera keyframes + preview | Implemented | Studio timeline preview and embedded camera keyframes; free camera and FOV apply in Minecraft playback |
| Save editor projects | Implemented | JSON in app files dir; source recording never modified |
| Deterministic seek (checkpoint + fast-forward) | Implemented | Unit-tested transport; needs a runtime sink |
| Local recorder storage | Implemented | Bounded queue, monotonic timestamps, size limit |
| Verified preloader state (menu/HUD hooks) | Implemented | Real probe of existing hooks; used for status text only. Local submodule patch is byte-identical to `docs/replay/patches/preloader-hook-state.patch` |
| Mod Menu Replay section (Flarial-style UI) | Implemented | Real sidebar section with native ReplayCore status, arm/start/stop recording, and real Pause/Play, ±5/±15 s seek, speed and Stop controls during native playback |
| In-game Replay status panel | Implemented | Native state, capabilities, signature/version check, live event count, playback position/duration/speed from librabbitreplay.so; Script API fallback stays in Studio |
| Behavior-pack install / export | Implemented | Bundled pack assets; writes `RabbitReplayRecorder.mcpack` atomically, tries staged direct install into `development_behavior_packs` when writable, and shares with a FileProvider URI grant |
| Paste chat export import | Implemented | Studio can convert pasted numbered or legacy `RBR|` / `RBR+|` chat lines without saving a file first; missing chunks, conflicting duplicates and damaged data are reported |
| Paged chat export | Implemented | `/scriptevent rbr:export [start] [end]` sends 1-based chunk ranges with `<seq>/<total>` numbers; full export stays unchanged; out-of-order pages and exact duplicate pages are handled on import |
| Trace content sniffing / SAF import | Implemented | A selected `.txt` file whose content looks like `RBR|` chat or an RBRTRACE1 header is imported as an add-on trace even when the provider gives no useful extension |
| Phase 3.4 manual device guide | Documented | [`DEVICE_TEST_GUIDE_PHASE3_4.md`](DEVICE_TEST_GUIDE_PHASE3_4.md); not yet run on a device |
| Phase 3.7 real device guide | Documented | [`DEVICE_TEST_GUIDE_PHASE3_7.md`](DEVICE_TEST_GUIDE_PHASE3_7.md); prepared without device access, all checks untested |
| Bedrock version compatibility check | Implemented | Studio and Mod Menu check the selected version against 1.21.60 (`@minecraft/server` 1.17.0) |
| Additional add-on data (weather, world day) | Implemented | Stable `weatherChange` event and `world.getDay()` guarded when present; still partial data |
| In-game recording via Script API behavior pack | Implemented | Partial data in a test world: player/movement flags, nearby entities, blocks, world time/weather; no native hook |
| In-game playback via Script API playback pack | Implemented | Rabbit Replay Player pack: teleport, blocks with restore, entities, time/weather, free camera/FOV, play/pause/resume/stop/seek/speed via `/scriptevent rbr:*`; test world only |
| Studio timeline preview | Implemented | Local play/pause/stop/step/speed and camera mode selection; drives the timeline and camera path, not Minecraft |
| Native ReplayCore recording (1.26.71 ARM64) | Implemented, device-unverified | `librabbitreplay.so` signature-gated hooks record player/camera pose, nearby actors, time/weather and block-edit events to `.rbr`; no behavior pack, chat command or server change. Reports `UNAVAILABLE` on other versions or failed unique signature checks |
| Native ReplayCore playback in temporary replay world | Implemented, device-unverified | Studio creates an isolated flat world, spawns at first recorded pose and launches `localWorld`; native playback applies player pose/camera follow, time and weather with in-game transport controls. Block/entity events are not reconstructed natively yet |
| Script API behavior pack | Optional fallback | Still available in Studio for older versions and full block/entity teleport playback in a test world; not used by the primary native workflow |
| Replay camera injection / input capture | **Blocked** | No verified native game camera hook; uses Bedrock free camera and `/camera` FOV |
| `.flrreplay` playback | **Not supported** | Public layout/spec is not published |
| Add-on recorder behavior pack | Prototype in `tools/replay-addon` | Stable `@minecraft/server` 1.17.0, Minecraft 1.21.60+; records partial data only |
| Add-on script runtime tests (Node mock) | Implemented | Runs the real `main.js` against mock `@minecraft/server` 1.17.0 shapes; not a device test |
| Add-on entity-remove filtering | Implemented | Tracks nearby entity ids from events and `Dimension.getEntities`; never guesses positions |
| Add-on chat export chunk counts | Implemented | Counts `RBR|` and `RBR+|` chunks separately; `RBR|END` is not a chunk |
| Import `.rbrtrace` add-on trace into `.rbr` | Implemented | Real converter with unit tests; header states the data is partial |
| Full world reconstruction from add-on data | **Not supported** | No world snapshot, no client-only state; playback uses the current test world and restores tracked changes |

## File format `.rbr` version 1

Big-endian, like Java `DataOutputStream`:

```
"RBR1"               4 bytes   magic
int                  format version (1)
int                  header JSON length
bytes                header JSON (ReplayHeader: app, world, player, Minecraft version, ...)
events (repeated)    long timestampUs (monotonic, non-decreasing)
                     int  typeCode (ReplayEventType ordinal + 1)
                     int  payload length (max 1 MiB)
                     bytes payload (UTF-8 JSON)
index                int checkpoint count
  repeated           int  eventIndex (events applied before the snapshot)
                     long timestampUs
                     int  snapshot length (max 4 MiB)
                     bytes snapshot (UTF-8 JSON)
                     long byte offset of the next event
trailer (32 bytes)   long indexOffset
                     int  eventCount
                     long durationUs
                     int  CRC32 over all bytes before the trailer
                     int  trailer magic 0x52425245
                     int  reserved
```

Limits: 512 MiB per file, 5,000,000 events, 1 MiB per event payload, 4 MiB per snapshot,
256 KiB per header, 1,000,000 checkpoints.

Writing goes to `<name>.rbr.partial`. On finish the index and trailer are written, the file is
fsynced and then atomically renamed to `<name>.rbr`. On the next studio open, leftover
`*.rbr.partial` files are recovered:

- complete file → renamed to `.rbr`;
- cut off mid-event → complete events are saved into a new `.rbr`, the damaged file is kept as
  `*.partial.damaged`;
- missing or damaged header → reported as unrecoverable, file kept.

### Event types

`WORLD_BOOTSTRAP`, `PLAYER_STATE`, `ENTITY_SPAWN`, `ENTITY_DESPAWN`, `ENTITY_STATE`,
`BLOCK_CHANGE`, `WORLD_STATE`, `GAME_EVENT`, `CAMERA_POSE`, `RECORDER_NOTE`.

Payloads are JSON written by whoever produces the events. The only real producer in this
repository is the partial add-on trace importer (`AddonTraceImporter`, see
`PHASE3_DATA_SOURCE.md`). There is no native game event producer (see `FEASIBILITY.md` and
`PHASE2_HOOKS.md`). Unsupported categories are: audio, particles, UI/menus, raw network
packets (no packet tap), and anything that depends on private game structures.

### Seeking

`ReplayPlayer` implements seeking deterministically:

- forward: apply events between the old and new position;
- backward: take the newest checkpoint at or before the target (or the start), reset the sink,
  restore that snapshot, then fast-forward events from the checkpoint to the target.

The sink (`ReplayPlaybackSink`) is the runtime side that would rebuild a temporary replay world.
It does not exist for Minecraft in this build.

## Storage locations

- Replay library: Android app-specific external files `replays/` directory
  (`ReplayCatalog.directory()`), fallback to internal `files/replays/`.
- Saved projects: app private storage `files/replay-projects/<title>.json`.
- Partial recordings: `<library>/<name>.rbr.partial`.

## Controls (Studio)

- **Import replay** — opens Android's document picker. Accepts `.rbr`, `.flrreplay` and
  `.rbrtrace` (add-on trace, converted to `.rbr`).
- **Open editor** — loads `.rbr` metadata (events, checkpoints, duration) and the saved camera
  project for that clip.
- **Timeline / scrub bar** — real camera-path preview at the chosen time.
- **Add keyframe here / Edit / Remove / Undo / Redo / Save project** — edits the camera project
  only.
- **Arm recording, Play, Stop, Step, speed buttons** — disabled while the runtime is
  `UNAVAILABLE`, with the reason shown.

## Compatibility notes

- `.flrreplay` files can be imported and deleted, but Rabbit does not parse or play them.
- No copied Flarial, Levi, ReplayCraft or other third-party assets/code are included.
- ReplayCraft and similar add-ons keep their own licenses; use Rabbit Client's content import
  to install them separately.
- The feature targets `arm64-v8a` and the repository's existing minimum SDK 28.
