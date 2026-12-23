package org.levimc.launcher.core.replay

import com.google.gson.JsonParser
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayPlaybackPackTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val scripts = mapOf(
        "scripts/main.js" to "// main".toByteArray(),
        "scripts/trace.js" to "// trace".toByteArray(),
        "scripts/playback.js" to "// playback".toByteArray(),
        "scripts/playback_data.js" to "export const DATA = null;".toByteArray()
    )

    private fun payload(vararg pairs: Pair<String, Any>): String {
        val json = StringBuilder("{")
        pairs.forEachIndexed { index, (key, value) ->
            if (index > 0) json.append(',')
            json.append('"').append(key).append("\":")
            if (value is String) json.append('"').append(value.replace("\"", "\\\"")).append('"')
            else json.append(value)
        }
        json.append('}')
        return json.toString()
    }

    private fun recording(events: List<ReplayEvent>, durationUs: Long = 1000_000L): ReplayRecording {
        val summary = ReplaySummary(
            formatVersion = 1,
            header = ReplayHeader(
                minecraftVersion = "1.21.60", worldName = "Test World",
                playerName = "Steve", dimension = "minecraft:overworld"
            ),
            eventCount = events.size,
            durationUs = durationUs,
            checkpointCount = 0,
            sizeBytes = 0L
        )
        return ReplayRecording(summary, events, emptyList())
    }

    private fun sampleRecording(): ReplayRecording = recording(
        listOf(
            ReplayEvent(0L, ReplayEventType.PLAYER_STATE,
                payload("x" to 0.0, "y" to 64.0, "z" to 0.0, "yaw" to 0.0, "pitch" to 0.0,
                    "dim" to "minecraft:overworld", "onGround" to true)),
            ReplayEvent(100_000L, ReplayEventType.ENTITY_SPAWN,
                payload("id" to "42", "type" to "minecraft:zombie", "x" to 4.0, "y" to 64.0,
                    "z" to 0.0, "dim" to "minecraft:overworld")),
            ReplayEvent(200_000L, ReplayEventType.BLOCK_CHANGE,
                payload("action" to "break", "block" to "minecraft:stone", "x" to 5, "y" to 63,
                    "z" to 5, "dim" to "minecraft:overworld")),
            ReplayEvent(300_000L, ReplayEventType.BLOCK_CHANGE,
                payload("action" to "place", "block" to "minecraft:oak_planks", "x" to 6, "y" to 64,
                    "z" to 5, "dim" to "minecraft:overworld")),
            ReplayEvent(400_000L, ReplayEventType.ENTITY_STATE,
                payload("id" to "42", "type" to "minecraft:zombie", "x" to 6.0, "y" to 64.0,
                    "z" to 0.0, "yaw" to 90.0, "pitch" to 0.0)),
            ReplayEvent(500_000L, ReplayEventType.ENTITY_STATE,
                payload("id" to "42", "type" to "minecraft:zombie", "damage" to 3.0,
                    "cause" to "entityAttack")),
            ReplayEvent(600_000L, ReplayEventType.WORLD_STATE,
                payload("timeOfDay" to 18000, "dim" to "minecraft:overworld")),
            ReplayEvent(700_000L, ReplayEventType.WORLD_STATE,
                payload("weather" to "rain", "previous" to "clear", "dim" to "minecraft:overworld")),
            ReplayEvent(800_000L, ReplayEventType.ENTITY_DESPAWN,
                payload("id" to "42", "type" to "minecraft:zombie")),
            ReplayEvent(900_000L, ReplayEventType.PLAYER_STATE,
                payload("x" to 2.0, "y" to 65.0, "z" to 0.0, "yaw" to 90.0, "pitch" to 10.0,
                    "dim" to "minecraft:overworld", "jumping" to true)),
            ReplayEvent(950_000L, ReplayEventType.GAME_EVENT, payload("note" to "unsupported")),
            ReplayEvent(1000_000L, ReplayEventType.RECORDER_NOTE, payload("note" to "recording_stopped"))
        )
    )

    private fun embeddedData(files: Map<String, ByteArray>): com.google.gson.JsonObject {
        val module = String(files["scripts/playback_data.js"]!!, Charsets.UTF_8)
        assertTrue(module.startsWith("export const DATA = "))
        val json = module.removePrefix("export const DATA = ").trim().removeSuffix(";")
        return JsonParser.parseString(json).asJsonObject
    }

    @Test
    fun buildsPlaybackPackFromRecordedEventsWithCameraOptions() {
        val keys = listOf(
            CameraKeyframe(0L, 0.0, 70.0, 0.0, 0.0, 0.0, 60.0, CameraInterpolation.LINEAR),
            CameraKeyframe(1000L, 4.0, 72.0, 2.0, 90.0, 20.0, 90.0, CameraInterpolation.SMOOTHSTEP)
        )
        val result = ReplayPlaybackPack.buildFiles(
            scripts,
            sampleRecording(),
            keys,
            ReplayPlaybackPack.PlaybackOptions(250L, 2.0f, "keyframes", true)
        )

        assertEquals(11, result.eventCount)
        assertEquals(1, result.skippedEvents)
        assertTrue(result.dataBytes > 0)
        assertEquals(
            setOf(
                "manifest.json", "scripts/main.js", "scripts/trace.js",
                "scripts/playback.js", "scripts/playback_data.js"
            ),
            result.files.keys
        )

        val manifest = JsonParser.parseString(String(result.files["manifest.json"]!!, Charsets.UTF_8)).asJsonObject
        assertEquals(2, manifest.get("format_version").asInt)
        val header = manifest.getAsJsonObject("header")
        assertEquals("Rabbit Replay Player", header.get("name").asString)
        assertEquals("9a7c2f7e-6b1d-4b7a-8e5a-2c9f3d4e5a01", header.get("uuid").asString)
        assertEquals("[1,21,60]", header.getAsJsonArray("min_engine_version").toString())
        val dependency = manifest.getAsJsonArray("dependencies")[0].asJsonObject
        assertEquals("@minecraft/server", dependency.get("module_name").asString)
        assertEquals("1.17.0", dependency.get("version").asString)

        val data = embeddedData(result.files)
        assertEquals("RBRPLAY1", data.get("format").asString)
        assertEquals(11, data.getAsJsonArray("events").size())
        val events = data.getAsJsonArray("events").map { it.asJsonObject }
        assertEquals(listOf("player", "entity_spawn", "break", "place", "entity_move",
            "entity_hurt", "world", "weather", "entity_remove", "player", "note"),
            events.map { it.get("k").asString })
        assertEquals(0L, events.first().get("ms").asLong)
        assertEquals(1000L, events.last().get("ms").asLong)
        assertEquals("break", events[2].get("action")?.asString ?: events[2].get("k").asString)
        assertFalse(events[2].has("t"))
        val options = data.getAsJsonObject("options")
        assertEquals(250L, options.get("startMs").asLong)
        assertEquals(2.0f, options.get("speed").asFloat, 0.0001f)
        assertEquals("keyframes", options.get("cameraMode").asString)
        assertTrue(options.get("autoPlay").asBoolean)
        val keyframes = data.getAsJsonArray("cameraKeyframes")
        assertEquals(2, keyframes.size())
        assertEquals(60.0, keyframes[0].asJsonObject.get("fovDegrees").asDouble, 0.001)
        assertEquals("SMOOTHSTEP", keyframes[1].asJsonObject.get("interpolation").asString)
    }

    @Test
    fun exportsAtomicMcpackWithPlaybackScriptsAndData() {
        val result = ReplayPlaybackPack.buildFiles(
            scripts, sampleRecording(), emptyList(), ReplayPlaybackPack.PlaybackOptions()
        )
        val dir = File(temp.root, "exports")
        val file = ReplayPlaybackPack.exportMcpack(dir, result.files)
        assertEquals(ReplayPlaybackPack.MCPACK_NAME, file.name)
        assertTrue(file.isFile)
        assertFalse(File(dir, ".${ReplayPlaybackPack.MCPACK_NAME}.tmp").exists())
        ZipFile(file).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSortedSet()
            assertEquals(
                setOf(
                    "manifest.json", "scripts/main.js", "scripts/trace.js",
                    "scripts/playback.js", "scripts/playback_data.js"
                ),
                names
            )
            val data = String(zip.getInputStream(zip.getEntry("scripts/playback_data.js")).readBytes(), Charsets.UTF_8)
            assertTrue(data.contains("\"format\":\"RBRPLAY1\""))
        }
    }

    @Test
    fun actualRecordedFileRoundTripsIntoPlaybackData() {
        val file = File(temp.root, "recorded.rbr")
        val events = sampleRecording().events
        val summary = ReplayFormat.Writer(file, sampleRecording().summary.header).use { writer ->
            for (event in events) writer.append(event)
            writer.finish()
        }
        val loaded = ReplayFormat.readRecording(file)
        assertEquals(summary.eventCount, loaded.events.size)
        val result = ReplayPlaybackPack.buildFiles(
            scripts, loaded, emptyList(), ReplayPlaybackPack.PlaybackOptions()
        )
        val data = embeddedData(result.files)
        assertEquals(11, data.getAsJsonArray("events").size())

        // The existing transport consumes the same actual recorded file data.
        val sink = object : ReplayPlaybackSink {
            val applied = ArrayList<Long>()
            override fun reset() {}
            override fun restoreCheckpoint(snapshot: String) {}
            override fun applyEvent(event: ReplayEvent) { applied.add(event.timestampUs) }
        }
        val player = ReplayPlayer(loaded, sink)
        player.load()
        assertTrue(player.play())
        player.advance(350L)
        assertEquals(4, player.appliedEventCount)
        player.pause()
        val paused = player.position
        player.advance(500L)
        assertEquals(paused, player.position)
        player.setSpeed(2f)
        player.seekTo(200L)
        assertTrue(player.position <= 200L)
        assertTrue(player.play())
        player.advance(1000L)
        assertEquals(player.duration, player.position)
    }

    @Test
    fun corruptOrUnsupportedEventsAreSkippedAndNoEventsFails() {
        val mixed = recording(
            listOf(
                ReplayEvent(0L, ReplayEventType.PLAYER_STATE, "not json"),
                ReplayEvent(100L, ReplayEventType.PLAYER_STATE, payload("x" to 1.0, "y" to 64.0, "z" to 2.0)),
                ReplayEvent(200L, ReplayEventType.ENTITY_STATE, payload("id" to "e", "damage" to 1.0)),
                ReplayEvent(300L, ReplayEventType.WORLD_STATE, payload("weather" to "snow"))
            )
        )
        val result = ReplayPlaybackPack.buildFiles(
            scripts, mixed, emptyList(), ReplayPlaybackPack.PlaybackOptions(cameraMode = "invalid", speed = 99f)
        )
        assertEquals(2, result.eventCount)
        assertEquals(2, result.skippedEvents)
        val data = embeddedData(result.files)
        assertEquals("first_person", data.getAsJsonObject("options").get("cameraMode").asString)
        assertEquals(8.0f, data.getAsJsonObject("options").get("speed").asFloat, 0.001f)

        val none = recording(listOf(ReplayEvent(0L, ReplayEventType.GAME_EVENT, "{}")))
        try {
            ReplayPlaybackPack.buildFiles(scripts, none, emptyList(), ReplayPlaybackPack.PlaybackOptions())
            fail("Expected IOException for no playable events")
        } catch (error: java.io.IOException) {
            assertTrue(error.message!!.contains("no events", ignoreCase = true))
        }
    }

    @Test
    fun oversizedReplayAndMissingScriptAreRejectedClearly() {
        val events = (0 until 100).map { index ->
            ReplayEvent(index * 1000L, ReplayEventType.PLAYER_STATE,
                payload("x" to index.toDouble(), "y" to 64.0, "z" to 0.0))
        }
        try {
            ReplayPlaybackPack.buildFiles(
                scripts, recording(events), emptyList(), ReplayPlaybackPack.PlaybackOptions(),
                maxEmbeddedBytes = 100
            )
            fail("Expected size error")
        } catch (error: java.io.IOException) {
            assertTrue(error.message!!.contains("too large"))
        }
        try {
            ReplayPlaybackPack.buildFiles(
                scripts - "scripts/playback.js", sampleRecording(), emptyList(),
                ReplayPlaybackPack.PlaybackOptions()
            )
            fail("Expected missing asset error")
        } catch (error: java.io.IOException) {
            assertTrue(error.message!!.contains("playback.js"))
        }
    }

    @Test
    fun playbackPackInstallsIntoOwnFolderWithoutTouchingRecorderPack() {
        val root = File(temp.root, "development_behavior_packs").apply { assertTrue(mkdirs()) }
        val recorder = File(root, ReplayAddonInstaller.PACK_FOLDER).apply { assertTrue(mkdirs()) }
        File(recorder, "manifest.json").writeText("recorder marker")
        val built = ReplayPlaybackPack.buildFiles(
            scripts, sampleRecording(), emptyList(), ReplayPlaybackPack.PlaybackOptions()
        )
        val installed = ReplayAddonInstaller.installIntoRoot(
            root = root, assets = built.files, folder = ReplayPlaybackPack.PACK_FOLDER
        )
        assertNotNull(installed)
        assertEquals("recorder marker", File(recorder, "manifest.json").readText())
        val player = File(root, ReplayPlaybackPack.PACK_FOLDER)
        assertTrue(File(player, "scripts/playback.js").isFile)
        assertTrue(File(player, "scripts/playback_data.js").readText().contains("RBRPLAY1"))
        assertTrue(File(player, "manifest.json").readText().contains("Rabbit Replay Player"))
        val leftovers = root.listFiles().orEmpty().filter { it.name.startsWith(".rabbit_replay_player.") }
        assertTrue("no staging folders may remain: $leftovers", leftovers.isEmpty())
    }

    @Test
    fun largeReplayBuildsWithinLimit() {
        val events = (0 until 20000).map { index ->
            ReplayEvent(index * 50_000L, ReplayEventType.PLAYER_STATE,
                payload("x" to index * 0.05, "y" to 64.0, "z" to 0.0, "yaw" to index % 360,
                    "pitch" to 0.0, "dim" to "minecraft:overworld"))
        }
        val result = ReplayPlaybackPack.buildFiles(
            scripts, recording(events, events.last().timestampUs), emptyList(),
            ReplayPlaybackPack.PlaybackOptions()
        )
        assertEquals(20000, result.eventCount)
        assertNotNull(embeddedData(result.files).getAsJsonArray("events"))
    }
}
