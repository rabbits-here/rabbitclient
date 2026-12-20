package org.levimc.launcher.core.replay

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayRecorderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val header = ReplayHeader(minecraftVersion = "1.26.70.3", worldName = "Clock Test")

    @Test
    fun recordsOrderedEventsWithMonotonicTimestamps() {
        val clock = AtomicLong(1_000_000L)
        val file = File(temp.root, "session.rbr")
        val recorder = ReplayRecorder(file, header, clockUs = { clock.get() }).start()
        assertTrue(recorder.record(ReplayEventType.WORLD_BOOTSTRAP, "{\"seed\":1}"))
        clock.addAndGet(500_000L)
        assertTrue(recorder.record(ReplayEventType.PLAYER_STATE, "{\"x\":2.0}"))
        // Moving the clock backwards must not create out-of-order timestamps.
        clock.addAndGet(-400_000L)
        assertTrue(recorder.record(ReplayEventType.GAME_EVENT, "{\"tick\":1}"))
        clock.addAndGet(650_000L)
        assertTrue(recorder.record(ReplayEventType.PLAYER_STATE, "{\"x\":3.0}"))
        assertTrue(recorder.checkpoint("{\"state\":\"after-three\"}"))

        val summary = recorder.finish()
        assertFalse(ReplayFormat.partialFileFor(file).exists())
        assertTrue(file.isFile)

        val recording = ReplayFormat.readRecording(file)
        assertEquals(4, summary.eventCount)
        assertEquals(4, recording.events.size)
        assertEquals(0L, recording.events[0].timestampUs)
        assertEquals(500_000L, recording.events[1].timestampUs)
        assertEquals(500_000L, recording.events[2].timestampUs) // clamped
        assertEquals(750_000L, recording.events[3].timestampUs)
        assertEquals(750_000L, summary.durationUs)
        assertTrue(recording.events.zipWithNext().all { (a, b) -> a.timestampUs <= b.timestampUs })
        assertEquals(1, recording.checkpoints.size)
        assertEquals("{\"state\":\"after-three\"}", recording.checkpoints[0].snapshot)
    }

    @Test
    fun finishWithNoEventsWritesValidEmptyRecording() {
        val file = File(temp.root, "empty-session.rbr")
        val recorder = ReplayRecorder(file, header).start()
        val summary = recorder.finish()
        assertEquals(0, summary.eventCount)
        assertEquals(0, ReplayFormat.readRecording(file).events.size)
    }

    @Test
    fun recordBeforeStartOrAfterFinishFails() {
        val file = File(temp.root, "state.rbr")
        val recorder = ReplayRecorder(file, header)
        assertFalse(recorder.record(ReplayEventType.GAME_EVENT, "{}"))
        recorder.start()
        assertTrue(recorder.record(ReplayEventType.GAME_EVENT, "{}"))
        recorder.finish()
        assertFalse(recorder.record(ReplayEventType.GAME_EVENT, "{}"))
        assertFalse(recorder.checkpoint("{}"))
    }

    @Test
    fun cancelDeletesPartialFile() {
        val file = File(temp.root, "cancelled.rbr")
        val recorder = ReplayRecorder(file, header).start()
        recorder.record(ReplayEventType.GAME_EVENT, "{}")
        recorder.cancel()
        assertFalse(file.exists())
        assertFalse(ReplayFormat.partialFileFor(file).exists())
    }

    @Test
    fun fileSizeLimitStopsRecordingWithClearError() {
        val file = File(temp.root, "bounded.rbr")
        val recorder = ReplayRecorder(file, header, maxFileBytes = 700L, clockUs = { 1000L }).start()
        val payload = "{\"data\":\"" + "a".repeat(120) + "\"}"
        var accepted = 0
        for (i in 0 until 200) {
            if (recorder.record(ReplayEventType.GAME_EVENT, payload)) accepted++
        }
        try {
            recorder.finish()
            fail("Expected ReplayLimitException")
        } catch (error: ReplayLimitException) {
            assertTrue(error.message!!.contains("size limit"))
        }
        val stats = recorder.stats()
        assertTrue(stats.failed)
        assertTrue(stats.eventsWritten > 0)
        assertTrue(stats.eventsWritten < 200)
        assertTrue(stats.eventsWritten <= accepted)
        assertFalse(file.exists())
        assertFalse(ReplayFormat.partialFileFor(file).exists())
    }

    @Test
    fun oversizedPayloadIsRejected() {
        val file = File(temp.root, "payload.rbr")
        val recorder = ReplayRecorder(file, header).start()
        val huge = "x".repeat(ReplayConstants.MAX_EVENT_PAYLOAD_BYTES + 1)
        assertFalse(recorder.record(ReplayEventType.GAME_EVENT, huge))
        try {
            recorder.finish()
            fail("Expected ReplayLimitException")
        } catch (error: ReplayLimitException) {
            assertTrue(error.message!!.contains("payload"))
        }
        recorder.cancel()
    }

    @Test
    fun recoverIncompleteFindsPartialLeftByCrash() {
        val file = File(temp.root, "crash.rbr")
        val writer = ReplayFormat.Writer(file, header)
        writer.append(ReplayEvent(0L, ReplayEventType.WORLD_BOOTSTRAP, "{}"))
        writer.append(ReplayEvent(1000L, ReplayEventType.PLAYER_STATE, "{\"x\":1}"))
        // Simulate a crash: copy the finished file to the partial name, then delete the final.
        writer.finish()
        val partial = ReplayFormat.partialFileFor(file)
        assertTrue(file.renameTo(partial))

        val results = ReplayRecorder.recoverIncomplete(temp.root)
        assertEquals(1, results.size)
        assertTrue(results[0].second is ReplayRecoveryResult.Recovered)
        assertTrue(file.isFile)
        assertEquals(2, ReplayFormat.readRecording(file).events.size)
    }
}
