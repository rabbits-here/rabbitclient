# Rabbit Replay Phase 3.4 — manual Android device test guide

This is the exact on-device test plan for the Phase 3.4 build. Automated checks run on the JVM
and Node only. **No item in this guide was run on a real Android device or inside Minecraft for
Phase 3.4.** Treat every checkpoint below as unverified until a tester records the result and
screenshot.

## 0. How to record results

For each checkpoint, record:

| Column | Meaning |
|---|---|
| ID | Checkpoint ID from this guide (for example `D3`) |
| Device / Android | Model, Android version, API level |
| Minecraft | Version shown in Minecraft, for example `1.21.60` |
| Result | `PASS`, `FAIL` or `BLOCKED` |
| Screenshot | File name, for example `s34_D3_mcpack_share.png` |
| Notes | Actual message / logcat line if it differs from expected |

Screenshot command (while the screen is visible):

```bash
adb exec-out screencap -p > s34_<ID>_<short-name>.png
```

Useful logs:

```bash
adb logcat -d | grep -E "Rabbit|levimc|replay|AndroidRuntime" > s34_logcat.txt
```

Keep screenshots and logs in a local folder (do not commit device screenshots unless the
reviewer asks). Expected strings below are the exact English strings in the APK unless marked
“contains”.

## 1. Build and install

1. Build the debug APK from the project root:
   `./gradlew testDebugUnitTest assembleDebug --no-daemon -x uploadCrashlyticsMappingFileDebug`
2. Confirm `app/build/outputs/apk/debug/app-debug.apk` exists and its size matches the report.
3. Install it on an ARM64 Android device:
   `adb install -r app/build/outputs/apk/debug/app-debug.apk`
4. Install Minecraft Bedrock **1.21.60 or newer** on the same device. Sign in and keep a test
   world with cheats available.

Record the Android version/API level. Test D-series storage checks on at least Android 11+
(scoped storage) and, if available, Android 9/10 (API 28/29). The app targets API 35,
minimum API 28, and declares no broad storage permissions.

## 2. A-series: launch, Flarial integration, existing modules

| ID | Action | Expected result | Screenshot |
|---|---|---|---|
| A1 | Open Rabbit Client. Wait for the version list. Confirm the selected Minecraft version shows `1.21.60` or newer in the version selector. | App opens without crash. | `s34_A1_launcher_home.png` |
| A2 | Tap Launch Minecraft. Wait until the world list appears, enter the test world, then leave it. | Minecraft starts and world loads normally; launcher overlay appears as before. | `s34_A2_minecraft_running.png` |
| A3 | While in the world, open the Flarial-style Mod Menu. Open **Modules**, toggle one existing inbuilt module on and off, open its config, then close the config. | Module cards render, toggle works, config opens and changes apply. | `s34_A3_mod_menu_modules.png` |
| A4 | Open **HUD Editor**. Drag the tool window by its handle. Save and exit. Open **Customize** and change one palette or radius setting. | HUD tool drags and exits; settings change existing UI. No crash. | `s34_A4_hud_customize.png` |
| A5 | Open **Modules → Tools → Rabbit Replay**, toggle it on. Tap the floating Rabbit button. | Floating Rabbit Replay button appears; tapping opens Rabbit Replay Studio. | `s34_A5_tool_studio.png` |

## 3. B-series: Bedrock version compatibility

| ID | Action | Expected result | Screenshot |
|---|---|---|---|
| B1 | In Studio, read **Bedrock version check** while the selected version is `1.21.60` or newer (for example `1.21.60`, `1.21.70`, `1.21.130`). | Shows `Supported: <version> (@minecraft/server 1.17.0)` in the accent color. Mod Menu → Replay shows the same value. | `s34_B1_supported.png` |
| B2 | Select a custom/installed version older than `1.21.60`, if available (for example `1.21.50`). Open Studio and Replay section. | Shows `Not supported: 1.21.50 (needs 1.21.60 or newer)` in red in Studio. | `s34_B2_unsupported.png` |
| B3 | With no selected version or a version named `Unknown version` (fresh profile), open Studio and Replay section. | Shows `Minecraft version unknown (needs 1.21.60 or newer)`. It must not say Supported. | `s34_B3_unknown.png` |
| B4 | Confirm the add-on manifest in a zip viewer says `"min_engine_version": [1, 21, 60]` and dependency `@minecraft/server` `"1.17.0"`. | Matches exactly. | `s34_B4_manifest.png` |

## 4. C-series: Mod Menu Replay section, touch, rendering, lifecycle

