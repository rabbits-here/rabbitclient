package org.levimc.launcher.core.replay

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AddonTraceImporterTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val header =
        """{"format":"RBRTRACE1","addonVersion":"1.0.0","moduleVersion":"1.17.0","minecraftVersion":"","world":"","player":"Steve","dimension":"minecraft:overworld","recordedAtMs":1766188800000,"tickRate":20,"sampleIntervalTicks":2}"""

    private fun trace(vararg events: String): String = (listOf(header) + events).joinToString("\n")

    @Test
    fun convertsPlayerBlockAndEntityEventsToRbr() {
        val text = trace(
            """{"t":0,"k":"player","x":1.5,"y":64.0,"z":-2.5,"yaw":90.0,"pitch":-10.0,"dim":"minecraft:overworld","vx":0.1,"vy":-0.2,"vz":0.0,"slot":2}""",
            """{"t":4,"k":"break","block":"minecraft:stone","x":2,"y":63,"z":-2,"dim":"minecraft:overworld","player":"Steve"}""",
            """{"t":6,"k":"place","block":"minecraft:dirt","x":2,"y":63,"z":-2,"dim":"minecraft:overworld","player":"Steve"}""",
            """{"t":8,"k":"entity_spawn","id":"42","type":"minecraft:zombie","x":4.5,"y":64.0,"z":-2.5,"dim":"minecraft:overworld"}""",
            """{"t":9,"k":"entity_hurt","id":"42","type":"minecraft:zombie","damage":3.0,"cause":"entityAttack"}""",
            """{"t":10,"k":"entity_remove","id":"42","type":"minecraft:zombie"}""",
            """{"t":20,"k":"world","timeOfDay":6000,"dim":"minecraft:overworld"}""",
            """{"t":30,"k":"note","note":"recording_stopped"}"""
        )
        val directory = File(temp.root, "replays")
        val result = AddonTraceImporter.convert(text, "session.rbrtrace", directory)

        assertEquals("session.rbr", result.file.name)
        assertTrue(result.file.isFile)
        assertTrue(result.warnings.isEmpty())

        val recording = ReplayFormat.readRecording(result.file)
        assertEquals(8, recording.summary.eventCount)
        assertEquals(8, recording.events.size)
        assertEquals("Steve", recording.summary.header.playerName)
        assertEquals("minecraft:overworld", recording.summary.header.dimension)
        assertEquals(1766188800000L, recording.summary.header.recordedAtEpochMs)
        assertTrue(recording.summary.header.notes.contains("Partial data"))
        assertEquals("unknown (Bedrock Script API)", recording.summary.header.minecraftVersion)
        assertEquals(0, recording.summary.checkpointCount)

        // Tick 0..30 at 20 ticks/second = 0..1,500,000 microseconds.
        assertEquals(0L, recording.events.first().timestampUs)
        assertEquals(1_500_000L, recording.events.last().timestampUs)
        assertEquals(ReplayEventType.PLAYER_STATE, recording.events[0].type)
        assertEquals(ReplayEventType.BLOCK_CHANGE, recording.events[1].type)
        assertEquals(ReplayEventType.BLOCK_CHANGE, recording.events[2].type)
        assertEquals(ReplayEventType.ENTITY_SPAWN, recording.events[3].type)
        assertEquals(ReplayEventType.ENTITY_STATE, recording.events[4].type)
        assertEquals(ReplayEventType.ENTITY_DESPAWN, recording.events[5].type)
        assertEquals(ReplayEventType.WORLD_STATE, recording.events[6].type)
        assertEquals(ReplayEventType.RECORDER_NOTE, recording.events[7].type)

        val playerPayload = recording.events[0].payload
        assertTrue(playerPayload.contains("\"x\":1.5"))
        assertTrue(playerPayload.contains("\"yaw\":90.0"))
        assertFalse(playerPayload.contains("\"t\":"))
        assertFalse(playerPayload.contains("\"k\":"))
        assertTrue(recording.events[1].payload.contains("\"action\":\"break\""))
        assertTrue(recording.events[2].payload.contains("\"action\":\"place\""))
        assertTrue(recording.events[1].payload.contains("minecraft:stone"))
    }

    @Test
    fun joinsChatExportChunksWithNoise() {
        val text = trace(
            """{"t":0,"k":"player","x":0.0,"y":64.0,"z":0.0,"yaw":0.0,"pitch":0.0}""",
            """{"t":2,"k":"player","x":0.4,"y":64.0,"z":0.1,"yaw":1.0,"pitch":0.0}"""
        )
        val chatLines = ArrayList<String>()
        for (sourceLine in text.split("\n")) {
            val pieces = sourceLine.chunked(120)
            for ((pieceIndex, piece) in pieces.withIndex()) {
                val prefix = if (pieceIndex == 0) "RBR|" else "RBR+|"
                chatLines.add("2026-12-20 [Steve] $prefix$piece")
            }
        }
        chatLines.add("RBR|END")
        chatLines.add("some other chat line")
        val chat = chatLines.joinToString("\n")
        assertTrue(chatLines.any { it.contains("RBR+|") })
        assertEquals(text, AddonTraceImporter.extractText(chat))

        val result = AddonTraceImporter.convert(chat, "chat-copy.rbrtrace", File(temp.root, "out"))
        assertEquals(2, result.summary.eventCount)
        assertEquals("chat-copy.rbr", result.file.name)
        val recording = ReplayFormat.readRecording(result.file)
        // Tick 2 at 20 ticks/second = 100,000 microseconds.
        assertEquals(100_000L, recording.events[1].timestampUs)
    }

    @Test
    fun clampsOutOfOrderAndNegativeTicks() {
        val text = trace(
            """{"t":-5,"k":"player","x":0.0,"y":64.0,"z":0.0}""",
            """{"t":10,"k":"player","x":1.0,"y":64.0,"z":0.0}""",
            """{"t":4,"k":"player","x":2.0,"y":64.0,"z":0.0}"""
        )
        val result = AddonTraceImporter.convert(text, "order.rbrtrace", File(temp.root, "out"))
        val recording = ReplayFormat.readRecording(result.file)
        assertEquals(0L, recording.events[0].timestampUs)
        assertEquals(500_000L, recording.events[1].timestampUs)
        assertEquals(500_000L, recording.events[2].timestampUs)
    }

    @Test
    fun skipsUnknownKindsAndReportsWarnings() {
        val text = trace(
            """{"t":0,"k":"player","x":0.0,"y":64.0,"z":0.0}""",
            """{"t":2,"k":"mystery","value":1}""",
            """not json at all"""
        )
        val result = AddonTraceImporter.convert(text, "warn.rbrtrace", File(temp.root, "out"))
        assertEquals(1, result.summary.eventCount)
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings[0].contains("2 trace lines were skipped"))
    }

    @Test
    fun rejectsBadHeaderAndEmptyEvents() {
        val directory = File(temp.root, "out")
        try {
            AddonTraceImporter.convert("""{"format":"OTHER"}""", "bad.rbrtrace", directory)
            fail("Expected AddonTraceException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("RBRTRACE1"))
        }
        try {
            AddonTraceImporter.convert(header, "empty.rbrtrace", directory)
            fail("Expected AddonTraceException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("no events"))
        }
        try {
            AddonTraceImporter.convert("", "blank.rbrtrace", directory)
            fail("Expected AddonTraceException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("empty"))
        }
        val files = directory.listFiles() ?: emptyArray()
        assertTrue(files.none { it.name.endsWith(".rbr") })
    }

    @Test
    fun duplicateNamesGetNumberedSuffixAndUnsafeNamesStayInside() {
        val directory = File(temp.root, "out")
        val text = trace("""{"t":0,"k":"player","x":0.0,"y":64.0,"z":0.0}""")
        val first = AddonTraceImporter.convert(text, "run.rbrtrace", directory)
        val second = AddonTraceImporter.convert(text, "run.rbrtrace", directory)
        assertEquals("run.rbr", first.file.name)
        assertEquals("run (1).rbr", second.file.name)

        val escaped = AddonTraceImporter.convert(text, "../../escape.rbrtrace", directory)
        assertEquals(directory.canonicalFile, escaped.file.parentFile.canonicalFile)
        assertFalse(File(temp.root, "escape.rbr").exists())
        assertNotNull(AddonTraceImporter.extractText(text))
    }

    @Test
    fun convertsWeatherEventsAndReportsTraceEndState() {
        val text = trace(
            """{"t":0,"k":"note","note":"recording_started"}""",
            """{"t":20,"k":"weather","weather":"Rain","previous":"Clear","dim":"minecraft:overworld"}""",
            """{"t":40,"k":"note","note":"recording_stopped"}"""
        )
        val result = AddonTraceImporter.convert(text, "weather.rbrtrace", File(temp.root, "out"))
        assertEquals(false, result.activeAtEnd)
        assertEquals("recording_stopped", result.lastNote)
        val recording = ReplayFormat.readRecording(result.file)
        assertEquals(ReplayEventType.WORLD_STATE, recording.events[1].type)
        assertTrue(recording.events[1].payload.contains("\"weather\":\"Rain\""))
        assertTrue(recording.events[1].payload.contains("\"previous\":\"Clear\""))

        val stillRecording = AddonTraceImporter.convert(
            trace("""{"t":0,"k":"note","note":"recording_started"}"""),
            "active.rbrtrace", File(temp.root, "out")
        )
        assertEquals(true, stillRecording.activeAtEnd)
        assertEquals("recording_started", stillRecording.lastNote)

        val unknown = AddonTraceImporter.convert(
            trace("""{"t":0,"k":"player","x":0.0,"y":64.0,"z":0.0}"""),
            "unknown.rbrtrace", File(temp.root, "out")
        )
        assertEquals(null, unknown.activeAtEnd)
        assertEquals(null, unknown.lastNote)
    }

    @Test
    fun traceNameDetectionAndTickRate() {
        assertTrue(AddonTraceImporter.isTraceName("run.RBRTRACE"))
        assertTrue(AddonTraceImporter.isTraceName("run.rbrtrace"))
        assertFalse(AddonTraceImporter.isTraceName("run.rbr"))
        assertFalse(AddonTraceImporter.isTraceName(null))

        val fast = header.replace("\"tickRate\":20", "\"tickRate\":10")
        val result = AddonTraceImporter.convert(
            fast + "\n" + """{"t":10,"k":"player","x":0.0,"y":64.0,"z":0.0}""",
            "fast.rbrtrace", File(temp.root, "out")
        )
        assertEquals(1_000_000L, ReplayFormat.readRecording(result.file).events[0].timestampUs)
        assertEquals(1, result.warnings.size)
    }
}
