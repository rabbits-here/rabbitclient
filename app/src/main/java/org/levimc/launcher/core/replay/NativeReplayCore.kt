package org.levimc.launcher.core.replay

import java.io.File

/**
 * Kotlin bridge to the native Rabbit ReplayCore (`librabbitreplay.so`).
 *
 * The library is ARM64 only. It is loaded lazily; when loading fails on the JVM or on an
 * unsupported build, [available] is false and [ReplayRuntimeProvider] keeps the honest
 * unavailable runtime.
 */
object NativeReplayCore {
    private val loadError: String? = try {
        System.loadLibrary("rabbitreplay")
        null
    } catch (error: Throwable) {
        error.message ?: error.javaClass.simpleName
    }

    val available: Boolean get() = loadError == null
    val unavailableReason: String get() = loadError ?: ""

    external fun nativeInitialize(version: String, force: Boolean): String
    external fun status(): String
    external fun startRecording(path: String, headerJson: String): Boolean
    external fun cancelArmedRecording(): Boolean
    external fun stopAndFinalizeRecording(): Boolean
    external fun preparePlayback(path: String): Boolean
    external fun setPaused(paused: Boolean): Boolean
    external fun seekToMs(positionMs: Long): Boolean
    external fun setSpeed(speed: Float): Boolean
    external fun stopPlayback(): Boolean
    external fun nativeWriteDiagnostics(path: String): Boolean
    external fun nativeInstallCrashHandler(path: String): Boolean

    data class Snapshot(
        val state: String = "UNAVAILABLE",
        val message: String = "",
        val hooksInstalled: Boolean = false,
        val playbackHooks: Boolean = false,
        val recordingHooks: Boolean = false,
        val inWorld: Boolean = false,
        val events: Int = 0,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val speed: Float = 1.0f,
        val version: String = "",
        val signatures: String = "",
        val recordingPath: String = "",
        val playbackPath: String = ""
    )

    fun initialize(version: String, force: Boolean = false): Snapshot =
        if (!available) Snapshot(message = "Native ReplayCore library is not loadable: $loadError")
        else parse(runCatching { nativeInitialize(version, force) }.getOrElse {
            "state=ERROR\nmessage=${it.message ?: it.javaClass.simpleName}"
        })

    fun snapshot(): Snapshot =
        if (!available) Snapshot(message = "Native ReplayCore library is not loadable: $loadError")
        else parse(runCatching { status() }.getOrElse {
            "state=ERROR\nmessage=${it.message ?: it.javaClass.simpleName}"
        })

    /** True when a .rbr file has at least one player sample native playback can apply. */
    fun isNativePlayable(file: File): Boolean = try {
        val recording = ReplayFormat.readRecording(file)
        recording.events.any { it.type == ReplayEventType.PLAYER_STATE }
    } catch (_: Exception) {
        false
    }

    private fun parse(raw: String): Snapshot {
        val values = HashMap<String, String>()
        for (line in raw.lineSequence()) {
            val split = line.indexOf('=')
            if (split > 0) values[line.substring(0, split)] = line.substring(split + 1)
        }
        return Snapshot(
            state = values["state"] ?: "UNAVAILABLE",
            message = values["message"].orEmpty(),
            hooksInstalled = values["hooks"] == "1",
            playbackHooks = values["playbackHooks"] == "1",
            recordingHooks = values["recordingHooks"] == "1",
            inWorld = values["inWorld"] == "1",
            events = values["events"]?.toIntOrNull() ?: 0,
            positionMs = values["positionMs"]?.toLongOrNull() ?: 0L,
            durationMs = values["durationMs"]?.toLongOrNull() ?: 0L,
            speed = values["speed"]?.toFloatOrNull() ?: 1.0f,
            version = values["version"].orEmpty(),
            signatures = values["signatures"].orEmpty(),
            recordingPath = values["recordingPath"].orEmpty(),
            playbackPath = values["playbackPath"].orEmpty()
        )
    }
}
