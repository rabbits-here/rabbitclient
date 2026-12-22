# Rabbit Replay Phase 3.7 — real Android + Minecraft validation guide

This is the on-device test plan for commit
`0a578e3ae10240144fc3f57019e00cb515838689` on `feat/rabbit-replay-core`.
**No Android device, emulator or Minecraft runtime was available while this guide was
prepared.** Every checkpoint below is `UNTESTED` until a tester runs it and records real
results, logs and screenshots. Do not mark a check as passed without running it.

## 0. Testing build

- APK: `app/build/outputs/apk/debug/app-debug.apk`
- Size: `31,752,675` bytes
- SHA-256: `95a4d62e8ac55ee8aaaa2a7c55eeacf8fec94f08ae260f5403c1c31ce0c06f56`
- Application ID: `org.rabbit.client`
- Git commit: `0a578e3ae10240144fc3f57019e00cb515838689`
- Minimum Android: API 28 (Android 9). Target: API 35.
- Do not rebuild or change the APK during the run unless the report says so. If it is
  rebuilt, record the new size and SHA-256.

## 1. Record device and environment first

Fill this table before testing anything:

| Field | Actual value |
|---|---|
| Tester | |
| Date / time / timezone | |
| Device model | |
| Android version / API level | |
| Build fingerprint | |
| Minecraft package (`com.mojang.minecraftpe` or preview) | |
| Minecraft version name / version code | |
| Rabbit Client APK SHA-256 | |
| Test world name | |
| World backup made first? | yes / no |
| Other Minecraft or launcher data touched? | no (expected) |

Collect the environment with:

```bash
adb devices -l
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb shell getprop ro.build.fingerprint
adb shell dumpsys package com.mojang.minecraftpe | grep -E "versionName|versionCode"
sha256sum app/build/outputs/apk/debug/app-debug.apk
```

Install the build (do not use `-g`; the app does not request broad storage access):

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant org.rabbit.client android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb logcat -c
adb logcat > phase37_logcat.txt
```

Keep that logcat command running in a second terminal during the tests. Stop it with
Ctrl+C when done. Capture a screenshot for each checkpoint:

```bash
adb exec-out screencap -p > phase37_<ID>_<short-name>.png
```

Use IDs such as `phase37_1.1_launcher.png`. Expected English strings below are exact
unless marked "contains". Keep screenshots and logs on the tester's machine. Do not commit
device screenshots or logs unless a reviewer asks.

## 2. Test 1 — APK, launch and existing launcher features

| ID | Action | Expected result | Result (`PASS`/`FAIL`/`BLOCKED`) | Screenshot / note |
|---|---|---|---|---|
| 1.1 | Open Rabbit Client. | App starts without crash. Version list loads. | | |
| 1.2 | Select a Minecraft Bedrock 1.21.60+ version. Tap Launch Minecraft and enter the test world. | Minecraft starts normally through the existing launcher path. The overlay/mod menu still works as before. | | |
| 1.3 | Open the Flarial-style Mod Menu → **Modules**. Toggle one existing inbuilt module on and off. Open its config and change one setting. | Module cards render, toggle and config still work. | | |
| 1.4 | Open **HUD Editor**, drag the tool window, save and exit. Open **Customize**, change one theme or radius setting. | HUD editor and customization still work. No crash. | | |
| 1.5 | Open **Modules → Tools → Rabbit Replay**. Toggle it on. Tap the floating Replay button. | Floating button appears; tapping opens Rabbit Replay Studio. | | |

## 3. Test 2 — Rabbit Replay Studio, `.mcpack` export and sharing

| ID | Action | Expected result | Result | Screenshot / note |
|---|---|---|---|---|
| 2.1 | In Studio, read **Bedrock version check**, recorder rows and the partial-data warning. | Version check matches the selected Minecraft version. Active recording says `Unknown (no live link)`. Partial-data warning is visible. | | |
| 2.2 | Tap **Install or export behavior pack** once. Record the exact toast message. | Either `Behavior pack installed to ...` or `Could not write into Minecraft's data folder. Exported RabbitReplayRecorder.mcpack. ...`. No broad storage permission prompt appears. | | |
| 2.3 | If the share sheet opens, inspect it. | Title is `Open or copy behavior pack`; file is `RabbitReplayRecorder.mcpack`; Minecraft is offered as a target (or record which targets exist). No `Permission denied` is shown. | | |
| 2.4 | Find the exported file. Try `adb shell ls -l /storage/emulated/0/Android/data/org.rabbit.client/files/replay-addon` and a file manager. | `RabbitReplayRecorder.mcpack` exists and is non-empty. No `.RabbitReplayRecorder.mcpack.tmp` remains. | | |
| 2.5 | Copy the `.mcpack` to a PC (or use the file manager/archiver) and inspect it as a ZIP. | Root entries are exactly `manifest.json`, `scripts/main.js`, `scripts/trace.js`. No wrapper folder. `manifest.json` has `format_version` 2, `min_engine_version` `[1, 21, 60]`, one data module, one script module and `@minecraft/server` `1.17.0`. | | |
| 2.6 | Verify sharing path A: share sheet → save/copy to Files or Downloads. | File is saved, still named `RabbitReplayRecorder.mcpack`, and has the same byte size as the exported file. | | |
| 2.7 | Verify sharing path B: open the exported `.mcpack` with Minecraft from the share sheet and from Files ("Open with Minecraft"). | Record which path works. Minecraft must import the pack and show its import result. If Minecraft is absent from the chooser, record `FAIL` and the available targets. | | |
| 2.8 | Repeat 2.2 quickly (double tap) and repeat the install/export three times. | Only one export runs per double tap. Repeated runs succeed. No stale `.tmp-*` or `.old-*` folders remain in `development_behavior_packs` if direct install worked. The `.mcpack` is replaced cleanly. | | |

