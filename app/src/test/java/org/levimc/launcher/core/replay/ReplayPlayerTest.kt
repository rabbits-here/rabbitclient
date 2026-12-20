package org.levimc.launcher.core.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayPlayerTest {
    private class RecordingSink : ReplayPlaybackSink {
        val log = ArrayList<String>()
        override fun reset() {
            log.add("reset")
        }

        override fun restoreCheckpoint(snapshot: String) {
            log.add("checkpoint:$snapshot")
        }

        override fun applyEvent(event: ReplayEvent) {
            log.add("event:${event.payload}")
        }
    }

    private val events = listOf(
        ReplayEvent(0L, ReplayEventType.WORLD_BOOTSTRAP, "e0"),
        ReplayEvent(500_000L, ReplayEventType.PLAYER_STATE, "e1"),
        ReplayEvent(1_000_000L, ReplayEventType.PLAYER_STATE, "e2"),
        ReplayEvent(2_000_000L, ReplayEventType.GAME_EVENT, "e3")
    )

    private val recording = ReplayRecording(
        summary = ReplaySummary(1, ReplayHeader(), events.size, 2_000_000L, 2, 100L),
        events = events,
        checkpoints = listOf(
            ReplayCheckpoint(eventIndex = 2, timestampUs = 1_000_000L, snapshot = "cp2"),
            ReplayCheckpoint(eventIndex = 0, timestampUs = 0L, snapshot = "cp0")
        )
    )

    @Test
    fun loadResetsSinkAndStartsPausedAtZero() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        val status = player.status()
        assertEquals(ReplayState.PAUSED, status.state)
        assertEquals(0L, status.positionMs)
        assertEquals(2000L, status.durationMs)
        assertEquals(listOf("reset"), sink.log)
        assertEquals(0, player.appliedEventCount)
    }

    @Test
    fun playAdvanceAppliesEventsInOrderAndStopsAtEnd() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        assertTrue(player.play())
        assertEquals(ReplayState.PLAYING, player.status().state)

        player.advance(600L)
        assertEquals(listOf("reset", "event:e0", "event:e1"), sink.log)
        assertEquals(600L, player.position)

        player.advance(2_000L)
        assertEquals(ReplayState.PAUSED, player.status().state)
        assertEquals(2000L, player.position)
        assertEquals(listOf("reset", "event:e0", "event:e1", "event:e2", "event:e3"), sink.log)
    }

    @Test
    fun speedScalesTimeAdvance() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        player.setSpeed(4.0f)
        player.play()
        player.advance(100L) // 400 ms of replay time
        assertEquals(400L, player.position)
        assertEquals(4.0f, player.status().speed, 0.0001f)
        // Out-of-range speeds are clamped, not accepted as-is.
        player.setSpeed(100f)
        assertEquals(8.0f, player.status().speed, 0.0001f)
        player.setSpeed(0.01f)
        assertEquals(0.1f, player.status().speed, 0.0001f)
        assertFalse(player.setSpeed(Float.NaN))
    }

    @Test
    fun forwardSeekAppliesOnlyEventsInBetween() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        assertTrue(player.seekTo(500L))
        // At 500 ms both e0 and e1 have happened. The newest usable checkpoint is cp2
        // (eventIndex 2 = state after e0 and e1), so no event is re-applied after it.
        assertEquals(listOf("reset", "reset", "checkpoint:cp2"), sink.log)
        assertEquals(2, player.appliedEventCount)

        sink.log.clear()
        player.seekTo(1500L)
        // At 1500 ms e2 (1000 ms) is included too: restore cp2 and apply e2 only.
        assertEquals(listOf("reset", "checkpoint:cp2", "event:e2"), sink.log)
        assertEquals(3, player.appliedEventCount)
    }

    @Test
    fun backwardSeekRestoresNewestCheckpointBeforeTarget() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        player.seekTo(2000L)
        assertEquals(4, player.appliedEventCount)
        sink.log.clear()

        assertTrue(player.seekTo(1200L))
        // Target 1200 ms: the newest checkpoint with eventIndex <= target event index (3) is cp2.
        // The sink must NOT receive events e0/e1 again.
        assertEquals(listOf("reset", "checkpoint:cp2", "event:e2"), sink.log)

        sink.log.clear()
        assertTrue(player.seekTo(500L))
        // Target 500 ms: e0 and e1 have happened, so cp2 (eventIndex 2) is already valid; no
        // event is re-applied after it.
        assertEquals(listOf("reset", "checkpoint:cp2"), sink.log)

        sink.log.clear()
        assertTrue(player.seekTo(250L))
        // Target 250 ms: only e0 has happened, so cp2 is too new and cp0 is used, then e0.
        assertEquals(listOf("reset", "checkpoint:cp0", "event:e0"), sink.log)
    }

    @Test
    fun seekToZeroRestoresCheckpointAtStartWhenPresent() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        player.seekTo(2000L)
        sink.log.clear()
        player.seekTo(0L)
        assertEquals(listOf("reset", "checkpoint:cp0", "event:e0"), sink.log)
    }

    @Test
    fun seekWithoutCheckpointsReplaysFromStart() {
        val sink = RecordingSink()
        val noCheckpoints = recording.copy(checkpoints = emptyList())
        val player = ReplayPlayer(noCheckpoints, sink)
        player.load()
        player.seekTo(2000L)
        sink.log.clear()
        player.seekTo(1000L)
        assertEquals(listOf("reset", "event:e0", "event:e1", "event:e2"), sink.log)
    }

    @Test
    fun seekClampsToDurationAndZero() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        player.seekTo(99_999L)
        assertEquals(2000L, player.position)
        assertEquals(ReplayState.PAUSED, player.status().state)
        player.seekTo(-50L)
        assertEquals(0L, player.position)
    }

    @Test
    fun stepForwardAndBackwardMoveBetweenEvents() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording.copy(checkpoints = emptyList()), sink)
        player.load()
        assertTrue(player.stepForward())
        assertEquals(0L, player.position)
        assertTrue(player.stepForward())
        assertEquals(500L, player.position)
        assertTrue(player.stepForward())
        assertEquals(1000L, player.position)
        assertTrue(player.stepForward())
        assertEquals(2000L, player.position)
        assertFalse(player.stepForward())

        assertTrue(player.stepBackward())
        assertEquals(1000L, player.position)
        assertEquals(3, player.appliedEventCount)
        assertTrue(player.stepBackward())
        assertEquals(500L, player.position)
        assertEquals(2, player.appliedEventCount)
        assertTrue(player.stepBackward())
        assertEquals(0L, player.position)
        assertFalse(player.stepBackward())
    }

    @Test
    fun stopReturnsToStartAndKeepsPaused() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        player.play()
        player.advance(1500L)
        assertTrue(player.stop())
        assertEquals(0L, player.position)
        assertEquals(ReplayState.PAUSED, player.status().state)
        // Event e0 happened at 0 ms, so seeking to 0 applies it; nothing later is applied.
        assertEquals(1, player.appliedEventCount)
        assertEquals("event:e0", sink.log[sink.log.size - 1])
    }

    @Test
    fun playAtEndRestartsFromZero() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        player.seekTo(2000L)
        assertTrue(player.play())
        assertEquals(0L, player.position)
        assertEquals(ReplayState.PLAYING, player.status().state)
    }

    @Test
    fun pauseStopsTimeAdvance() {
        val sink = RecordingSink()
        val player = ReplayPlayer(recording, sink)
        player.load()
        player.play()
        player.advance(200L)
        assertTrue(player.pause())
        player.advance(500L)
        assertEquals(200L, player.position)
        assertEquals(ReplayState.PAUSED, player.status().state)
    }

    @Test
    fun zeroLengthRecordingStaysReadyAndCannotPlay() {
        val sink = RecordingSink()
        val empty = ReplayRecording(
            ReplaySummary(1, ReplayHeader(), 0, 0L, 0, 40L), emptyList(), emptyList()
        )
        val player = ReplayPlayer(empty, sink)
        player.load()
        assertEquals(ReplayState.READY, player.status().state)
        assertFalse(player.play())
        assertEquals(0L, player.duration)
    }

    @Test
    fun failSetsErrorStateWithMessage() {
        val player = ReplayPlayer(recording, RecordingSink())
        player.load()
        player.fail("sink broke")
        assertEquals(ReplayState.ERROR, player.status().state)
        assertEquals("sink broke", player.status().message)
    }
}