| ID | Action | Expected result | Screenshot |
|---|---|---|---|
| C1 | Open Mod Menu. Tap **Replay** in the sidebar. | Right pane shows **Recorder status** card with Bedrock version check, Script API recorder, Active recording (`Unknown (no live link)`), Recorded events, Recording duration, and the red partial-data warning. No fake live counter is shown. | `s34_C1_replay_section.png` |
| C2 | On first install (no imported trace yet), read the status card. | Script API recorder shows `Bedrock Script API add-on (@minecraft/server 1.17.0)`. Recorded events shows `No imported trace`. Duration shows `—`. | `s34_C2_empty_state.png` |
| C3 | Put one finger on the Replay panel and swipe up and down through the cards. | Panel scrolls smoothly from the status card to the two action buttons and back. Touches do not drag/resize the whole Mod Menu window. | `s34_C3_scroll.png` |
| C4 | Scroll to the bottom. Tap the Replay sidebar item again. | Re-render keeps the scroll position (it does not jump to the top). | `s34_C4_scroll_keep.png` |
| C5 | Tap **Open Rabbit Replay Studio**, press Back, reopen Mod Menu. | Studio opens. Mod Menu was hidden while Studio was open and reappears on the last section (**Replay**) without a stale window over Studio. | `s34_C5_open_studio.png` |
| C6 | Toggle compact mode in Customize, then Replay. Rotate the device or resize the window with the corner handle. | Sidebar collapses to icon navigation; Replay icon is visible and highlighted when selected. Cards fit the width and remain scrollable. No clipped buttons. | `s34_C6_compact_replay.png` |
| C7 | While on Replay, press Home / lock the screen, then return to Rabbit Client and reopen Mod Menu. | No crash. Replay section still renders current saved state. | `s34_C7_resume.png` |
| C8 | Open Studio while Replay is selected, then immediately press Back twice. | No crash or freeze during the transition. | `s34_C8_back.png` |
| C9 | Change the theme palette or radius in Customize, then open Replay again. | Replay cards use the new theme colors/radius and remain readable in light and dark mode. | `s34_C9_theme_replay.png` |
| C10 | Double-tap **Install or export behavior pack** quickly. | Only one export runs. Button dims while busy. One toast/chooser appears; no crash or duplicated chooser. | `s34_C10_pack_doubletap.png` |

## 5. D-series: behavior-pack export, sharing and scoped storage

| ID | Action | Expected result | Screenshot |
|---|---|---|---|
| D1 | In Mod Menu → Replay, tap **Install or export behavior pack** (or use Studio). On Android 11+, expect the fallback path unless the pack folder is writable. | A toast appears: either `Behavior pack installed to ...` or `Could not write into Minecraft's data folder. Exported RabbitReplayRecorder.mcpack. ...`. No broad storage permission dialog appears. | `s34_D1_pack_result.png` |
| D2 | If the Android share sheet opens, inspect it. | Sheet title is `Open or copy behavior pack`; the file is `RabbitReplayRecorder.mcpack` (type `application/octet-stream`). Minecraft and/or Files/archiver apps are offered. No “Permission denied” for the receiving app. | `s34_D2_share_sheet.png` |
| D3 | Inspect the exported file with a file manager or `adb shell run-as <applicationId> ls -l files/replay-addon` / `adb shell ls -l /storage/emulated/0/Android/data/<applicationId>/files/replay-addon`. | `RabbitReplayRecorder.mcpack` exists and is non-empty. No leftover `.RabbitReplayRecorder.mcpack.tmp`. | `s34_D3_export_file.png` |
| D4 | Copy the `.mcpack` to a PC or open it as a ZIP. Check the root entries. | Root entries are exactly `manifest.json`, `scripts/main.js`, `scripts/trace.js`. `manifest.json` is directly at the ZIP root, not inside a wrapper folder. | `s34_D4_zip_root.png` |
| D5 | Open the `.mcpack` with Minecraft via the chooser or a file manager (“Open with Minecraft”). | Minecraft opens, imports the pack, and shows a successful import message. | `s34_D5_mc_import.png` |
| D6 | In Minecraft, edit the test world → Behavior Packs → My Packs. | `Rabbit Replay Recorder` version `1.0.0` appears. No “requires newer version” or script dependency error. | `s34_D6_pack_enabled.png` |
| D7 | On an Android 11+ device, check `/storage/emulated/0/Android/data/com.mojang.minecraftpe/...` access from Rabbit Client. | Rabbit Client does not crash and does not get raw access to another app’s `Android/data`. It settles on the exported `.mcpack` path. Do not grant `MANAGE_EXTERNAL_STORAGE`. | `s34_D7_scoped_fallback.png` |
| D8 | Enable the pack for the world and turn **Activate Cheats** on. Leave and re-enter the world. | No content-log script error. If a content log appears, capture it. | `s34_D8_world_pack.png` |
| D9 | After a successful direct install (only possible where the folder is writable), check the destination folder has `manifest.json` and `scripts/`, and no `.rabbit_replay_bp.tmp-*` or `.old-*` staging residue remains. | Staging folders are gone; pack files are complete. | `s34_D9_direct_install.png` |
| D10 | Open Rabbit Replay Studio after export. Read the Script API recorder row. | It shows `Behavior pack saved: RabbitReplayRecorder.mcpack` under the recorder label. | `s34_D10_status_pack.png` |