## 4. Test 3 — Minecraft behavior pack and Script API recorder

Use a copy of a test world. Keep cheats enabled. If available, enable Minecraft's content
log and save it.

| ID | Action | Expected result | Result | Screenshot / note |
|---|---|---|---|---|
| 3.1 | Import `RabbitReplayRecorder.mcpack` into Minecraft (from Test 2). | Minecraft reports successful import. | | |
| 3.2 | Edit the test world → Behavior Packs → My Packs. Enable **Rabbit Replay Recorder** `1.0.0`. Turn **Activate Cheats** on. Leave and re-enter the world. | Pack appears and activates. No "requires newer version" or missing `@minecraft/server` error. No script error in the content log. | | |
| 3.3 | In chat run `/scriptevent rbr:help`. | Chat shows `[Rabbit Replay] Commands: /scriptevent rbr:start | stop | status | export [start] [end] | clear`. This proves Script API initialization. | | |
| 3.4 | Run `/scriptevent rbr:start`. Move, jump, look around, break a block and place a block. Wait a few seconds. | Chat shows `Recording started for <player>. Sample every 2 ticks, max 6000 events.` No script error. | | |
| 3.5 | Spawn or find a mob within 64 blocks (for example `/summon minecraft:zombie ~ ~ ~`), hit it and kill it. Change weather with `/weather rain`. | No script error. Events are recorded for later export. | | |
| 3.6 | Run `/scriptevent rbr:status`. | Shows `Status: recording, player <player>, events <n>, chars <n>.` Event count is greater than 0. | | |
| 3.7 | Run `/scriptevent rbr:stop`. | Shows `Recording stopped: <n> events, <n> chars. Use /scriptevent rbr:export...` | | |
| 3.8 | Run `/scriptevent rbr:export`. Record the chunk count and last chat line. | Output uses `RBR|1/N|...`, `RBR+|2/N|...` and ends with `RBR|END`. Last line starts `Export sent: <events> events in <chunks> chat chunks ...`. | | |
| 3.9 | Copy every `RBR|` and `RBR+|` line from chat into `test.rbrtrace` on the device or PC. | File contains the full numbered export. | | |
| 3.10 | Run `/scriptevent rbr:export 1 2`, then the next range shown in the last message. | Page 1 has chunks 1-2 only and no `RBR|END`. Last page has `RBR|END`. The pages contain the same total event/chunk data as 3.8. | | |

## 5. Test 4 — Rabbit Client trace import

| ID | Action | Expected result | Result | Screenshot / note |
|---|---|---|---|---|
| 4.1 | In Studio tap **Import replay** and choose `test.rbrtrace` (or a `.txt` containing the copied chat lines). | Toast starts `Imported test.rbr`. No warnings for a clean export. Library shows `test`. | | |
| 4.2 | Paste the same lines into **Paste chat export** → **Import**. | Toast starts `Imported chat-export.rbr`. Event count and duration match the file import. | | |
| 4.3 | Open the imported playback in the editor and read the header/status panel. | Event count equals the Minecraft export count. Duration matches the last event time. Header notes mention partial data. Status panel shows the last imported trace and the trace end state (`ended cleanly` if the stop note was recorded). Partial-data warning is still visible. | | |
| 4.4 | Check timestamps with the editor scrub/time readout or the status duration. Tick 20 at 20 TPS should equal 1000 ms. Record the first and last displayed time. | Times are ordered and plausible for the recorded duration. No event count mismatch. | | |
| 4.5 | Make a copy of the chat lines and delete one middle `RBR|...` line. Paste/import the copy. | Import fails with a message containing `Chat export is missing chunk(s): ...`. Library is unchanged. | | |
| 4.6 | Make a copy where one chunk's JSON is damaged or one duplicate chunk has different data. Paste/import it. | Header/chunk damage fails with an error. A damaged event line inside a raw trace imports with a toast second line starting `Warnings:` and names skipped lines. It never silently becomes a clean complete trace. | | |
| 4.7 | Paste pages out of order, and paste one page twice. | Import succeeds; chunks are sorted; exact duplicate chunks are ignored; event count matches the single export. | | |
| 4.8 | Import `tools/replay-addon/sample_trace.rbrtrace` and also a plain notes `.txt` with no `RBR|` lines. | Sample trace imports. Plain notes file fails with `Unsupported replay file. Select .flrreplay, .rbr or .rbrtrace`. | | |
| 4.9 | Import a `.flrreplay` file, then try to import the same file again. | First file appears with the opaque note and no play controls. Second file is named `name (1).flrreplay`; the first is intact. | | |
| 4.10 | Delete one imported replay from the library. | The entry disappears. Files outside the replay library are unaffected. | | |

