package org.levimc.launcher.core.replay

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Result of importing one file into the library. A converted add-on trace carries its
 * converter result (warnings, event count, end state) so the UI can show real data.
 */
data class ReplayImportOutcome(
    val clip: ReplayClip,
    val trace: AddonTraceImporter.Result?
)

/**
 * Local replay-file catalog for Rabbit Client.
 *
 * IMPORTANT: `.flrreplay` is treated as an opaque file. Flarial's public docs do
 * not specify its binary layout, so this class deliberately does not parse it
 * or claim that Rabbit can play it. Playback requires a compatible runtime.
 */
class ReplayCatalog(context: Context) {
    private val appContext = context.applicationContext
    private val library: ReplayLibrary = ReplayLibrary(
        File(appContext.getExternalFilesDir("replays") ?: File(appContext.filesDir, "replays"), "")
    )

    @Synchronized
    fun list(): List<ReplayClip> = library.list()

    /**
     * Import an existing replay with Android's Storage Access Framework URI.
     * A `.rbrtrace` file from the Bedrock Script API add-on recorder is converted into a
     * `.rbr` file in the library. Other files are imported unchanged.
     */
    @Synchronized
    @Throws(IOException::class)
    fun importReplay(uri: Uri): ReplayClip = importReplayWithDetails(uri).clip

    @Synchronized
    @Throws(IOException::class)
    fun importReplayWithDetails(uri: Uri): ReplayImportOutcome {
        val displayName = queryDisplayName(uri)
        val input = BufferedInputStream(
            appContext.contentResolver.openInputStream(uri)
                ?: throw IOException("Android could not open the selected replay")
        )
        try {
            val extension = displayName?.substringAfterLast('.', "")?.lowercase().orEmpty()
            val knownReplayExtension = ReplayConstants.isSupportedExtension(extension)
            input.mark(SNIFF_BYTES + 1)
            val prefix = readPrefix(input, SNIFF_BYTES)
            input.reset()
            val traceByName = AddonTraceImporter.isTraceName(displayName)
            val traceBySniff = !traceByName && (!knownReplayExtension || displayName.isNullOrBlank()) &&
                AddonTraceImporter.looksLikeTraceContent(prefix)
            if (traceByName || traceBySniff) {
                val text = input.use { readTraceText(it) }
                val traceName = displayName?.takeIf { it.isNotBlank() }
                    ?: "imported-trace.${AddonTraceImporter.EXT_TRACE}"
                val result = AddonTraceImporter.convert(text, traceName, library.directory())
                val clip = ReplayClip(
                    result.file, result.file.length(), result.file.lastModified(), ReplayConstants.EXT_RBR
                )
                return ReplayImportOutcome(clip, result)
            }
            if (displayName.isNullOrBlank()) {
                throw IOException("The selected file has no name and is not an add-on trace")
            }
            if (!knownReplayExtension) {
                throw IOException("Unsupported replay file. Select .flrreplay, .rbr or .rbrtrace")
            }
            return ReplayImportOutcome(library.importStream(displayName, input), null)
        } catch (error: Exception) {
            try {
                input.close()
            } catch (_: IOException) {
            }
            throw error
        }
    }

    private fun readPrefix(input: InputStream, limit: Int): String {
        val bytes = ByteArray(limit)
        var total = 0
        while (total < limit) {
            val count = input.read(bytes, total, limit - total)
            if (count < 0) break
            total += count
        }
        return String(bytes, 0, total, Charsets.UTF_8)
    }

    /**
     * Converts pasted chat export text (or raw RBRTRACE1 text) into a `.rbr` recording.
     * Used by the Studio "Paste chat export" action.
     */
    @Synchronized
    @Throws(IOException::class)
    fun importTraceText(raw: String, displayName: String?): AddonTraceImporter.Result {
        val name = displayName?.takeIf { it.isNotBlank() }
            ?: "chat-export.${AddonTraceImporter.EXT_TRACE}"
        return AddonTraceImporter.convert(raw, name, library.directory())
    }

    private fun readTraceText(input: java.io.InputStream): String {
        val maxBytes = AddonTraceImporter.MAX_TRACE_CHARS * 4 + 1
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            buffer.write(chunk, 0, count)
            if (buffer.size() > maxBytes) {
                throw IOException("Add-on trace is too large")
            }
        }
        return String(buffer.toByteArray(), Charsets.UTF_8)
    }

    @Synchronized
    fun delete(clip: ReplayClip): Boolean = library.delete(clip)

    /** Recovers any `.rbr.partial` files left by a crash. */
    @Synchronized
    fun recoverIncomplete(): List<Pair<File, ReplayRecoveryResult>> = library.recoverIncomplete()

    fun directory(): File = library.directory()

    private companion object {
        const val SNIFF_BYTES = 4096
    }

    private fun queryDisplayName(uri: Uri): String? {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0) return cursor.getString(column)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
