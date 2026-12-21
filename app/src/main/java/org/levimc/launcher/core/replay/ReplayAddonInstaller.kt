package org.levimc.launcher.core.replay

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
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
            if (target.exists() && !target.delete()) {
                throw IOException("Could not replace the old behavior pack")
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        } catch (error: IOException) {
            temp.delete()
            throw error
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
        for (root in roots) {
            try {
                if (!root.isDirectory || !root.canWrite()) continue
                val destination = File(root, PACK_FOLDER)
                if (!destination.exists() && !destination.mkdirs()) continue
                for (relative in PACK_FILES) {
                    val bytes = context.assets.open("$ASSET_ROOT/$relative").use { it.readBytes() }
                    val output = File(destination, relative)
                    output.parentFile?.mkdirs()
                    output.writeBytes(bytes)
                }
                val path = destination.absolutePath
                ReplayRecorderStatusStore.recordPackExport(context, path)
                return InstallResult(
                    installed = true,
                    directory = path,
                    mcpack = mcpack,
                    message = "Behavior pack installed to $path. Enable it for the world and turn cheats on."
                )
            } catch (_: Throwable) {
                // Try the next known folder; export is always available.
            }
        }
        ReplayRecorderStatusStore.recordPackExport(context, mcpack.absolutePath)
        return InstallResult(
            installed = false,
            directory = null,
            mcpack = mcpack,
            message = "Could not write into Minecraft's data folder. Exported $MCPACK_NAME. " +
                "Open it with Minecraft or copy it into development_behavior_packs."
        )
    }
}