## 6. Test 5 — Stability, lifecycle and regression

| ID | Action | Expected result | Result | Screenshot / note |
|---|---|---|---|---|
| 5.1 | In Studio and in the Mod Menu Replay section, rotate the device several times. Change window size if free-form is available. | Layout remains usable. No crash. Replay section scroll position is kept. Compact mode still shows the Replay navigation icon. | | |
| 5.2 | Open the SAF picker with **Import replay**, press Home, return to Rabbit Client, then cancel the picker with Back. Repeat twice quickly (double tap the Import button first). | Only one picker opens. Canceling returns to Studio with no crash and does not lock the Import button; it still works after cancel. | | |
| 5.3 | Start an import, then immediately press Back to close Studio before it finishes. Reopen Studio. | No crash or stale toast on another screen. Library contains either the complete import or nothing; no `.importing` partial file remains. | | |
| 5.4 | Background Rabbit Client for several minutes while on Studio and while on Mod Menu Replay; return. | State reloads correctly. No crash. Active recording still shows `Unknown (no live link)`. | | |
| 5.5 | Generate a large trace: record for at least 2 minutes with movement and block edits, or combine a long numbered export. Import it. Also try a trace larger than 4 MiB. | Normal large import succeeds with correct event count/duration. A trace over the 4 MiB character limit fails with `too large`; no corrupt replay is added. | | |
| 5.6 | Repeat pack install/export at least 5 times, including one run after killing Rabbit Client while an export is running. | Each run succeeds or falls back to `.mcpack` with a clear message. No stale staging or backup folder is left in the target folder. Existing `.rbr` library files stay unchanged. | | |
| 5.7 | Recheck existing launcher features: version selector, launch Minecraft, modules, HUD editor, Customize, news/download screens if used. | No regression from the Phase 3.6 replay changes. | | |
| 5.8 | Open Studio and confirm `Arm recording`, Play, Stop, Step and speed controls. | Controls stay disabled with the missing-native-hook explanation. No fake recording, playback, camera or FOV control appears. | | |

## 7. Logs and artifacts to attach

Collect these with the report:

- `phase37_logcat.txt` filtered for the run:
  `adb logcat -d | grep -E "Rabbit|org.rabbit.client|com.mojang.minecraftpe|rbr|replay|AndroidRuntime|Script" > phase37_logcat_filtered.txt`
- Screenshots named `phase37_<ID>_<short-name>.png` for every non-passing check and for key passes.
- MC content log file, if Minecraft produced one.
- Exported `RabbitReplayRecorder.mcpack` SHA-256 and a ZIP listing.
- Imported `test.rbrtrace` and `test.rbr` (or at least their sizes and event counts).
- `adb shell dumpsys package org.rabbit.client | grep -E "versionName|versionCode|permission"` output.
- If direct install worked, a directory listing of `development_behavior_packs/rabbit_replay_bp` and proof that no `.rabbit_replay_bp.tmp-*` or `.old-*` remains.

## 8. Result summary template

| Test | Checks | Passed | Failed | Blocked / untested | Notes |
|---|---|---|---|---|---|
| 1. APK and existing launcher | 1.1-1.5 | | | | |
| 2. Studio and `.mcpack` export/share | 2.1-2.8 | | | | |
| 3. Minecraft pack and Script API | 3.1-3.10 | | | | |
| 4. Trace import and library | 4.1-4.10 | | | | |
| 5. Stability and regression | 5.1-5.8 | | | | |

Overall conclusion (only after all rows have real device results):

- Device / Android:
- Minecraft version:
- Confirmed working paths:
- Confirmed failures:
- Untested items:
- Native playback / recording / camera status: still disabled in this build; do not
  re-enable or fake them during testing.

## 9. Rules and known limits

- This build does not contain a native Minecraft ReplayCore hook. Native recording,
  playback, FOV/camera injection and `.flrreplay` playback stay disabled. Never present a
  simulated state as real.
- Do not grant `MANAGE_EXTERNAL_STORAGE` or broad storage access to work around a failure.
  Record the failure and use the `.mcpack` export/share fallback.
- Back up the test world before enabling the pack. Do not overwrite Minecraft user data
  outside the app's own `rabbit_replay_bp` development pack folder.
- Do not reverse-engineer or modify proprietary Minecraft binaries.
- Do not merge the branch into `main`. The preloader submodule stays untouched.
- A passing Gradle build or JVM/Node test is not proof of real Minecraft behavior.
