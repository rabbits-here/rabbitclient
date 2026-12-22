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
    private val DEFAULT_ROOTS = listOf(
        File("/storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/development_behavior_packs"),
        File("/storage/emulated/0/games/com.mojang/development_behavior_packs")
    )

    data class InstallResult(
        val installed: Boolean,
        val directory: String?,
        val mcpack: File,
        val message: String
    )

    @JvmStatic
    fun exportedDirectory(context: Context): File =
        File(context.getExternalFilesDir("replay-addon") ?: File(context.filesDir, "replay-addon"), "")

    private fun packFiles(context: Context): Map<String, ByteArray> =
        PACK_FILES.associateWith { relative ->
            context.assets.open("$ASSET_ROOT/$relative").use { it.readBytes() }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun exportMcpack(context: Context): File =
        exportMcpack(exportedDirectory(context), packFiles(context))

    /**
     * Pure export path used by unit tests. [assets] maps each pack-relative path to its bytes.
     */
    @Throws(IOException::class)
    internal fun exportMcpack(directory: File, assets: Map<String, ByteArray>): File {
        // File.mkdirs() returns false when the directory already exists. Check isDirectory.
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Could not create add-on export directory")
        }
        val target = File(directory, MCPACK_NAME)
        val temp = File(directory, ".$MCPACK_NAME.tmp")
        try {
            ZipOutputStream(FileOutputStream(temp)).use { zip ->
                for (relative in PACK_FILES) {
                    val bytes = assets[relative]
                        ?: throw IOException("Missing bundled add-on asset: $relative")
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
        } finally {
            temp.delete()
        }
        return target
    }

    @JvmStatic
    fun installOrExport(context: Context): InstallResult {
        val assets = packFiles(context)
        val mcpack = exportMcpack(exportedDirectory(context), assets)
        ReplayRecorderStatusStore.recordPackExport(context, mcpack.absolutePath)
        return installOrExport(mcpack, DEFAULT_ROOTS, assets)
    }

    /**
     * Pure install-or-export path used by unit tests. [mcpack] is the already exported file
     * and must stay available when every install root fails.
     */
    internal fun installOrExport(
        mcpack: File,
        roots: List<File>,
        assets: Map<String, ByteArray>
    ): InstallResult {
        for (root in roots) {
            val destination = installIntoRoot(root, assets)
            if (destination != null) {
                val path = destination.absolutePath
                return InstallResult(
                    installed = true,
                    directory = path,
                    mcpack = mcpack,
                    message = "Behavior pack installed to $path. Enable it for the world and turn cheats on."
                )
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

    /**
     * Installs [assets] into [root]/[PACK_FOLDER] using a staging folder and a backup.
     *
     * Returns the installed folder, or null when the install failed. On failure, an old pack
     * is restored before returning. [staging] may already exist as a directory (for example
     * after an interrupted run); it is reused, not rejected because mkdirs() returns false.
     * [backup] and [rename] exist so tests can force a late swap failure.
     */
    internal fun installIntoRoot(
        root: File,
        assets: Map<String, ByteArray>,
        staging: File = File(root, ".$PACK_FOLDER.tmp-${System.nanoTime()}"),
        backup: File = File(root, ".$PACK_FOLDER.old-${System.nanoTime()}"),
        rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) }
    ): File? {
        if (!root.isDirectory || !root.canWrite()) return null
        val destination = File(root, PACK_FOLDER)
        var movedOld = false
        var installed = false
        try {
            // An existing staging directory is valid. Only try mkdirs() when it is not a folder.
            if (!staging.isDirectory && !staging.mkdirs() && !staging.isDirectory) return null
            for (relative in PACK_FILES) {
                val bytes = assets[relative]
                    ?: throw IOException("Missing bundled add-on asset: $relative")
                val output = File(staging, relative)
                val parent = output.parentFile
                // Existing scripts/ folders return false from mkdirs(), so check isDirectory.
                if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                    throw IOException("Could not create pack folder")
                }
                output.writeBytes(bytes)
            }
            if (destination.exists()) {
                if (!rename(destination, backup)) throw IOException("Could not replace the old pack")
                movedOld = true
            }
            if (!rename(staging, destination)) {
                throw IOException("Could not install the staged pack")
            }
            installed = true
            if (movedOld && backup.exists()) backup.deleteRecursively()
            return destination
        } catch (_: Exception) {
            // Restore the previous pack before returning or trying the next root.
            if (movedOld && !destination.exists()) rename(backup, destination)
            return null
        } finally {
            if (staging.exists()) staging.deleteRecursively()
            // Never delete the only copy of the old pack when a rollback failed.
            if (backup.exists() && (installed || !movedOld || destination.exists())) {
                backup.deleteRecursively()
            }
        }
    }
}
