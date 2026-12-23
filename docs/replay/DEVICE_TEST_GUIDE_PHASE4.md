# Phase 4 real device test guide (recording and Script API playback)

Status: **UNTESTED on a real Android device and Minecraft.** No device, emulator, `adb` or
Minecraft runtime was available in the build environment. Run these checks on a real device
and record the results below. Use a **backed-up test world**; Script API playback edits the
current world and restores only tracked changes.

APK: `app/build/outputs/apk/debug/app-debug.apk` (see the final Phase 4 report for size and
SHA-256). Required: Android arm64 device, Minecraft Bedrock 1.21.60 or newer, cheats enabled.

## A. Recorder pack and real recording

1. Install the debug APK. Open **Mod Menu → Tools → Rabbit Replay**.
2. Confirm the Replay Studio opens and existing launcher features still work.
3. In the recorder card tap **Install or export behavior pack**. Expect either
   "Behavior pack installed to ..." or "Exported RabbitReplayRecorder.mcpack".
4. Create or copy a test world, enable **Rabbit Replay Recorder** in Behavior Packs and turn
   **Activate Cheats** on.
5. In chat run `/scriptevent rbr:start`. Expect `[Rabbit Replay] Recording started`.
6. Move, jump, sprint, break a block, place a block, let a nearby mob move or take damage, then
   run `/scriptevent rbr:stop`. Expect `Recording stopped: N events`.
7. Run `/scriptevent rbr:export`. Expect `RBR|` / `RBR+|` chat lines and `Export sent`.
8. Copy the lines to a `.rbrtrace` file, or use **Paste chat export** in Studio. Expect a
   library entry with event count and duration.
9. Open the recording in Studio. Scrub the timeline and tap **Preview play**. Expect the
   timeline and camera path to advance; pause/stop/step/speed must change the preview.
10. Add at least two camera keyframes with different positions and FOV. Save the project.

Result: `[ ] PASS  [ ] FAIL  [ ] UNTESTED` — notes:

## B. Playback pack build and install

11. In the playback section choose camera mode (`first_person`, `free`, `keyframes`, `off`)
    and a start time, then tap **Install / export playback pack**.
12. Expect either "Playback pack installed to ..." or "Exported RabbitReplayPlayer.mcpack".
    Confirm the pack is named **Rabbit Replay Player** with unique UUIDs.
13. In the test world enable **Rabbit Replay Player** in Behavior Packs. For manual control
    use a pack build with `autoPlay` off; with autoPlay on, playback starts at first spawn.

Result: `[ ] PASS  [ ] FAIL  [ ] UNTESTED` — notes:

## C. Real playback in Minecraft

14. In chat run `/scriptevent rbr:play`. Expect `Playback started: N events, ...`. Confirm:
    - the player teleports along the recorded path with rotation and jumping/movement flags,
    - recorded block break/place edits appear,
    - recorded nearby entities spawn, move and take damage/remove,
    - world time and weather changes appear when recorded,
    - in `free` or `keyframes` camera mode the free camera moves and FOV changes (keyframes mode).
15. Run `/scriptevent rbr:playinfo`. Expect state, position, duration, speed, events and camera.
16. Run `/scriptevent rbr:pause`, wait, `/scriptevent rbr:playinfo` (position stays). Run
    `/scriptevent rbr:resume`. Expect position continues.
17. Run `/scriptevent rbr:seek 1000`. Expect the player, blocks, entities and camera to jump to
    1000 ms and match that point. Seek backwards and confirm blocks/entities are restored then
    reapplied.
18. Run `/scriptevent rbr:speed 2`, then `0.5`, then `4`. Confirm motion changes speed but does
    not skip discrete block/entity events.
19. Run `/scriptevent rbr:camera first_person|free|keyframes|off`. Confirm the camera changes
    only to supported modes; no fake mode is reported.
20. Let playback reach the end. Expect `Playback finished at ...` and paused final state.
21. Run `/scriptevent rbr:stop`. Expect `Playback stopped...`; confirm tracked blocks, replay
    entities, movement/camera input, replay camera and world time are restored. Confirm input
    works again. Weather/other world state may stay changed (API limitation).

Result: `[ ] PASS  [ ] FAIL  [ ] UNTESTED` — notes:

## D. Failure and edge cases

22. Import a corrupt `.rbr`/`.rbrtrace` and a replay with no supported events. Expect a safe
    error or skipped-event count, never a crash.
23. Import a large recording (thousands of events) and build/play its pack. Expect success
    below the 12 MiB embedded data limit, or a clear "too large" message above it.
24. Install the pack again over an existing player pack. Expect atomic replace with no stale
    files and no leftover `.rabbit_replay_player.tmp-*` folders.
25. Leave and rejoin the world during playback. Expect playback stops safely and restores
    input when the owner leaves.

Result: `[ ] PASS  [ ] FAIL  [ ] UNTESTED` — notes:

## Device and result fields

- Device model / Android version:
- Minecraft Bedrock version:
- World backup taken: yes / no
- Tester / date:
- Native ReplayCore JNI: not available in this build; not tested and not claimed.

Known limitations: partial data only (no full world snapshot, no client-only effects, no native
hooks, no live launcher-to-Minecraft channel); playback runs in the current test world; weather
is not restored on stop; `.flrreplay` playback is not supported.
