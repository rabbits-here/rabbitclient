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
    private val PACK_FILES = listOf(
        "manifest.json", "scripts/main.js", "scripts/trace.js",
        "scripts/playback.js", "scripts/playback_data.js"
    )
    private const val TEMP_PREFIX = ".rabbit_replay_bp.tmp-"
    private const val BACKUP_PREFIX = ".rabbit_replay_bp.old-"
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
                for (relative in assets.keys.sorted()) {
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

    /** Deletes a file or folder tree. Returns true when the path no longer exists. */
    internal fun deleteTree(file: File): Boolean {
        if (!file.exists()) return true
        if (file.isDirectory && !java.nio.file.Files.isSymbolicLink(file.toPath())) {
            val children = file.listFiles() ?: return false
            for (child in children) {
                if (!deleteTree(child)) return false
            }
        }
        return file.delete() || !file.exists()
    }

    /**
     * Restores an old pack left in a backup folder by an interrupted earlier run. Orphan
     * backups are removed only after a destination pack exists, so the only copy is never lost.
     */
    internal fun defaultInstallRoots(): List<File> = DEFAULT_ROOTS

    private fun recoverOrphanBackup(
        root: File,
        destination: File,
        activeBackup: File,
        rename: (File, File) -> Boolean,
        backupPrefix: String
    ) {
        val files = root.listFiles() ?: return
        val orphans = files.filter {
            it.name.startsWith(backupPrefix) &&
                it.absoluteFile != activeBackup.absoluteFile &&
                it.isDirectory
        }
        if (orphans.isEmpty()) return
        if (!destination.exists()) {
            for (candidate in orphans.sortedByDescending { it.lastModified() }) {
                if (rename(candidate, destination)) break
            }
        }
        if (destination.exists()) {
            for (candidate in orphans) {
                if (candidate.exists()) deleteTree(candidate)
            }
        }
    }

    /** Removes leftover staging folders from interrupted earlier runs. */
    private fun cleanupOrphanStaging(
        root: File,
        activeStaging: File,
        removeTree: (File) -> Boolean,
        tempPrefix: String
    ) {
        val files = root.listFiles() ?: return
        for (file in files) {
            if (file.name.startsWith(tempPrefix) &&
                file.absoluteFile != activeStaging.absoluteFile) {
                removeTree(file)
            }
        }
    }

    /**
     * Installs [assets] into [root]/[PACK_FOLDER] using a staging folder and a backup.
     *
     * Returns the installed folder, or null when the install failed. On failure, an old pack
     * is restored before returning. Any existing staging folder (including one left by an
     * interrupted run or replaced by a plain file) is deleted and recreated before copying,
     * so stale files can never enter the installed pack. If staging cleanup fails, the
     * install stops without touching the old pack. [backup], [rename] and [removeTree] exist
     * so tests can force late failures.
     */
    internal fun installIntoRoot(
        root: File,
        assets: Map<String, ByteArray>,
        folder: String = PACK_FOLDER,
        staging: File = File(root, ".$folder.tmp-${System.nanoTime()}"),
        backup: File = File(root, ".$folder.old-${System.nanoTime()}"),
        rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
        removeTree: (File) -> Boolean = { deleteTree(it) }
    ): File? {
        if (!root.isDirectory || !root.canWrite()) return null
        val destination = File(root, folder)
        val tempPrefix = ".$folder.tmp-"
        val backupPrefix = ".$folder.old-"
        recoverOrphanBackup(root, destination, backup, rename, backupPrefix)
        cleanupOrphanStaging(root, staging, removeTree, tempPrefix)
        // Always clean the staging path before copying. Reusing it would move stale files
        // from an interrupted or corrupted run into the installed pack.
        if (staging.exists() && (!removeTree(staging) || staging.exists())) return null
        if (!staging.mkdirs() && !staging.isDirectory) return null

        var movedOld = false
        var installed = false
        try {
            for (relative in assets.keys.sorted()) {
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
