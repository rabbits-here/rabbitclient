# Rabbit Replay — device test checklist

What the automated checks prove: `.rbr` write/read/checksum, damage and truncation rejection,
partial recovery, recorder ordering and limits, player seeking/stepping/speed, library import
rules, project editor, camera math, and unavailable-runtime behaviour. All of that runs on the
JVM (unit tests) and compiles into the debug APK.

What they do **not** prove: any real in-game recording or playback, because no native
ReplayCore hook exists in this build.

## A. Studio, library and editor (can be tested on this build)

- [ ] Open Mod Menu → Tools → Rabbit Replay. Toggle on: the floating Replay button appears.
- [ ] Tap the floating button: Rabbit Replay Studio opens.
- [ ] Engine card shows "In-game record and playback: Not available" and explains the missing
      native ReplayCore hook. "Arm recording" is disabled.
- [ ] Engine card text also shows the verified preloader probe result. Inside the game process
      with hook rules loaded it should say "Verified preloader hooks are active: pause menu, HUD
      screen and menu visibility." and still say no verified hook exists for player, entity,
      block, camera or tick data. If the preloader is not loaded it should say the hooks are
      not installed. Record/play controls must stay disabled in both cases.
- [ ] Import a `.flrreplay` file from Downloads: it appears in the library with the opaque note.
      "Open editor" shows the opaque-format message; no play controls appear.
- [ ] Import the same file again: it is stored as `name (1).flrreplay`; the first file is intact.
- [ ] Import a non-replay file (e.g. `.txt`): an "Unsupported replay file" message appears.
- [ ] Delete a replay: it leaves the list; files outside the library are unaffected.
- [ ] Open a valid `.rbr`: duration, event count and checkpoint count show; the editor appears.
- [ ] Import a damaged `.rbr` (truncate a copy): "This .rbr file is damaged: ..." is shown.
- [ ] Scrub the timeline: the camera preview dot and pose readout move.
- [ ] Add a keyframe, edit it, change easing, remove it, Undo, Redo.
- [ ] Save project; close and reopen the clip: keyframes are restored.
- [ ] Background the app or kill it while a `.rbr.partial` copy exists in the library, reopen
      Studio, use "Recover incomplete recordings": the result message appears.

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
