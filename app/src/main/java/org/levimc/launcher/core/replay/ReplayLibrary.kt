package org.levimc.launcher.core.replay

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Pure file logic for the Rabbit replay library. It has no Android imports so it can be
 * unit-tested on the JVM. [ReplayCatalog] adds Android's Storage Access Framework on top.
 */
class ReplayLibrary(
    private val directory: File,
    private val maxFileBytes: Long = ReplayConstants.MAX_REPLAY_FILE_BYTES
) {
    init {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Could not create Rabbit replay directory")
        }
    }

    @Synchronized
    fun list(): List<ReplayClip> {
        val files = directory.listFiles() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && ReplayConstants.isSupportedExtension(it.extension) }
            .sortedByDescending { it.lastModified() }
            .map {
                ReplayClip(
                    file = it,
                    sizeBytes = it.length(),
                    modifiedAtMs = it.lastModified(),
                    extension = it.extension.lowercase()
                )
            }
            .toList()
    }

    @Synchronized
    @Throws(IOException::class)
    fun importStream(displayName: String?, input: InputStream): ReplayClip {
        val name = displayName?.trim().orEmpty()
        if (name.isEmpty()) throw IOException("The selected file has no name")
        val extension = name.substringAfterLast('.', "").lowercase()
        if (!ReplayConstants.isSupportedExtension(extension)) {
            throw IOException("Unsupported replay file. Select .flrreplay or .rbr")
        }
        val safeBase = name
            .substringBeforeLast('.', name)
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .replace(Regex("\\.{2,}"), "_")
            .trim()
            .trimStart('.')
            .ifBlank { "replay" }
            .take(80)
        val finalFile = uniqueDestination("$safeBase.$extension")
        val tempFile = File(directory, ".${finalFile.name}.importing")
        try {
            var total = 0L
            input.use { source ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxFileBytes) {
                            throw IOException("Replay file is too large (limit ${maxFileBytes / (1024 * 1024)} MB)")
                        }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            if (total <= 0L) throw IOException("Replay file is empty")
            if (!tempFile.renameTo(finalFile)) {
                throw IOException("Could not finalize imported replay file")
            }
            return ReplayClip(finalFile, finalFile.length(), finalFile.lastModified(), extension)
        } catch (error: Exception) {
            tempFile.delete()
            if (error is IOException) throw error
            throw IOException("Replay import failed: ${error.message}", error)
        }
    }

    @Synchronized
    fun delete(clip: ReplayClip): Boolean {
        return try {
            val canonicalRoot = directory.canonicalFile
            val canonicalFile = clip.file.canonicalFile
            if (canonicalFile.parentFile != canonicalRoot) return false
            if (clip.file.isDirectory) return false
            if (ReplayConstants.isSupportedExtension(canonicalFile.extension).not()) return false
            canonicalFile.isFile && canonicalFile.delete()
        } catch (_: IOException) {
            false
        }
    }

    /** Recovers any partial recordings left in the library directory. */
    @Synchronized
    fun recoverIncomplete(): List<Pair<File, ReplayRecoveryResult>> =
        ReplayFormat.recoverAllPartials(directory)

    fun directory(): File = directory

    private fun uniqueDestination(name: String): File {
        val original = File(directory, name)
        if (!original.exists()) return original
        val stem = name.substringBeforeLast('.')
        val extension = name.substringAfterLast('.')
        var index = 1
        while (true) {
            val candidate = File(directory, "$stem ($index).$extension")
            if (!candidate.exists()) return candidate
            index++
        }
    }
}
