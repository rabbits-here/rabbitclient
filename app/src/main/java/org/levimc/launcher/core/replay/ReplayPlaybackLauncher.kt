package org.levimc.launcher.core.replay

import android.app.Activity
import android.content.Context
import android.widget.Toast
import com.google.gson.JsonParser
import org.levimc.launcher.core.content.FlatWorldGenerator
import org.levimc.launcher.core.versions.GameVersion
import org.levimc.launcher.util.LauncherStorage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Creates an isolated temporary local Bedrock world for a native replay and opens it through
 * Minecraft's local-world URI. No behavior pack, chat command or server change is used.
 */
object ReplayPlaybackLauncher {
    data class LaunchResult(val ok: Boolean, val message: String, val worldDir: File? = null)

    @JvmStatic
    fun launch(activity: Activity, clip: ReplayClip, version: GameVersion?): LaunchResult {
        if (version == null) return LaunchResult(false, "Select a Minecraft version before playing a replay.")
        val context = activity.applicationContext
        if (NativeReplayCore.available) {
            val snap = NativeReplayCore.snapshot()
            if (snap.inWorld) {
                return LaunchResult(false, "Exit your current world first. A replay needs a new isolated replay world and must not run inside a server world.")
            }
            if (snap.hooksInstalled && !snap.playbackHooks) {
                return LaunchResult(false, "Native ReplayCore playback hooks are not available for this build.")
            }
        }
        val gameData = LauncherStorage.getProfileGameDataDir(context, version.storageProfileId)
        val worldsDir = File(gameData, "minecraftWorlds")
        if (!worldsDir.isDirectory && !worldsDir.mkdirs() && !worldsDir.isDirectory) {
            return LaunchResult(false, "Could not create the worlds directory: ${worldsDir.absolutePath}")
        }
        val recording = try {
            ReplayFormat.readRecording(clip.file)
        } catch (error: Exception) {
            return LaunchResult(false, "Replay could not be read: ${error.message ?: error.javaClass.simpleName}")
        }
        val firstPose = firstPlayerPose(recording)
        if (firstPose == null) {
            return LaunchResult(false, "This replay has no player position samples. Native playback needs at least one PLAYER_STATE event.")
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val worldName = "Rabbit Replay $stamp"
        val spawnX = Math.floor(firstPose[0]).toInt()
        val spawnY = Math.max(4, Math.floor(firstPose[1]).toInt())
        val spawnZ = Math.floor(firstPose[2]).toInt()
        val worldDir = try {
            FlatWorldGenerator.generateFlatWorld(
                worldsDir, worldName, FlatWorldGenerator.getDefaultLayers(), 1, 2,
                spawnX, spawnY, spawnZ
            )
        } catch (error: Exception) {
            return LaunchResult(false, "Could not create temporary replay world: ${error.message ?: error.javaClass.simpleName}")
        }
        NativeReplayBoot.setPending(context, clip.file.absolutePath, worldDir.name)
        try {
            val intent = NativeReplayBoot.localWorldIntent(activity, worldDir.name)
            activity.startActivity(intent)
        } catch (error: Exception) {
            NativeReplayBoot.clearPending(context)
            return LaunchResult(false, "Could not launch Minecraft: ${error.message ?: error.javaClass.simpleName}")
        }
        return LaunchResult(
            true,
            "Temporary replay world '$worldName' created. Native playback starts when the world loads; open Rabbit's Replay menu for pause/seek/speed controls.",
            worldDir
        )
    }

    /** Returns the first PLAYER_STATE x/y/z, or null when the replay has no usable player pose. */
    private fun firstPlayerPose(recording: ReplayRecording): DoubleArray? {
        for (event in recording.events) {
            if (event.type != ReplayEventType.PLAYER_STATE) continue
            try {
                val payload = JsonParser.parseString(event.payload).asJsonObject
                val x = payload.get("x")?.asDouble ?: continue
                val y = payload.get("y")?.asDouble ?: continue
                val z = payload.get("z")?.asDouble ?: continue
                if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
                return doubleArrayOf(x, y, z)
            } catch (_: Exception) {
                // Try the next sample.
            }
        }
        return null
    }
}
