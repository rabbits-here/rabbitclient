package org.levimc.launcher.core.replay

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences

/**
 * Persistent hand-off between Replay Studio (launcher process) and the in-game native
 * ReplayCore. The launcher prepares the pending recording path and temp world, then
 * MinecraftActivity lets the native core load it as soon as libminecraftpe is available.
 */
object NativeReplayBoot {
    private const val PREFS = "rabbit_replay_playback"
    private const val KEY_PENDING_REPLAY = "pending_replay_path"
    private const val KEY_WORLD = "pending_world_name"

    @JvmStatic
    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @JvmStatic
    fun setPending(context: Context, replayPath: String, worldName: String) {
        prefs(context).edit()
            .putString(KEY_PENDING_REPLAY, replayPath)
            .putString(KEY_WORLD, worldName)
            .apply()
    }

    @JvmStatic
    fun setWorldName(context: Context, worldName: String) {
        prefs(context).edit().putString(KEY_WORLD, worldName).apply()
    }

    @JvmStatic
    fun pendingReplay(context: Context): String? =
        prefs(context).getString(KEY_PENDING_REPLAY, null)?.takeIf { it.isNotBlank() }

    @JvmStatic
    fun clearPending(context: Context) {
        prefs(context).edit().remove(KEY_PENDING_REPLAY).remove(KEY_WORLD).apply()
    }

    /**
     * Called when MinecraftActivity resumes. Installs/verifies native hooks for the selected
     * version and, when a replay world was launched from Studio, prepares playback.
     */
    @JvmStatic
    fun onMinecraftStarted(context: Context, version: String?) {
        if (!NativeReplayCore.available) return
        val selected = version?.takeIf { it.isNotBlank() } ?: return
        val snap = NativeReplayCore.initialize(selected, false)
        if (!snap.hooksInstalled) return
        val pending = pendingReplay(context) ?: return
        val file = java.io.File(pending)
        if (file.isFile && NativeReplayCore.preparePlayback(file.absolutePath)) {
            clearPending(context)
        }
    }

    /** Returns the Minecraft deep-link intent that opens a local world folder. */
    @JvmStatic
    fun localWorldIntent(context: Context, worldName: String): Intent {
        val intent = Intent(context, org.levimc.launcher.ui.activities.IntentHandler::class.java)
        intent.action = Intent.ACTION_VIEW
        intent.data = org.levimc.launcher.util.MinecraftUriHandler.buildConnectLocalWorld(worldName)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
    }
}
