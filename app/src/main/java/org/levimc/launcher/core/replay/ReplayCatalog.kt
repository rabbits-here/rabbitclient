package org.levimc.launcher.core.replay

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException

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
    fun importReplay(uri: Uri): ReplayClip {
        val displayName = queryDisplayName(uri) ?: "imported-replay.${ReplayConstants.EXT_FLRREPLAY}"
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Android could not open the selected replay")
        if (AddonTraceImporter.isTraceName(displayName)) {
            val text = input.use { readTraceText(it) }
            val result = AddonTraceImporter.convert(text, displayName, library.directory())
            return ReplayClip(
                result.file, result.file.length(), result.file.lastModified(), ReplayConstants.EXT_RBR
            )
        }
        return library.importStream(displayName, input)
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
