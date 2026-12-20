package org.levimc.launcher.core.replay

import org.levimc.launcher.preloader.PreloaderInput

/**
 * Snapshot of the game state that the preloader can report with verified, source-backed hooks.
 * These are menu/HUD visibility flags only. They never contain world, player or camera data.
 */
data class ReplayHookSnapshot(
    val hooksInstalled: Boolean = false,
    val pauseMenuOpen: Boolean = false,
    val hudScreenOpen: Boolean = false,
    val showingMenu: Boolean = false
)

/** Reads the current preloader hook state. Inject a fake in tests. */
fun interface ReplayHookProbe {
    fun sample(): ReplayHookSnapshot
}

object ReplayHookProbes {
    const val UNVERIFIED_WORLD_DETAIL: String =
        "No verified hook exists for player position, entity state, block changes, camera control " +
            "or game ticks."

    /**
     * Real preloader probe. It reads only the menu and HUD hooks defined in
     * app/src/main/cpp/preloader/src/pl/runtime/GameHooks.cpp. If the native library is not
     * loaded, the probe reports that the hooks are not installed.
     */
    @JvmField
    val PRELOADER: ReplayHookProbe = ReplayHookProbe {
        try {
            ReplayHookSnapshot(
                hooksInstalled = PreloaderInput.areGameHooksInstalled(),
                pauseMenuOpen = PreloaderInput.isPauseMenuOpen(),
                hudScreenOpen = PreloaderInput.isHudScreenOpen(),
                showingMenu = PreloaderInput.isShowingMenu()
            )
        } catch (error: Throwable) {
            ReplayHookSnapshot()
        }
    }

    /** Builds an honest, human-readable status line for the given snapshot. */
    @JvmStatic
    fun describe(snapshot: ReplayHookSnapshot): String {
        val prefix =
            if (snapshot.hooksInstalled) {
                "Verified preloader hooks are active: pause menu, HUD screen and menu visibility."
            } else {
                "Verified preloader hooks are not installed in this process."
            }
        return "$prefix $UNVERIFIED_WORLD_DETAIL"
    }
}
