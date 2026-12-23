package org.levimc.launcher.core.replay

import com.google.gson.JsonParser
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

    private fun numberedChat(source: String, chunkSize: Int): List<String> {
        val data = ArrayList<Pair<Boolean, String>>()
        for (line in source.split("\n")) {
            if (line.isEmpty()) continue
            var offset = 0
            while (offset < line.length) {
                val end = minOf(offset + chunkSize, line.length)
                data.add(Pair(offset > 0, line.substring(offset, end)))
                offset = end
            }
        }
        val total = data.size
        val lines = data.mapIndexed { index, item ->
            (if (item.first) "RBR+|" else "RBR|") + "${index + 1}/$total|" + item.second
        }.toMutableList()
        lines.add("RBR|END")
        return lines
    }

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
        assertTrue(recording.summary.header.notes.contains("add-on 1.0.0"))
        assertTrue(recording.summary.header.notes.contains("@minecraft/server 1.17.0"))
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
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings[0].contains("negative or out of order"))
        // Event order is kept even when a tick goes backwards.
        assertEquals("2.0", JsonParser.parseString(recording.events[2].payload).asJsonObject.get("x").asString)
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
            trace(
                """{"t":0,"k":"note","note":"recording_started"}""",
                """{"t":2,"k":"player","x":0.0,"y":64.0,"z":0.0}"""
            ),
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
    fun numberedChatExportDeduplicatesSortsAndRejectsMissingOrConflictingChunks() {
        val text = trace(
            """{"t":0,"k":"player","x":0.0,"y":64.0,"z":0.0,"yaw":0.0,"pitch":0.0}""",
            """{"t":2,"k":"player","x":0.5,"y":64.0,"z":0.1,"yaw":2.0,"pitch":0.0}"""
        )
        val lines = numberedChat(text, 60)
        val data = lines.dropLast(1)
        assertTrue("expected several numbered chunks", data.size >= 4)
        val noisy = lines.mapIndexed { index, line -> "2026-12-20 [Steve] $line" }
        assertEquals(text, AddonTraceImporter.extractText(noisy.joinToString("\n")))

        // Out-of-order pages and a final END marker placed before earlier pages still join.
        val reversed = data.reversed().joinToString("\n") { "[Steve] $it" } + "\nRBR|END"
        assertEquals(text, AddonTraceImporter.extractText(reversed))

        // Exact duplicate chunks are ignored.
        assertEquals(text, AddonTraceImporter.extractText((data + data + "RBR|END").joinToString("\n")))

        // A missing chunk is an error with the missing number.
        val missing = data.filterIndexed { index, _ -> index != 1 }
        try {
            AddonTraceImporter.extractText((missing + "RBR|END").joinToString("\n"))
            fail("Expected missing chunk error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("missing chunk(s): 2"))
        }

        // A conflicting duplicate is an error.
        val firstPayload = data[1].substringAfter('|').substringAfter('|')
        val prefix = data[1].substringBefore(firstPayload)
        val conflict = prefix + firstPayload.dropLast(1)
        try {
            AddonTraceImporter.extractText((data + conflict).joinToString("\n"))
            fail("Expected duplicate conflict error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("Duplicate chat chunk 2 has different data"))
        }

        // Mixed formats and orphan legacy continuations are rejected.
        try {
            AddonTraceImporter.extractText((data + "RBR|legacy").joinToString("\n"))
            fail("Expected mixed format error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("Mixed numbered and legacy chat export lines"))
        }
        try {
            AddonTraceImporter.extractText("RBR+|orphan\nRBR|END")
            fail("Expected orphan continuation error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("missing earlier chunks"))
        }
        try {
            AddonTraceImporter.extractText("RBR|END")
            fail("Expected no trace lines error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("no trace lines"))
        }

        // Complete chunk set with damaged JSON fails at header/event parsing, not silently.
        val damaged = data.toMutableList()
        damaged[0] = damaged[0].substringBefore('|').let { first ->
            val second = damaged[0].substringAfter('|').substringBefore('|')
            "$first|$second|{broken"
        }
        val damagedText = (damaged + "RBR|END").joinToString("\n")
        try {
            AddonTraceImporter.convert(damagedText, "damaged.rbrtrace", File(temp.root, "out"))
            fail("Expected damaged header error")
        } catch (error: IOException) {
            val message = error.message.orEmpty()
            assertTrue(message, message.contains("header") || message.contains("RBRTRACE1"))
        }
        val converted = AddonTraceImporter.convert(noisy.joinToString("\n"), "numbered.rbrtrace", File(temp.root, "out"))
        assertEquals(2, converted.summary.eventCount)
    }

    @Test
    fun contentSniffRecognizesTraceAndChatButNotBinary() {
        assertTrue(AddonTraceImporter.looksLikeTraceContent(header))
        assertTrue(AddonTraceImporter.looksLikeTraceContent("\uFEFF" + header))
        assertTrue(AddonTraceImporter.looksLikeTraceContent("2026 [Steve] RBR|1/2|{}"))
        assertTrue(AddonTraceImporter.looksLikeTraceContent("noise\nRBR+|cont"))
        assertFalse(AddonTraceImporter.looksLikeTraceContent(""))
        assertFalse(AddonTraceImporter.looksLikeTraceContent("just some notes"))
        assertFalse(AddonTraceImporter.looksLikeTraceContent("RBR1binary"))
        assertFalse(AddonTraceImporter.looksLikeTraceContent("{\"format\":\"OTHER\"}"))
    }

    @Test
    fun damagedLineAfterStartNoteMakesEndStateUnknown() {
        val text = trace(
            """{"t":0,"k":"note","note":"recording_started"}""",
            """{"t":2,"k":"player","x":0.0,"y":64.0,"z":0.0}""",
            """{broken line"""
        )
        val result = AddonTraceImporter.convert(text, "damaged.rbrtrace", File(temp.root, "out"))
        assertEquals(null, result.activeAtEnd)
        assertEquals(null, result.lastNote)
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings[0].contains("1 trace lines were skipped"))
    }

    @Test
    fun rejectsMalformedAndOversizedChunkInputs() {
        for (bad in listOf(
            "RBR|0/2|a",
            "RBR|3/2|a",
            "RBR|1/0|a",
            "RBR|1/100001|a",
            "RBR|99999999999999999999/2|a"
        )) {
            try {
                AddonTraceImporter.extractText(bad)
                fail("Expected invalid chunk number error for $bad")
            } catch (error: IOException) {
                assertTrue(error.message!!.contains("Invalid chat chunk number"))
            }
        }
        try {
            AddonTraceImporter.extractText("RBR|1/2|a\nRBR|2/3|b")
            fail("Expected different export totals error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("different exports"))
        }
        try {
            AddonTraceImporter.extractText("RBR|1/1|a\nRBR+|1/1|a")
            fail("Expected conflicting start/continuation duplicate error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("Duplicate chat chunk 1 has different data"))
        }
        try {
            AddonTraceImporter.extractText("RBR+|1/2|abc\nRBR|2/2|def")
            fail("Expected missing start of trace line error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("missing the start of a trace line"))
        }

        val oversizedTrace = "{" + "x".repeat(AddonTraceImporter.MAX_TRACE_CHARS)
        try {
            AddonTraceImporter.convert(oversizedTrace, "big.rbrtrace", File(temp.root, "out"))
            fail("Expected oversized trace error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("too large"))
        }
        val oversizedChat = "RBR|1/1|" + "x".repeat(AddonTraceImporter.MAX_TRACE_CHARS + 1)
        try {
            AddonTraceImporter.convert(oversizedChat, "big-chat.rbrtrace", File(temp.root, "out"))
            fail("Expected oversized chat trace error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("too large"))
        }
    }

    @Test
    fun acceptsBomAndExistingReplayDirectory() {
        val directory = File(temp.root, "existing-out")
        assertTrue(directory.mkdirs())
        val result = AddonTraceImporter.convert(
            "\uFEFF" + trace("""{"t":0,"k":"player","x":0.0,"y":64.0,"z":0.0}"""),
            "bom.rbrtrace",
            directory
        )
        assertEquals(1, result.summary.eventCount)
        assertTrue(result.file.isFile)
        assertEquals(directory.canonicalFile, result.file.parentFile.canonicalFile)

        val notDirectory = File(temp.root, "not-a-directory")
        notDirectory.writeText("plain file")
        try {
            AddonTraceImporter.convert(
                trace("""{"t":0,"k":"player","x":0.0,"y":64.0,"z":0.0}"""),
                "bad-dir.rbrtrace",
                notDirectory
            )
            fail("Expected directory creation error")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("Could not create replay directory"))
        }
    }

    @Test
    fun invalidTicksAndTickRateProduceWarnings() {
        val badRate = header.replace("\"tickRate\":20", "\"tickRate\":0")
        val rateResult = AddonTraceImporter.convert(
            badRate + "\n" + """{"t":5,"k":"player","x":0.0,"y":64.0,"z":0.0}""",
            "badrate.rbrtrace", File(temp.root, "out")
        )
        assertEquals(1, rateResult.warnings.size)
        assertTrue(rateResult.warnings[0].contains("tick rate was invalid"))
        // Clamped to 1 tick per second: tick 5 = 5,000,000 microseconds.
        assertEquals(5_000_000L, ReplayFormat.readRecording(rateResult.file).events[0].timestampUs)

        val nonIntegerRate = header.replace("\"tickRate\":20", "\"tickRate\":20.5")
        val nonIntegerResult = AddonTraceImporter.convert(
            nonIntegerRate + "\n" + """{"t":2,"k":"player","x":0.0,"y":64.0,"z":0.0}""",
            "fraction.rbrtrace", File(temp.root, "out")
        )
        assertTrue(nonIntegerResult.warnings.any { it.contains("tick rate was invalid") })

        val ticks = AddonTraceImporter.convert(
            trace(
                """{"t":10,"k":"player","x":0.0,"y":64.0,"z":0.0}""",
                """{"t":"abc","k":"player","x":1.0,"y":64.0,"z":0.0}""",
                """{"t":null,"k":"player","x":2.0,"y":64.0,"z":0.0}""",
                """{"t":2000000000,"k":"player","x":3.0,"y":64.0,"z":0.0}"""
            ),
            "ticks.rbrtrace", File(temp.root, "out")
        )
        assertTrue(ticks.warnings.any { it.contains("2 event tick value(s) were not valid numbers") })
        assertTrue(ticks.warnings.any { it.contains("1 event tick(s) exceeded the maximum supported tick") })
        val events = ReplayFormat.readRecording(ticks.file).events
        // Invalid ticks reuse tick 10; the oversized tick clamps to MAX_TICKS at 20 ticks/second.
        assertEquals(500_000L, events[0].timestampUs)
        assertEquals(500_000L, events[1].timestampUs)
        assertEquals(500_000L, events[2].timestampUs)
        assertEquals(1_000_000_000L * 50_000L, events[3].timestampUs)
    }

    @Test
    fun multipleConsecutiveImportsKeepDistinctCompleteFiles() {
        val directory = File(temp.root, "out")
        val text = trace(
            """{"t":0,"k":"note","note":"recording_started"}""",
            """{"t":2,"k":"player","x":0.0,"y":64.0,"z":0.0}""",
            """{"t":4,"k":"note","note":"recording_stopped"}"""
        )
        val names = ArrayList<String>()
        repeat(3) {
            val result = AddonTraceImporter.convert(text, "run.rbrtrace", directory)
            assertEquals(3, result.summary.eventCount)
            assertEquals(false, result.activeAtEnd)
            names.add(result.file.name)
        }
        assertEquals(listOf("run.rbr", "run (1).rbr", "run (2).rbr"), names)
        val library = ReplayLibrary(directory)
        assertEquals(3, library.list().size)
        for (clip in library.list()) {
            assertEquals(3, ReplayFormat.readRecording(clip.file).events.size)
        }
    }

    @Test
    fun entityMoveSamplesAreImportedAsEntityState() {
        val directory = File(temp.root, "out")
        val text = trace(
            """{"t":0,"k":"player","x":0.0,"y":64.0,"z":0.0,"yaw":0.0,"pitch":0.0,"onGround":true}""",
            """{"t":4,"k":"entity_move","id":"42","type":"minecraft:zombie","x":2.0,"y":64.0,"z":1.0,"yaw":90.0,"pitch":0.0,"dim":"minecraft:overworld"}"""
        )
        val result = AddonTraceImporter.convert(text, "move.rbrtrace", directory)
        val recording = ReplayFormat.readRecording(result.file)
        assertEquals(ReplayEventType.ENTITY_STATE, recording.events[1].type)
        assertTrue(recording.events[1].payload.contains("\"id\":\"42\""))
        assertTrue(recording.events[1].payload.contains("\"x\":2.0"))
        assertTrue(recording.events[0].payload.contains("\"onGround\":true"))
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
