package org.levimc.launcher.core.replay

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Installs or exports the bundled Rabbit Replay Recorder behavior pack.
 *
 * The pack files are real assets copied from `tools/replay-addon/rabbit_replay_bp`. Export
 * always works: it writes a valid `.mcpack` (zip) to the app's external files folder. Direct
 * install into Minecraft's `development_behavior_packs` folder is attempted only when that
 * folder already exists and is writable. If it is not, the user gets the `.mcpack` file.
 */
object ReplayAddonInstaller {
    const val ASSET_ROOT = "replay/rabbit_replay_bp"
    const val PACK_FOLDER = "rabbit_replay_bp"
    const val MCPACK_NAME = "RabbitReplayRecorder.mcpack"
    private val PACK_FILES = listOf("manifest.json", "scripts/main.js", "scripts/trace.js")

    data class InstallResult(
        val installed: Boolean,
        val directory: String?,
        val mcpack: File,
        val message: String
    )

    @JvmStatic
    fun exportedDirectory(context: Context): File =
        File(context.getExternalFilesDir("replay-addon") ?: File(context.filesDir, "replay-addon"), "")

    @JvmStatic
    @Throws(IOException::class)
    fun exportMcpack(context: Context): File {
        val directory = exportedDirectory(context)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create add-on export directory")
        }
        val target = File(directory, MCPACK_NAME)
        val temp = File(directory, ".$MCPACK_NAME.tmp")
        val assets = context.assets
        try {
            ZipOutputStream(FileOutputStream(temp)).use { zip ->
                for (relative in PACK_FILES) {
                    val bytes = assets.open("$ASSET_ROOT/$relative").use { it.readBytes() }
                    val entry = ZipEntry(relative)
                    entry.time = 0L
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            try {
                Files.move(
                    temp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (error: IOException) {
            throw error
        } finally {
            temp.delete()
        }
        return target
    }

    @JvmStatic
    fun installOrExport(context: Context): InstallResult {
        val mcpack = exportMcpack(context)
        val roots = listOf(
            File("/storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/development_behavior_packs"),
            File("/storage/emulated/0/games/com.mojang/development_behavior_packs")
        )
        ReplayRecorderStatusStore.recordPackExport(context, mcpack.absolutePath)
        for (root in roots) {
            val staging = File(root, ".$PACK_FOLDER.tmp-${System.nanoTime()}")
            val backup = File(root, ".$PACK_FOLDER.old-${System.nanoTime()}")
            val destination = File(root, PACK_FOLDER)
            var movedOld = false
            var installed = false
            try {
                if (!root.isDirectory || !root.canWrite()) continue
                if (!staging.mkdirs()) continue
                for (relative in PACK_FILES) {
                    val bytes = context.assets.open("$ASSET_ROOT/$relative").use { it.readBytes() }
                    val output = File(staging, relative)
                    if (output.parentFile?.mkdirs() == false) throw IOException("Could not create pack folder")
                    output.writeBytes(bytes)
                }
                if (destination.exists()) {
                    if (!destination.renameTo(backup)) throw IOException("Could not replace the old pack")
                    movedOld = true
                }
                if (!staging.renameTo(destination)) {
                    throw IOException("Could not install the staged pack")
                }
                installed = true
                if (movedOld && backup.exists()) backup.deleteRecursively()
                val path = destination.absolutePath
                return InstallResult(
                    installed = true,
                    directory = path,
                    mcpack = mcpack,
                    message = "Behavior pack installed to $path. Enable it for the world and turn cheats on."
                )
            } catch (_: Exception) {
                // Restore the previous pack before trying the next known folder.
                if (movedOld && !destination.exists()) backup.renameTo(destination)
            } finally {
                if (staging.exists()) staging.deleteRecursively()
                // Never delete the only copy of the old pack when a rollback failed.
                if (backup.exists() && (installed || !movedOld || destination.exists())) {
                    backup.deleteRecursively()
                }
            }
        }
        return InstallResult(
            installed = false,
            directory = null,
            mcpack = mcpack,
            message = "Could not write into Minecraft's data folder. Exported $MCPACK_NAME. " +
                "Open it with Minecraft or copy it into development_behavior_packs."
        )
    }
}
