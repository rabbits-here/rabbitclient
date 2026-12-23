package org.levimc.launcher.core.replay

import java.io.File

/**
 * Contract between the Rabbit Android UI and the in-game replay engine.
 * Implement this only after verifying a supported Bedrock runtime hook.
 * No fake/default implementation is provided on purpose.
 */
interface ReplayRuntime {
    fun capabilities(): ReplayCapabilities
    fun queryStatus(): ReplayRuntimeStatus
    fun armRecording(title: String): Boolean
    fun cancelArmedRecording(): Boolean
    fun stopAndFinalizeRecording(): Boolean
    fun loadReplay(file: File): Boolean
    fun setPaused(paused: Boolean): Boolean
    fun seekTo(positionMs: Long): Boolean
    fun setPlaybackSpeed(speed: Float): Boolean
    fun setCameraInputCaptured(captured: Boolean): Boolean
    fun setCameraPose(pose: CameraPose): Boolean
    fun stopPlayback(): Boolean
}

/** Returned by the UI when native ReplayCore is not present or compatible. */
class ReplayRuntimeUnavailableException(message: String) : IllegalStateException(message)

object ReplaySpeed {
    val PRESETS = listOf(0.25f, 0.5f, 1.0f, 2.0f, 4.0f)
    fun normalize(value: Float): Float = value.coerceIn(0.1f, 8.0f)
}

/**
 * Runtime used when no verified native hook exists. Every action fails and reports why.
 * It is deliberately not a simulation: the UI must show the unavailable state.
 */
class UnavailableReplayRuntime(
    private val detail: String,
    private val verifiedMenuHooks: Boolean = false
) : ReplayRuntime {
    private val caps = ReplayCapabilities(verifiedMenuHooks = verifiedMenuHooks, detail = detail)

    override fun capabilities(): ReplayCapabilities = caps

    override fun queryStatus(): ReplayRuntimeStatus =
        ReplayRuntimeStatus(ReplayState.UNAVAILABLE, message = detail)

    override fun armRecording(title: String): Boolean = false
    override fun cancelArmedRecording(): Boolean = false
    override fun stopAndFinalizeRecording(): Boolean = false
    override fun loadReplay(file: File): Boolean = false
    override fun setPaused(paused: Boolean): Boolean = false
    override fun seekTo(positionMs: Long): Boolean = false
    override fun setPlaybackSpeed(speed: Float): Boolean = false
    override fun setCameraInputCaptured(captured: Boolean): Boolean = false
    override fun setCameraPose(pose: CameraPose): Boolean = false
    override fun stopPlayback(): Boolean = false
}

object ReplayRuntimeProvider {
    const val UNAVAILABLE_DETAIL: String =
        "The native ReplayCore recording and playback need a verified hook into Minecraft that " +
            "this build does not have. The replay library, camera editor/timeline preview, Script API " +
            "recorder pack and Rabbit Replay Player behavior pack work instead; play recordings " +
            "in Minecraft with the Script API pack."

    /**
     * Returns the replay runtime for this build. Always the honest unavailable runtime until a
     * verified native ReplayCore backend is shipped and exposed through a tested JNI contract.
     */
    @JvmStatic
    fun detect(): ReplayRuntime = detect(ReplayHookProbes.PRELOADER)

    /**
     * Builds the unavailable runtime and adds what the verified preloader probe really reports.
     * Menu/HUD hook state does not unlock recording or playback, because world data hooks are
     * still missing.
     */
    @JvmStatic
    fun detect(probe: ReplayHookProbe): ReplayRuntime {
        val snapshot =
            try {
                probe.sample()
            } catch (error: Throwable) {
                ReplayHookSnapshot()
            }
        val detail = UNAVAILABLE_DETAIL + " " + ReplayHookProbes.describe(snapshot)
        return UnavailableReplayRuntime(detail, snapshot.hooksInstalled)
    }

    @JvmStatic
    fun unavailableDetail(): String = UNAVAILABLE_DETAIL

    @JvmStatic
    fun isNativeBackendAvailable(): Boolean = false
}
