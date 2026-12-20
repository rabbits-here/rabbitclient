package org.levimc.launcher.core.replay

import java.io.File

/**
 * UI/runtime state only. The native replay runtime must be the source of truth
 * for RECORDING / PLAYING state; do not set these states optimistically in UI.
 */
enum class ReplayState {
    UNAVAILABLE,
    IDLE,
    ARMED,
    RECORDING,
    FINALIZING,
    READY,
    LOADING,
    PLAYING,
    PAUSED,
    ERROR
}

data class ReplayClip(
    val file: File,
    val sizeBytes: Long,
    val modifiedAtMs: Long,
    val extension: String
) {
    val displayName: String get() = file.nameWithoutExtension
    val isRabbitFormat: Boolean get() = extension.equals(ReplayConstants.EXT_RBR, ignoreCase = true)
    val isOpaqueFormat: Boolean get() = extension.equals(ReplayConstants.EXT_FLRREPLAY, ignoreCase = true)
}

enum class CameraInterpolation {
    LINEAR,
    SMOOTHSTEP
}

data class CameraKeyframe(
    val timeMs: Long,
    val x: Double,
    val y: Double,
    val z: Double,
    val yawDegrees: Double,
    val pitchDegrees: Double,
    val fovDegrees: Double = 70.0,
    val interpolation: CameraInterpolation = CameraInterpolation.SMOOTHSTEP
)

data class CameraPose(
    val x: Double,
    val y: Double,
    val z: Double,
    val yawDegrees: Double,
    val pitchDegrees: Double,
    val fovDegrees: Double
)

data class ReplayProject(
    val schemaVersion: Int = 1,
    val title: String,
    val sourceReplayName: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L,
    val cameraKeyframes: List<CameraKeyframe> = emptyList()
)

data class ReplayRuntimeStatus(
    val state: ReplayState,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val message: String? = null
)

object ReplayConstants {
    const val EXT_RBR = "rbr"
    const val EXT_FLRREPLAY = "flrreplay"

    /** Larger files are rejected on import; a replay library must not exhaust device storage. */
    const val MAX_REPLAY_FILE_BYTES: Long = 512L * 1024L * 1024L
    const val MAX_EVENTS: Int = 5_000_000
    const val MAX_EVENT_PAYLOAD_BYTES: Int = 1024 * 1024
    const val MAX_SNAPSHOT_BYTES: Int = 4 * 1024 * 1024
    const val MAX_HEADER_BYTES: Int = 256 * 1024
    const val MAX_CHECKPOINTS: Int = 1_000_000
    const val MAX_PROJECT_TITLE_LENGTH: Int = 64

    fun isSupportedExtension(extension: String?): Boolean =
        extension.equals(EXT_RBR, ignoreCase = true) || extension.equals(EXT_FLRREPLAY, ignoreCase = true)
}

/** Categories a Rabbit `.rbr` recording can contain. See docs/replay/README.md. */
enum class ReplayEventType {
    /** Header-like world bootstrap (seed, spawn, gamerules, resource packs). */
    WORLD_BOOTSTRAP,
    /** Player position, rotation, held item, health-like client state. */
    PLAYER_STATE,
    ENTITY_SPAWN,
    ENTITY_DESPAWN,
    ENTITY_STATE,
    BLOCK_CHANGE,
    /** Dimension, time of day, weather, gamerules. */
    WORLD_STATE,
    /** Server/client packets or other game events. */
    GAME_EVENT,
    /** Camera pose samples usable by replay camera playback. */
    CAMERA_POSE,
    /** Recorder internal marker (overflow, pause, etc.). */
    RECORDER_NOTE
}

data class ReplayEvent(
    val timestampUs: Long,
    val type: ReplayEventType,
    val payload: String
) {
    val timestampMs: Long get() = timestampUs / 1000L
}

data class ReplayHeader(
    val app: String = "Rabbit Client",
    val formatNote: String = "Rabbit Replay local recording",
    val minecraftVersion: String = "",
    val worldName: String = "",
    val playerName: String = "",
    val dimension: String = "",
    val recordedAtEpochMs: Long = 0L,
    val notes: String = ""
)

data class ReplaySummary(
    val formatVersion: Int,
    val header: ReplayHeader,
    val eventCount: Int,
    val durationUs: Long,
    val checkpointCount: Int,
    val sizeBytes: Long
) {
    val durationMs: Long get() = durationUs / 1000L
}

data class ReplayRecording(
    val summary: ReplaySummary,
    val events: List<ReplayEvent>,
    val checkpoints: List<ReplayCheckpoint>
)

/** A checkpoint restores engine state after [eventIndex] events were applied, at [timestampUs]. */
data class ReplayCheckpoint(
    val eventIndex: Int,
    val timestampUs: Long,
    val snapshot: String
) {
    val timestampMs: Long get() = timestampUs / 1000L
}

/** Honest capability report shown by the UI. Nothing here is guessed from a web page. */
data class ReplayCapabilities(
    val nativeRecording: Boolean = false,
    val nativePlayback: Boolean = false,
    val nativeCameraControl: Boolean = false,
    val localRbrFiles: Boolean = true,
    val opaqueFileImport: Boolean = true,
    val cameraPathEditor: Boolean = true,
    val addonTraceImport: Boolean = true,
    val verifiedMenuHooks: Boolean = false,
    val detail: String = ""
)

data class ReplayRecorderStats(
    val eventsWritten: Int = 0,
    val eventsDropped: Int = 0,
    val checkpointsWritten: Int = 0,
    val bytesWritten: Long = 0L,
    val overflowed: Boolean = false,
    val failed: Boolean = false,
    val lastError: String? = null
)