## 6. E-series: Minecraft add-on, paged export, import

For E3-E10, record about 15-25 player block breaks/places so the trace is large enough to have
several chat chunks. Copy chat lines into a text file, or use Studio **Paste chat export**.

| ID | Action | Expected result | Screenshot |
|---|---|---|---|
| E1 | In Minecraft chat with cheats on: `/scriptevent rbr:help`. | Chat contains `[Rabbit Replay] Commands: /scriptevent rbr:start | stop | status | export [start] [end] | clear`. | `s34_E1_help.png` |
| E2 | Run `/scriptevent rbr:start`. Move, look around, break/place blocks, let a mob spawn near you and hit it. Change weather with `/weather rain`. Wait a few seconds. | Chat shows `[Rabbit Replay] Recording started for <player>. Sample every 2 ticks, max 6000 events.` No script error. | `s34_E2_started.png` |
| E3 | Run `/scriptevent rbr:status`. | Chat shows `[Rabbit Replay] Status: recording, player <player>, events <n>, chars <n>.` | `s34_E3_status.png` |
| E4 | Run `/scriptevent rbr:stop`. | Chat shows `Recording stopped: <n> events, <n> chars. Use /scriptevent rbr:export...` | `s34_E4_stopped.png` |
| E5 | Run `/scriptevent rbr:export`. Scroll through the output. | Trace lines use the numbered format `RBR|1/N|...`, `RBR+|2/N|...`, and end with `RBR|END`. No chat line contains a newline. The last message says `Export sent: <events> events in <chunks> chat chunks (... RBR| lines, ... RBR+| lines, followed by RBR|END). Copy every line...` | `s34_E5_export.png` |
| E6 | Run `/scriptevent rbr:export 1 2`. Copy those lines. Then run the next range shown in the last chat message (for example `rbr:export 3 N`). | First page contains chunks 1-2 only, no `RBR|END`, and says `Run /scriptevent rbr:export 3 N for the rest.` The last page includes `RBR|END` and the two pages join to the full trace. | `s34_E6_paged.png` |
| E7 | Try bad ranges: `/scriptevent rbr:export 0`, `/scriptevent rbr:export 3 2`, `/scriptevent rbr:export 999`, `/scriptevent rbr:export 1 2 3`. | Each sends the range usage message or `Export range starts after the last chunk (N).` No trace lines are printed. | `s34_E7_bad_range.png` |
| E8 | Save the copied lines as `test.rbrtrace` (including `RBR|END` optional) and import in Studio via **Import replay**. | Import succeeds; toast starts `Imported test.rbr`; no warnings. Library shows `test`. | `s34_E8_import_file.png` |
| E9 | Paste the same numbered lines into Studio → **Paste chat export** → **Import**. | Import succeeds as `chat-export.rbr`. The two imports have the same event count and duration. | `s34_E9_paste.png` |
| E10 | Open the imported replay, then close Studio. Check Mod Menu → Replay and Studio recorder status. | Recorded events equals the imported event count. Duration equals the last event time. Last imported trace shows the `.rbr` name. Active recording still shows `Unknown (no live link)`. Last trace shows `Last imported trace was still recording.` if no stop note, or `ended cleanly.` if stopped/limit. Partial-data warning is still visible. | `s34_E10_status_updated.png` |
| E11 | Export only chunks 1-2, paste only those lines into Studio. | Import fails with a message containing `Chat export is missing chunk(s): 3-<N>` (for example `3-4`). No corrupt replay is added to the library. | `s34_E11_missing_chunks.png` |
| E12 | Paste page 1 twice, then the rest of the pages. | Import succeeds; exact duplicate chunks are ignored; event count matches the single export. | `s34_E12_duplicate_page.png` |
| E13 | Paste the last page first, then page 1. | Import succeeds; numbered chunks are sorted by number. | `s34_E13_out_of_order.png` |
| E14 | Change one character in one copied chunk so the JSON is damaged, then paste all chunks. Repeat with a damaged event line in a raw `.rbrtrace`. | If the header or chunk framing is damaged, import fails with an error (`Add-on trace ...`). If only one event line inside a raw trace is damaged, import succeeds but the toast has a second line starting `Warnings:` that names the skipped line. It must not silently import a shortened trace with no warning. | `s34_E14_damaged.png` |
| E15 | Save the copied chat lines as `test.txt` (not `.rbrtrace`) and import with **Import replay**. | Because the content starts with chat `RBR|` lines, Studio imports it as an add-on trace (`test.rbr`), not as an unsupported file. | `s34_E15_txt_chat.png` |
| E16 | Open `tools/replay-addon/sample_trace.rbrtrace` (legacy unnumbered trace) and import it. | Import still succeeds; library shows `sample_trace`. | `s34_E16_legacy_trace.png` |
| E17 | Import a random text file that has no `RBR|` lines and no RBRTRACE1 header (for example `notes.txt`). | Toast: `Import failed: Unsupported replay file. Select .flrreplay, .rbr or .rbrtrace`. Library is unchanged. | `s34_E17_not_trace.png` |
| E18 | Record and stop twice with the same display name/import same file twice. | Second entry is saved as `name (1).rbr`; the original is intact. | `s34_E18_unique_name.png` |
| E19 | Run `/scriptevent rbr:clear`, then `/scriptevent rbr:status`, `/scriptevent rbr:export`. | `Trace cleared.`, then `Status: idle, no trace in memory.`, then `No trace to export. Record first with /scriptevent rbr:start.` | `s34_E19_clear.png` |
| E20 | Start a recording, then leave the world without running stop. Re-enter the world and run `/scriptevent rbr:status` and `/scriptevent rbr:export`. | The playerLeave handler stops and saves the trace. If it was under 400,000 chars, status and export find the saved trace; if too large, chat warned during save. | `s34_E20_rejoin.png` |

