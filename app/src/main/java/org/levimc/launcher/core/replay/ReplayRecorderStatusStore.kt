package org.levimc.launcher.core.replay

import android.content.Context

/**
 * Small local store for the last real add-on trace import and behavior-pack export.
 * Values come from actual files and imports. Nothing here simulates a live recording.
 */
object ReplayRecorderStatusStore {
    private const val PREFS = "rabbit_replay_recorder_status"
    private const val KEY_TRACE_NAME = "trace_name"
    private const val KEY_EVENT_COUNT = "event_count"
    private const val KEY_DURATION_MS = "duration_ms"
    private const val KEY_IMPORTED_AT = "imported_at_ms"
    private const val KEY_LAST_NOTE = "last_note"
    private const val KEY_TRACE_ACTIVE = "trace_active"
    private const val KEY_PACK_PATH = "pack_path"
    private const val KEY_PLAYBACK_PACK_PATH = "playback_pack_path"

    @JvmStatic
    fun read(context: Context): ReplayRecorderStatus {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val traceName = prefs.getString(KEY_TRACE_NAME, null)?.takeIf { it.isNotBlank() }
        val count = prefs.getInt(KEY_EVENT_COUNT, -1)
        val duration = prefs.getLong(KEY_DURATION_MS, -1L)
        val active = when (prefs.getInt(KEY_TRACE_ACTIVE, -1)) {
            1 -> true
            0 -> false
            else -> null
        }
        return ReplayRecorderStatus(
            liveLinkAvailable = false,
            activeRecordingKnown = false,
            activeRecording = null,
            recordedEvents = if (count >= 0) count else null,
            durationMs = if (duration >= 0L) duration else null,
            traceName = traceName,
            lastImportedAtMs = prefs.getLong(KEY_IMPORTED_AT, 0L).takeIf { it > 0L },
            lastTraceActive = active,
            lastNote = prefs.getString(KEY_LAST_NOTE, null)?.takeIf { it.isNotBlank() },
            packExportedPath = prefs.getString(KEY_PACK_PATH, null)?.takeIf { it.isNotBlank() },
            playbackPackPath = prefs.getString(KEY_PLAYBACK_PACK_PATH, null)?.takeIf { it.isNotBlank() }
        )
    }

    @JvmStatic
    fun recordTraceImport(
        context: Context,
        traceName: String?,
        eventCount: Int,
        durationMs: Long,
        activeAtEnd: Boolean?,
        lastNote: String?
    ) {
        val activeValue = when (activeAtEnd) {
            true -> 1
            false -> 0
            null -> -1
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TRACE_NAME, traceName ?: "chat-export.rbrtrace")
            .putInt(KEY_EVENT_COUNT, eventCount)
            .putLong(KEY_DURATION_MS, durationMs.coerceAtLeast(0L))
            .putLong(KEY_IMPORTED_AT, System.currentTimeMillis())
            .putString(KEY_LAST_NOTE, lastNote)
            .putInt(KEY_TRACE_ACTIVE, activeValue)
            .apply()
    }

    @JvmStatic
    fun recordPackExport(context: Context, path: String?) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PACK_PATH, path)
            .apply()
    }

    @JvmStatic
    fun recordPlaybackPack(context: Context, path: String?) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PLAYBACK_PACK_PATH, path)
            .apply()
    }
}
