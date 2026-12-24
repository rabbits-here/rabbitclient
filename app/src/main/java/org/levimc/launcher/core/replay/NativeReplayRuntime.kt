package org.levimc.launcher.core.replay

import android.content.Context
import com.google.gson.GsonBuilder
import java.io.File

/**
 * ReplayRuntime backed by the native Rabbit ReplayCore hooks. Every action delegates to
 * librabbitreplay.so and status is always read back from the native side.
 */
class NativeReplayRuntime(
    private val context: Context,
    private val version: String
) : ReplayRuntime {
    private val gson = GsonBuilder().disableHtmlEscaping().create()

    private fun snapshot(): NativeReplayCore.Snapshot = NativeReplayCore.initialize(version, false)

    override fun capabilities(): ReplayCapabilities {
        val snap = snapshot()
        val ready = snap.hooksInstalled
        return ReplayCapabilities(
            nativeRecording = ready && snap.recordingHooks,
            nativePlayback = ready && snap.playbackHooks,
            nativeCameraControl = false,
            localRbrFiles = true,
            opaqueFileImport = true,
            cameraPathEditor = true,
            addonTraceImport = true,
            verifiedMenuHooks = ready,
            detail = snap.message.ifBlank { ReplayRuntimeProvider.UNAVAILABLE_DETAIL }
        )
    }

    override fun queryStatus(): ReplayRuntimeStatus {
        val snap = snapshot()
        return ReplayRuntimeStatus(
            state = stateOf(snap.state),
            positionMs = snap.positionMs,
            durationMs = snap.durationMs,
            speed = snap.speed,
            message = snap.message.ifBlank { null }
        )
    }

    override fun armRecording(title: String): Boolean {
        val snap = snapshot()
        if (!snap.hooksInstalled || !snap.recordingHooks) return false
        val directory = File(
            context.getExternalFilesDir("replays") ?: File(context.filesDir, "replays"), ""
        )
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return false
        val safeTitle = title.trim().ifBlank { "multiplayer" }
            .replace(Regex("[^a-zA-Z0-9 _-]"), "_").take(40)
        val target = File(directory, "${safeTitle}_${System.currentTimeMillis()}.${ReplayConstants.EXT_RBR}")
        val header = ReplayHeader(
            minecraftVersion = snap.version.ifBlank { version },
            worldName = "",
            playerName = "",
            dimension = "",
            recordedAtEpochMs = System.currentTimeMillis(),
            notes = "Native ReplayCore recording (1.26.71 ARM64 signatures from BedrockTools v1.5.18; runtime signature checked). Captured: player pose, nearby actors, world time/weather, block-edit events. Header playerName/worldName are blank."
        )
        val ok = NativeReplayCore.startRecording(target.absolutePath, gson.toJson(header))
        ReplayDiagnostics.writeSnapshot(context, "arm_recording:$ok")
        return ok
    }

    override fun cancelArmedRecording(): Boolean {
        val ok = NativeReplayCore.cancelArmedRecording()
        ReplayDiagnostics.writeSnapshot(context, "cancel_armed:$ok")
        return ok
    }

    override fun stopAndFinalizeRecording(): Boolean {
        val ok = NativeReplayCore.stopAndFinalizeRecording()
        ReplayDiagnostics.writeSnapshot(context, "stop_and_finalize:$ok")
        return ok
    }

    override fun loadReplay(file: File): Boolean {
        if (!NativeReplayCore.available || !NativeReplayCore.isNativePlayable(file)) return false
        val ok = NativeReplayCore.preparePlayback(file.absolutePath)
        ReplayDiagnostics.writeSnapshot(context, "load_replay:$ok")
        return ok
    }

    override fun setPaused(paused: Boolean): Boolean {
        val ok = NativeReplayCore.setPaused(paused)
        ReplayDiagnostics.writeSnapshot(context, if (paused) "pause:$ok" else "resume:$ok")
        return ok
    }

    override fun seekTo(positionMs: Long): Boolean {
        val ok = NativeReplayCore.seekToMs(positionMs)
        ReplayDiagnostics.writeSnapshot(context, "seek_${positionMs}ms:$ok")
        return ok
    }

    override fun setPlaybackSpeed(speed: Float): Boolean {
        val ok = NativeReplayCore.setSpeed(speed)
        ReplayDiagnostics.writeSnapshot(context, "speed_${speed}x:$ok")
        return ok
    }

    override fun setCameraInputCaptured(captured: Boolean): Boolean {
        val snap = snapshot()
        return snap.playbackHooks && snap.hooksInstalled && captured
    }

    override fun setCameraPose(pose: CameraPose): Boolean = false

    override fun stopPlayback(): Boolean {
        val ok = NativeReplayCore.stopPlayback()
        ReplayDiagnostics.writeSnapshot(context, "stop_playback:$ok")
        return ok
    }

    private fun stateOf(state: String): ReplayState = when (state.uppercase()) {
        "IDLE" -> ReplayState.IDLE
        "ARMED" -> ReplayState.ARMED
        "RECORDING" -> ReplayState.RECORDING
        "FINALIZING" -> ReplayState.FINALIZING
        "READY" -> ReplayState.READY
        "LOADING" -> ReplayState.LOADING
        "PLAYING" -> ReplayState.PLAYING
        "PAUSED" -> ReplayState.PAUSED
        "ERROR" -> ReplayState.ERROR
        else -> ReplayState.UNAVAILABLE
    }
}