## 7. F-series: Studio import/error and editor regression

| ID | Action | Expected result | Screenshot |
|---|---|---|---|
| F1 | Import a `.flrreplay` file from Downloads. | Library shows it with the opaque note. Open editor shows the opaque message; no play controls appear. | `s34_F1_flrreplay.png` |
| F2 | Import a truncated/corrupt `.rbr` copy. | Opening it shows `This .rbr file is damaged: ...`. No crash. | `s34_F2_damaged_rbr.png` |
| F3 | Import an empty file named `empty.rbrtrace`. | Import failed with `Add-on trace is empty`. Nothing is added. | `s34_F3_empty_trace.png` |
| F4 | Open a valid imported `.rbr`. Scrub the timeline. Add a keyframe, edit it, change easing, remove it, Undo, Redo, Save project. Close and reopen. | Editor metadata shows event count and 0 checkpoints. Keyframes persist; original `.rbr` is unchanged. | `s34_F4_editor.png` |
| F5 | Confirm `Arm recording`, Play/Stop/Step/speed controls remain disabled in Studio. | They are dimmed/disabled; no fake recording, playback or camera injection occurs. | `s34_F5_disabled_controls.png` |

## 8. G-series: honest status and safety

| ID | Action | Expected result | Screenshot |
|---|---|---|---|
| G1 | Trigger a recording start/stop in Minecraft, then open Rabbit Replay Studio without importing. | Status does not claim live recording. Active recording stays `Unknown (no live link)`; event count/duration still show the last imported trace (or none). | `s34_G1_no_live_link.png` |
| G2 | Check the partial-data warning in both Studio and Mod Menu Replay. | Contains `Partial data only: sampled player pose every 2 ticks... No world snapshot, no FOV, no camera state... Playback stays disabled.` Always visible. | `s34_G2_partial_warning.png` |
| G3 | Check all Rabbit Replay UI buttons and controls: paste, import, install/export, help, open Studio, editor keyframe/save. | Each button performs a real action or is explicitly disabled with a reason. No button fakes recording, playback or camera control. | `s34_G3_buttons.png` |
| G4 | Confirm no new storage permission prompt appears and no `MANAGE_EXTERNAL_STORAGE` is granted. | App works through app-specific storage, FileProvider sharing and SAF picker. | `s34_G4_permissions.png` |

## 9. Result summary template

Copy this table into the test report and fill every row:

| Area | Checkpoints | Passed | Failed | Blocked | Notes |
|---|---|---|---|---|---|
| Launch / Flarial / modules | A1-A5 | | | | |
| Compatibility | B1-B4 | | | | |
| Mod Menu Replay | C1-C10 | | | | |
| Pack export / share / scoped storage | D1-D10 | | | | |
| Add-on runtime / export / import | E1-E20 | | | | |
| Studio import / editor | F1-F5 | | | | |
| Honest status / safety | G1-G4 | | | | |

## 10. Known blockers before device testing

- Native in-game recording, playback and camera injection are still **blocked**. No native
  ReplayCore hook exists in this build. Studio record/play controls must stay disabled.
- `.flrreplay` remains import-only and opaque.
- Real Minecraft behavior-pack import, script loading, chat copy and Android storage behavior
  are **unverified** until this guide is run on a device.
- The preloader submodule stays locally modified with the patch in
  `docs/replay/patches/preloader-hook-state.patch`; do not reset it.
