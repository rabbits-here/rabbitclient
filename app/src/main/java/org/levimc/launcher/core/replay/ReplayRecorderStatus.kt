package org.levimc.launcher.core.replay

/**
 * Status shown by the in-game Replay status panel and Replay Studio.
 *
 * The Script API has no channel to send live data to the launcher while Minecraft runs, so
 * `liveLinkAvailable` is false and `activeRecordingKnown` is false. The event count and
 * duration come only from the last trace that was really imported into the library.
 */
data class ReplayRecorderStatus(
    val liveLinkAvailable: Boolean = false,
    val scriptApiRecorder: String = SCRIPT_API_RECORDER,
    val activeRecordingKnown: Boolean = false,
    val activeRecording: Boolean? = null,
    val recordedEvents: Int? = null,
    val durationMs: Long? = null,
    val traceName: String? = null,
    val lastImportedAtMs: Long? = null,
    /** True when the imported trace ended with `recording_started` (still recording). */
    val lastTraceActive: Boolean? = null,
    val lastNote: String? = null,
    val packExportedPath: String? = null,
    val playbackPackPath: String? = null,
    val partialDataWarning: String = PARTIAL_DATA_WARNING
) {
    companion object {
        const val SCRIPT_API_RECORDER = "Bedrock Script API add-on (@minecraft/server 1.17.0)"
        const val PARTIAL_DATA_WARNING =
            "Partial data only: sampled player pose every 2 ticks, player block edits, nearby " +
                "entity movement/events, world time and weather changes. No full world copy and " +
                "no client-only effects. Playback uses Script API teleport, tracked block/entity " +
                "restoration and camera control in the current test world. Use a backup/test world."
    }
}
