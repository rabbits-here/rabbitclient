# Rabbit Replay — Phase 2 native runtime investigation

Date: 2026-12-20. Branch: `feat/rabbit-replay-core` (not merged into `main`).
Rules followed: no disassembly or reverse-engineering of proprietary binaries, no invented JNI
functions, no changes to `WorldSession`, no changes to existing Minecraft integration.

## 1. Verified hooks in this repository

Source of truth: `app/src/main/cpp/preloader`.

| Hook | Where | Verified data | Can feed Replay? |
|---|---|---|---|
| Pause menu open / destructor | `GameHooks.cpp`, signatures in `resources/preloader/preloader_signature_rules_source.json` | `IsPauseMenuOpen()`, `IsShowingMenu()` | No. UI visibility only. |
| HUD screen open / destructor | `GameHooks.cpp` | `IsHudScreenOpen()`, `IsShowingMenu()` | No. UI visibility only. |
| `ClientInstance::isShowingMenu` (signature or vtable slot 150/151) | `GameHooks.cpp` | `IsShowingMenu()` | No. UI visibility only. |
| All configured hooks installed? | **Added this phase**: `AreGameHooksInstalled()` in `GameHooks.cpp` | true only when every configured hook installed | Status reporting only. |
| Touch / key / text / mouse / document input | `InputBridge.cpp`, `InputJni.cpp` | input events sent by the Android view | No. No game state. |
| Mod menu / HUD draw bridge | `ModMenuBridge.cpp`, `ExternalModBridgeJni.cpp` | module list, config, 2D draw commands, buttons, fonts, images | No. 2D overlay only. |

Signature rules checked:
- Bundled copy and upstream `LiteLDev/LeviLauncher-Android` `resources/preloader/preloader_signature_rules_source.json`
  (revision 7) contain only `pauseMenuDtorSig`, `pauseMenuOpenSig`, `hudScreenDtorSig`,
  `hudScreenOpenSig`, `isShowingMenuSig` / `isShowingMenuVtableIndex`.
- No rule exists for player, entity, block, camera or tick hooks.

Public upstream SDK checked: `LiteLDev/preloader-android` `include/pl` has only `Config.hpp`,
`Export.hpp`, `Input.hpp`, `Logger.hpp`, `Mod.hpp`, `ModMenu.hpp`, `ModMenuConfig.hpp`,
`Platform.hpp`, `memory/{Hook,Patch,Signature,Vtable}.hpp`. The Mod API docs describe lifecycle
(`load/enable/disable/unload`), logger and mod paths. No world, entity, block, camera or tick API.

## 2. `libgxcore.so` and `libinbuiltmods.so`

| Binary | Status | Evidence |
|---|---|---|
| `libgxcore.so` | Closed prebuilt, no source in this repository. | Upstream `e2e/README.md`: "`libgxcore.so` is a closed prebuilt." `GamePackageManager.kt` loads it as a bundled launcher library. |
| `libinbuiltmods.so` | Prebuilt, no source in this repository. | `HotbarSlotMod.java` comment: "Rebuild libinbuiltmods.so together with the launcher changes." Java side exposes FPS, gyro, hotbar slot, auto-sprint, zoom, snap-look, input and item counts. |

I did not disassemble, scan or patch these binaries. They have no published API for replay
events or camera control. A new hook inside them needs their source or a written interface from
their authors. No such interface was found.

## 3. Requested hook map

| Needed hook | Verified hook found? | Result |
|---|---|---|
| Player position and rotation | **No** | Recording and playback stay disabled. |
| Entity movement and state | **No** | Recording and playback stay disabled. |
| Block / world changes | **No** | Recording and playback stay disabled. |
| Camera state (pose, FOV, input capture) | **No** | Camera editor stays local; no camera injection. |
| Game tick timestamps | **No** | Recorder uses a monotonic clock, but no game loop calls it. |

Why no signature hook was written for these: the game functions live in the proprietary
`libminecraftpe.so`. Their signatures and call layouts are not documented or authorised. Writing
one would mean reverse-engineering the game binary, which is against the task rules.

## 4. What changed in Phase 2

1. `GameHooks.h/.cpp`: new `AreGameHooksInstalled()` flag set only after all configured
   menu/HUD hooks install without error.
2. `InputJni.cpp`: new JNI `nativeAreGameHooksInstalled` on the existing `PreloaderInput` class.
   This exposes real preloader state. It is not a game hook.
