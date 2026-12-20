package org.levimc.launcher.core.replay

/**
 * Sink that receives restored state and events during playback.
 */
interface ReplayPlaybackSink {
    /** Clears all replay-created state (temporary replay world, entities, etc.). */
    fun reset()

    /** Restores an opaque checkpoint snapshot written by the recorder. */
    fun restoreCheckpoint(snapshot: String)

    /** Applies one recorded event. */
    fun applyEvent(event: ReplayEvent)
}

/**
 * Deterministic replay transport. It decides which events and checkpoints must be applied
 * and calls a [ReplayPlaybackSink]. This is real seeking logic and is unit-tested; it does
 * not change a running Minecraft world by itself. A native ReplayCore would provide the sink.
 */
class ReplayPlayer(
    private val recording: ReplayRecording,
    private val sink: ReplayPlaybackSink
) {
    private val events = recording.events
    private val checkpoints = recording.checkpoints.sortedBy { it.eventIndex }
    private val durationMs: Long = computeDurationMs()

    /** Number of events already applied to the sink. */
    private var cursor = 0
    private var positionMs = 0L
    private var state: ReplayState = ReplayState.READY
    private var speed: Float = 1.0f
    private var message: String? = null

    val duration: Long get() = durationMs
    val position: Long get() = positionMs
    val appliedEventCount: Int get() = cursor

    fun status(): ReplayRuntimeStatus =
        ReplayRuntimeStatus(state, positionMs, durationMs, speed, message)

    /** Loads the recording from the beginning. The sink is reset and receives start state. */
    fun load() {
        state = ReplayState.LOADING
        message = null
        cursor = 0
        positionMs = 0L
        sink.reset()
        switchToState(if (durationMs == 0L) ReplayState.READY else ReplayState.PAUSED)
    }

    fun play(): Boolean {
        if (state == ReplayState.READY && durationMs == 0L) return false
        if (state != ReplayState.PAUSED && state != ReplayState.READY) return false
        if (positionMs >= durationMs) {
            // Playing from the end restarts from zero.
            seekToInternal(0L)
        }
        state = ReplayState.PLAYING
        return true
    }

    fun pause(): Boolean {
        if (state != ReplayState.PLAYING) return state == ReplayState.PAUSED
        state = ReplayState.PAUSED
        return true
    }

    /** Pauses and returns to the start of the recording. */
    fun stop(): Boolean {
        seekToInternal(0L)
        state = if (durationMs == 0L) ReplayState.READY else ReplayState.PAUSED
        return true
    }

    /**
     * Moves to [targetMs]. Backward seeks restore the newest checkpoint at or before the target
     * (or the start) and fast-forward events from there; forward seeks apply the events in between.
     */
    fun seekTo(targetMs: Long): Boolean {
        seekToInternal(targetMs.coerceIn(0L, durationMs))
        return true
    }

    fun stepForward(): Boolean {
        if (cursor >= events.size) {
            positionMs = durationMs
            return false
        }
        val next = events[cursor]
        seekToInternal((next.timestampUs / 1000L).coerceIn(positionMs, durationMs))
        return true
    }

    fun stepBackward(): Boolean {
        if (positionMs <= 0L) return false
        // Jump to the newest event time strictly before the current position; if there is none,
        // return to the start.
        var index = cursor - 1
        while (index >= 0 && events[index].timestampUs / 1000L >= positionMs) index--
        val target = if (index >= 0) events[index].timestampUs / 1000L else 0L
        seekToInternal(target.coerceIn(0L, durationMs))
        return true
    }

    fun setSpeed(newSpeed: Float): Boolean {
        if (newSpeed.isNaN() || newSpeed.isInfinite()) return false
        speed = ReplaySpeed.normalize(newSpeed)
        return true
    }

    /**
     * Advances playback by real time. Call this from the player clock while [ReplayState.PLAYING].
     * Events up to the new position are applied in order.
     */
    fun advance(realElapsedMs: Long) {
        if (state != ReplayState.PLAYING || realElapsedMs <= 0L) return
        val delta = (realElapsedMs * speed).toLong().coerceAtLeast(0L)
        val target = (positionMs + delta).coerceAtMost(durationMs)
        positionMs = target
        applyUpToTime(target * 1000L)
        if (positionMs >= durationMs) {
            state = ReplayState.PAUSED
            message = null
        }
    }

    /** Sets an error state, for example when the runtime sink throws. */
    fun fail(detail: String) {
        state = ReplayState.ERROR
        message = detail
    }

    private fun seekToInternal(targetMs: Long) {
        val targetUs = targetMs * 1000L
        sink.reset()
        cursor = 0
        positionMs = targetMs
        val checkpoint = checkpoints.lastOrNull { it.eventIndex <= targetEventIndexAt(targetUs) }
        if (checkpoint != null) {
            sink.restoreCheckpoint(checkpoint.snapshot)
            cursor = checkpoint.eventIndex.coerceIn(0, events.size)
        }
        applyUpToTime(targetUs)
        message = null
    }

    /** Index of the first event whose timestamp is after [targetUs]. */
    private fun targetEventIndexAt(targetUs: Long): Int {
        var low = 0
        var high = events.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (events[mid].timestampUs <= targetUs) low = mid + 1 else high = mid
        }
        return low
    }

    private fun applyUpToTime(targetUs: Long) {
        while (cursor < events.size && events[cursor].timestampUs <= targetUs) {
            sink.applyEvent(events[cursor])
            cursor++
        }
    }

    private fun switchToState(next: ReplayState) {
        state = next
    }

    private fun computeDurationMs(): Long {
        val summaryDuration = recording.summary.durationMs
        val lastEvent = events.lastOrNull()?.timestampMs ?: 0L
        return maxOf(summaryDuration, lastEvent, 0L)
    }
}
