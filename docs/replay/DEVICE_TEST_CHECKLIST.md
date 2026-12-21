# Rabbit Replay — device test checklist

For the exact Phase 3.4 Android test steps, screenshots and expected strings, use
[`DEVICE_TEST_GUIDE_PHASE3_4.md`](DEVICE_TEST_GUIDE_PHASE3_4.md). This file is the shorter
regression checklist.

What the automated checks prove: `.rbr` write/read/checksum, damage and truncation rejection,
partial recovery, recorder ordering and limits, player seeking/stepping/speed, library import
rules, project editor, camera math, unavailable-runtime behaviour, numbered chat export
joining, manifest/UUID checks and bundled-pack equality. All of that runs on the JVM (unit
tests) and Node, and compiles into the debug APK.

What they do **not** prove: any real in-game recording or playback, because no native
ReplayCore hook exists in this build. No Phase 3.4 Android or Minecraft test has been run yet.

## A. Studio, library and editor (can be tested on this build)

- [ ] Open Mod Menu → Tools → Rabbit Replay. Toggle on: the floating Replay button appears.
- [ ] Tap the floating button: Rabbit Replay Studio opens.
- [ ] Engine card shows "In-game record and playback: Not available" and explains the missing
      native ReplayCore hook. "Arm recording" is disabled.
- [ ] Recorder status card shows: Bedrock version check, Script API recorder, active recording
      ("Unknown (no live link)"), recorded events, recording duration and the partial-data
      warning. Event count and duration come from the last imported trace, not from a live link.
- [ ] Mod Menu → Replay shows the same status panel in the Flarial-style sidebar section; all
      existing sections (Modules, HUD Editor, Customize) still open and keep their settings.
- [ ] Mod Menu → Replay → "Open Rabbit Replay Studio" opens the Studio. "Install or export
      behavior pack" either installs into `development_behavior_packs` or writes and shares
      `RabbitReplayRecorder.mcpack`; the result message shows which happened.
- [ ] With Minecraft 1.21.60+ installed/selected, the version check says Supported. With an
      older version it says Not supported. With no selected version it says unknown.
- [ ] Studio → "Import replay" accepts a `.rbrtrace` file and text files. A `.txt` file whose
      content starts with `RBR|` chat lines or an RBRTRACE1 header is imported as a trace. A
      plain notes `.txt` is rejected as unsupported. Studio → "Paste chat export" converts
      pasted `RBR|` / `RBR+|` lines into a `.rbr` in the library.
- [ ] "Add-on install and export help" shows the install and export steps.
- [ ] Engine card text also shows the verified preloader probe result. Inside the game process
      with hook rules loaded it should say "Verified preloader hooks are active: pause menu, HUD
      screen and menu visibility." and still say no verified hook exists for player, entity,
      block, camera or tick data. If the preloader is not loaded it should say the hooks are
      not installed. Record/play controls must stay disabled in both cases.
- [ ] Import a `.flrreplay` file from Downloads: it appears in the library with the opaque note.
      "Open editor" shows the opaque-format message; no play controls appear.
- [ ] Import the same file again: it is stored as `name (1).flrreplay`; the first file is intact.
- [ ] Import a non-replay file (e.g. a `.txt` with no `RBR|` lines): an "Unsupported replay
      file" message appears.
- [ ] Delete a replay: it leaves the list; files outside the library are unaffected.
- [ ] Open a valid `.rbr`: duration, event count and checkpoint count show; the editor appears.
- [ ] Import a damaged `.rbr` (truncate a copy): "This .rbr file is damaged: ..." is shown.
- [ ] Scrub the timeline: the camera preview dot and pose readout move.
- [ ] Add a keyframe, edit it, change easing, remove it, Undo, Redo.
- [ ] Save project; close and reopen the clip: keyframes are restored.
- [ ] Background the app or kill it while a `.rbr.partial` copy exists in the library, reopen
      Studio, use "Recover incomplete recordings": the result message appears.

## C. Add-on recorder and `.rbrtrace` import (Phase 3)

The Node harness (`node tools/replay-addon/test_main.mjs`) runs the real `main.js` with a
mock `@minecraft/server` 1.17.0. It checks the glue and edge cases, but it is **not** a
Minecraft test. The items below still need a real device.

- [ ] Install `tools/replay-addon/rabbit_replay_bp` in a Minecraft Bedrock 1.21.60+ world with
      cheats on.
- [ ] `/scriptevent rbr:help` lists the commands.
- [ ] `/scriptevent rbr:start`: chat shows the started message; move, look, break and place a
      block, and let a mob spawn near you.
- [ ] `/scriptevent rbr:status`: shows state, player, event count and size.
- [ ] `/scriptevent rbr:stop`: chat shows the stopped message with event count.
- [ ] `/scriptevent rbr:export`: chat shows numbered `RBR|1/N|...` and `RBR+|2/N|...`
      lines ending with `RBR|END`. The last message counts `RBR|` lines and `RBR+|` lines
      separately; `RBR|END` is not counted as a chunk.
- [ ] `/scriptevent rbr:export 1 2`: chat shows only chunks 1 and 2, no `RBR|END`, and a
      message with the next range. Running the suggested next range prints the rest and joins
      to the saved trace. Missing chunks, exact duplicate pages, out-of-order pages and
      damaged chunk data behave as listed in the Phase 3.4 guide (E11-E14).
- [ ] Change the weather (e.g. `/weather rain`) while recording: the trace contains a
      `weather` event with the new and previous weather for that dimension.
- [ ] Copy all `RBR|` and `RBR+|` lines into `test.rbrtrace`, then import it in Rabbit
      Replay Studio. Also try pasting the lines with "Paste chat export". Both produce the
      same replay. The recorder status panel updates with the imported event count and duration.
- [ ] Spawn a mob within 64 blocks, start recording, then remove it (for example kill it and
      wait for it to despawn). The trace contains `entity_remove` with its id. Remove a mob
      far away or outside the loaded area: the trace does not contain it.
- [ ] The library shows `test.rbr`; the editor shows the event count, duration, and 0
      checkpoints. The header notes say the data is partial.
- [ ] Open `tools/replay-addon/sample_trace.rbrtrace` as a quick import check.
- [ ] Leave the world and rejoin: `/scriptevent rbr:status` still finds the saved trace (if it
      was under 400,000 characters).
- [ ] Confirm recording/playback buttons stay disabled: partial add-on data is not a full
      replay.

## B. Recording and playback (blocked in this build; run after a native hook exists)

- [ ] Arm recording, enter a world, confirm recording state comes from the runtime (not UI).
- [ ] Play, leave the world cleanly: `<name>.rbr` is created and `.partial` is gone.
- [ ] Kill the app mid-recording: reopen Studio, recover, check the saved events.
- [ ] Load the replay: a temporary replay world/session is created; the real save is unchanged.
- [ ] Play/pause, stop, step forward/back, scrub; backward seek restores a checkpoint and
      fast-forwards.
- [ ] Speeds 0.25x / 0.5x / 1x / 2x / 4x change elapsed time correctly.
- [ ] Capture camera input, move freely, release; verify player follow/teleport if supported.
- [ ] Apply keyframes with easing during playback; verify FOV and shortest-angle yaw.
- [ ] Export/copy a replay and confirm the original file checksum is unchanged.