3. `PreloaderInput.java`: safe wrapper `areGameHooksInstalled()` (returns false if the native
   library is not loaded).
4. `ReplayHookProbe.kt`: snapshot of the verified preloader state (`hooksInstalled`,
   `pauseMenuOpen`, `hudScreenOpen`, `showingMenu`) and an honest status text builder.
5. `ReplayRuntime.kt` / `ReplayModels.kt`: `ReplayRuntimeProvider.detect()` now reads that probe.
   `ReplayCapabilities.verifiedMenuHooks` reports the real result. Recording, playback and camera
   control stay `false` even when menu hooks are active.
6. `ReplayHookProbeTest.kt` and updated `ReplayRuntimeTest.kt`.

Not changed: `WorldSession`, native libs, any existing mod or game launch path.

Submodule note: `app/src/main/cpp/preloader` is the upstream submodule
`LiteLDev/preloader-android` (commit `cc08b40`). This branch has no push access to that
repository, so the preloader change is shipped as
[`patches/preloader-hook-state.patch`](patches/preloader-hook-state.patch). Apply it inside the
submodule with `git apply` before building if the submodule is clean. Without the patch the
Java wrapper catches `UnsatisfiedLinkError` and reports the hooks as not installed; nothing
crashes and replay stays unavailable.

Phase 3.3 check (2026-12-21): the local submodule working tree already has that exact patch
applied (three files, +18 lines, byte-identical to the patch file). Keep it; do not reset the
submodule and do not commit the submodule pointer. See
[`PHASE3_DATA_SOURCE.md`](PHASE3_DATA_SOURCE.md) section 14.1.

## 5. Temporary replay world and camera injection

- `WorldSession` is an offline save editor. It refuses to run while the game is running and
  writes directly to save data. It is not a live world API and was not used or changed.
- A temporary replay world needs: world/session start and exit control, chunk and block read and
  write, entity create/update/remove, player state/inventory/abilities, and a separate save slot.
  None of these exist in the preloader or the public SDK.
- Camera injection needs a per-frame or per-tick hook and access to the active camera object or
  view matrix. Only a 2D HUD draw overlay exists. That cannot move the 3D camera.
- Decision: do not implement. The `ReplayRuntime` contract stays in place for a future backend.

## 6. Status of Phase 2 tasks

| # | Task | Status |
|---|---|---|
| 1 | Investigate preloader source and hooks | Done — see section 1. |
| 2 | Legitimate source / interface for `libgxcore.so`, `libinbuiltmods.so` | No source or public interface found. Needs upstream authors. |
| 3 | Identify safe hooks for player, entity, block, camera, tick | None exist. |
| 4 | Native event adapter only where verified hooks exist | No verified world hooks, so no world adapter. Verified menu/HUD state is exposed as a status probe only. |
| 5 | Connect adapter to `ReplayRecorder` / `ReplayPlayer` | Not possible without a verified event source. Recorder and player remain tested against their contracts. |
| 6 | Real recording and playback with lifecycle | Blocked (no hook). No fake recording or playback. |
| 7 | Temporary replay world and camera injection | Investigated; blocked. |
| 8 | Integration tests and device tests | Unit tests added and pass. No device test run: no ARM64 device or emulator with Minecraft in this environment. |
| 9 | Unsupported features stay visibly disabled | Kept. Runtime is still `UNAVAILABLE`; controls stay disabled with a reason. |
| 10 | Preserve existing Minecraft integration | No existing files outside the preloader hook state, Replay module and bridge were changed. |

## 7. Build and test results

Command: `./gradlew testDebugUnitTest assembleDebug --no-daemon -x uploadCrashlyticsMappingFileDebug`

- Result: **BUILD SUCCESSFUL** (149 tasks).
- Unit tests: **301 tests, 0 failures, 0 errors** (5 new tests in `ReplayHookProbeTest`).
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (31,681,324 bytes).
- Built `libpreloader.so` exports `Java_org_levimc_launcher_preloader_PreloaderInput_nativeAreGameHooksInstalled`.
- Device tests: **not run**. No ARM64 device or emulator with Minecraft is available here.

## 8. What unlocks the next phase

1. From the `libgxcore.so` / `libinbuiltmods.so` authors: source, or a written and versioned
   interface for world lifecycle, player/entity/block/camera events.
2. Or a documented game hook surface with permitted signatures for supported Minecraft versions.
3. A physical ARM64 device with a pinned Minecraft version to verify hooks before enabling any
   control.
