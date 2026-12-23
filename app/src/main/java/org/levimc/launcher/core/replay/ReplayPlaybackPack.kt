package org.levimc.launcher.core.replay

import android.content.Context
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds, installs and exports a real Bedrock playback behavior pack from Rabbit `.rbr`
 * replay data. The pack uses the stable Script API to teleport the player, apply tracked
 * block changes, spawn/move/remove entities, change time/weather and drive the free camera.
 *
 * This is playback inside the current test world, not a copy of the saved world. The pack
 * restores blocks, entities, input, camera and time when playback stops.
 */
object ReplayPlaybackPack {
    const val ASSET_ROOT = "replay/rabbit_replay_bp"
    const val PACK_FOLDER = "rabbit_replay_player"
    const val MCPACK_NAME = "RabbitReplayPlayer.mcpack"
    const val PLAYBACK_FORMAT = "RBRPLAY1"
    const val MIN_MINECRAFT_VERSION = "1.21.60"
    const val REQUIRED_SCRIPT_MODULE = "1.17.0"
    const val PACK_VERSION = "1.1.0"
    const val MAX_EMBEDDED_BYTES = 12 * 1024 * 1024

    const val HEADER_UUID = "9a7c2f7e-6b1d-4b7a-8e5a-2c9f3d4e5a01"
    const val DATA_UUID = "9a7c2f7e-6b1d-4b7a-8e5a-2c9f3d4e5a02"
    const val SCRIPT_UUID = "9a7c2f7e-6b1d-4b7a-8e5a-2c9f3d4e5a03"
    @JvmField
    val CAMERA_MODES = listOf("first_person", "free", "keyframes", "off")

    private val SCRIPT_FILES = listOf(
        "scripts/main.js", "scripts/trace.js", "scripts/playback.js", "scripts/playback_data.js"
    )
    private val GSON = GsonBuilder().disableHtmlEscaping().create()

    data class PlaybackOptions(
        val startMs: Long = 0L,
        val speed: Float = 1.0f,
        val cameraMode: String = "first_person",
        val autoPlay: Boolean = true
    )

    data class BuildResult(
        val files: Map<String, ByteArray>,
        val eventCount: Int,
        val skippedEvents: Int,
        val dataBytes: Int
    )

    data class ExportResult(
        val installed: Boolean,
        val directory: String?,
        val mcpack: File,
        val message: String,
        val eventCount: Int,
        val skippedEvents: Int
    )

    /** Raw RBRTRACE1/RBRPLAY1-compatible playback data (also used by tests without Android). */
    @JvmStatic
    @Throws(IOException::class)
    internal fun buildPlaybackData(
        recording: ReplayRecording,
        keyframes: List<CameraKeyframe>,
        options: PlaybackOptions
    ): Pair<JsonObject, Int> {
        val events = JsonArray()
        var skipped = 0
        for (event in recording.events) {
            val converted = convertEvent(event)
            if (converted != null) events.add(converted) else skipped++
        }
        if (events.size() == 0) {
            throw IOException("Replay has no events that Script API playback can apply")
        }
        val header = JsonObject()
        header.addProperty("format", "RBRTRACE1")
        header.addProperty("addonVersion", PACK_VERSION)
        header.addProperty("moduleVersion", REQUIRED_SCRIPT_MODULE)
        header.addProperty("minecraftVersion", recording.summary.header.minecraftVersion)
        header.addProperty("world", recording.summary.header.worldName)
        header.addProperty("player", recording.summary.header.playerName)
        header.addProperty("dimension", recording.summary.header.dimension.ifBlank { "minecraft:overworld" })
        header.addProperty("recordedAtMs", recording.summary.header.recordedAtEpochMs)
        header.addProperty("tickRate", 20)
        header.addProperty("sampleIntervalTicks", 2)
        header.addProperty("durationMs", recording.summary.durationMs)
        header.addProperty("partialData", true)

        val data = JsonObject()
        data.addProperty("format", PLAYBACK_FORMAT)
        data.add("header", header)
        data.add("events", events)

        val keyArray = JsonArray()
        for (key in keyframes.sortedBy { it.timeMs }) {
            val item = JsonObject()
            item.addProperty("timeMs", key.timeMs.coerceAtLeast(0L))
            item.addProperty("x", key.x)
            item.addProperty("y", key.y)
            item.addProperty("z", key.z)
            item.addProperty("yawDegrees", key.yawDegrees)
            item.addProperty("pitchDegrees", key.pitchDegrees)
            item.addProperty("fovDegrees", key.fovDegrees.coerceIn(30.0, 120.0))
            item.addProperty("interpolation", key.interpolation.name)
            keyArray.add(item)
        }
        data.add("cameraKeyframes", keyArray)

        val opts = JsonObject()
        opts.addProperty("startMs", options.startMs.coerceAtLeast(0L))
        opts.addProperty("speed", ReplaySpeed.normalize(options.speed))
        opts.addProperty("cameraMode", options.cameraMode.takeIf { it in CAMERA_MODES } ?: "first_person")
        opts.addProperty("autoPlay", options.autoPlay)
        data.add("options", opts)
        return data to skipped
    }

    @JvmStatic
    @Throws(IOException::class)
    internal fun buildFiles(
        scriptAssets: Map<String, ByteArray>,
        recording: ReplayRecording,
        keyframes: List<CameraKeyframe>,
        options: PlaybackOptions,
        maxEmbeddedBytes: Int = MAX_EMBEDDED_BYTES
    ): BuildResult {
        val (data, skipped) = buildPlaybackData(recording, keyframes, options)
        val dataJson = GSON.toJson(data)
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
        val dataModule = "export const DATA = $dataJson;\n"
        val dataBytes = dataModule.toByteArray(StandardCharsets.UTF_8)
        if (dataBytes.size > maxEmbeddedBytes) {
            throw IOException(
                "Replay is too large to embed in a playback pack " +
                    "(${dataBytes.size} bytes, limit $maxEmbeddedBytes bytes)"
            )
        }
        val files = LinkedHashMap<String, ByteArray>()
        files["manifest.json"] = manifestJson().toByteArray(StandardCharsets.UTF_8)
        for (relative in SCRIPT_FILES) {
            val bytes = if (relative == "scripts/playback_data.js") dataBytes else scriptAssets[relative]
            if (bytes == null) throw IOException("Missing bundled playback asset: $relative")
            files[relative] = bytes
        }
        val eventCount = data.getAsJsonArray("events").size()
        return BuildResult(files, eventCount, skipped, dataBytes.size)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun buildFilesFromContext(
        context: Context,
        recording: ReplayRecording,
        keyframes: List<CameraKeyframe>,
        options: PlaybackOptions,
        maxEmbeddedBytes: Int = MAX_EMBEDDED_BYTES
    ): BuildResult {
        val scripts = SCRIPT_FILES.associateWith { relative ->
            context.assets.open("$ASSET_ROOT/$relative").use { it.readBytes() }
        }
        return buildFiles(scripts, recording, keyframes, options, maxEmbeddedBytes)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun exportMcpack(directory: File, files: Map<String, ByteArray>): File {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Could not create playback export directory")
        }
        val target = File(directory, MCPACK_NAME)
        val temp = File(directory, ".$MCPACK_NAME.tmp")
        try {
            ZipOutputStream(FileOutputStream(temp)).use { zip ->
                for (relative in files.keys.sorted()) {
                    val bytes = files[relative] ?: continue
                    val entry = ZipEntry(relative)
                    entry.time = 0L
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            try {
                Files.move(
                    temp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
        return target
    }

    /**
     * Installs the playback pack into Minecraft's development folder when writable and also
     * writes RabbitReplayPlayer.mcpack so the user can share it with Minecraft.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun installOrExport(
        context: Context,
        recording: ReplayRecording,
        keyframes: List<CameraKeyframe>,
        options: PlaybackOptions
    ): ExportResult {
        val built = buildFilesFromContext(context, recording, keyframes, options)
        val mcpack = exportMcpack(ReplayAddonInstaller.exportedDirectory(context), built.files)
        ReplayRecorderStatusStore.recordPlaybackPack(context, mcpack.absolutePath)
        for (root in ReplayAddonInstaller.defaultInstallRoots()) {
            val destination = ReplayAddonInstaller.installIntoRoot(root, built.files, folder = PACK_FOLDER)
            if (destination != null) {
                return ExportResult(
                    installed = true,
                    directory = destination.absolutePath,
                    mcpack = mcpack,
                    message = "Playback pack installed to ${destination.absolutePath}. " +
                        "Enable Rabbit Replay Player in the test world. Run /scriptevent rbr:play, " +
                        "or let it auto-play when the pack option is on.",
                    eventCount = built.eventCount,
                    skippedEvents = built.skippedEvents
                )
            }
        }
        return ExportResult(
            installed = false,
            directory = null,
            mcpack = mcpack,
            message = "Could not write into Minecraft's data folder. Exported $MCPACK_NAME. " +
                "Open it with Minecraft or copy it into development_behavior_packs, then enable " +
                "Rabbit Replay Player in a test world and run /scriptevent rbr:play.",
            eventCount = built.eventCount,
            skippedEvents = built.skippedEvents
        )
    }

    @JvmStatic
    fun manifestJson(): String {
        val manifest = JsonObject()
        manifest.addProperty("format_version", 2)
        val header = JsonObject()
        header.addProperty("name", "Rabbit Replay Player")
        header.addProperty(
            "description",
            "Plays a recording prepared by Rabbit Client: player movement, blocks, entities, " +
                "world time/weather and free camera. Uses @minecraft/server 1.17.0. Test worlds only."
        )
        header.addProperty("uuid", HEADER_UUID)
        header.add("version", intArray(1, 1, 0))
        header.add("min_engine_version", intArray(1, 21, 60))
        manifest.add("header", header)

        val modules = JsonArray()
        val dataModule = JsonObject()
        dataModule.addProperty("type", "data")
        dataModule.addProperty("uuid", DATA_UUID)
        dataModule.add("version", intArray(1, 1, 0))
        modules.add(dataModule)
        val scriptModule = JsonObject()
        scriptModule.addProperty("type", "script")
        scriptModule.addProperty("language", "javascript")
        scriptModule.addProperty("entry", "scripts/main.js")
        scriptModule.addProperty("uuid", SCRIPT_UUID)
        scriptModule.add("version", intArray(1, 1, 0))
        modules.add(scriptModule)
        manifest.add("modules", modules)

        val dependencies = JsonArray()
        val dependency = JsonObject()
        dependency.addProperty("module_name", "@minecraft/server")
        dependency.addProperty("version", REQUIRED_SCRIPT_MODULE)
        dependencies.add(dependency)
        manifest.add("dependencies", dependencies)
        return GSON.toJson(manifest)
    }

    private fun intArray(vararg values: Int): JsonArray {
        val array = JsonArray()
        for (value in values) array.add(value)
        return array
    }

    private fun copyFields(source: JsonObject, target: JsonObject) {
        for ((key, value) in source.entrySet()) {
            if (key == "t" || key == "k" || key == "action") continue
            target.add(key, value)
        }
    }

    private fun JsonObject.string(key: String): String? {
        val value = get(key) ?: return null
        if (!value.isJsonPrimitive) return null
        return try {
            value.asString
        } catch (_: Exception) {
            null
        }
    }

    private fun JsonObject.hasFiniteNumber(key: String): Boolean {
        val value = get(key) ?: return false
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return false
        return value.asDouble.isFinite()
    }

    private fun convertEvent(event: ReplayEvent): JsonObject? {
        val payload = try {
            JsonParser.parseString(event.payload).asJsonObject
        } catch (_: Exception) {
            return null
        }
        val target = JsonObject()
        val kind: String
        when (event.type) {
            ReplayEventType.PLAYER_STATE -> {
                if (!payload.hasFiniteNumber("x") || !payload.hasFiniteNumber("y") ||
                    !payload.hasFiniteNumber("z")
                ) return null
                kind = "player"
            }
            ReplayEventType.BLOCK_CHANGE -> {
                kind = when (payload.string("action")) {
                    "break" -> "break"
                    "place" -> "place"
                    else -> return null
                }
            }
            ReplayEventType.ENTITY_SPAWN -> {
                if (payload.string("id").isNullOrBlank() || payload.string("type").isNullOrBlank()) return null
                kind = "entity_spawn"
            }
            ReplayEventType.ENTITY_DESPAWN -> {
                if (payload.string("id").isNullOrBlank()) return null
                kind = "entity_remove"
            }
            ReplayEventType.ENTITY_STATE -> {
                if (payload.string("id").isNullOrBlank()) return null
                kind = if (payload.has("damage")) "entity_hurt" else if (payload.hasFiniteNumber("x") &&
                    payload.hasFiniteNumber("y") && payload.hasFiniteNumber("z")
                ) "entity_move" else return null
            }
            ReplayEventType.WORLD_STATE -> {
                kind = if (payload.has("weather")) {
                    val weather = payload.string("weather")?.lowercase()
                    if (weather != "clear" && weather != "rain" && weather != "thunder") return null
                    "weather"
                } else {
                    if (!payload.hasFiniteNumber("timeOfDay")) return null
                    "world"
                }
            }
            ReplayEventType.RECORDER_NOTE -> kind = "note"
            else -> return null
        }
        target.addProperty("ms", event.timestampUs / 1000L)
        target.addProperty("k", kind)
        copyFields(payload, target)
        return target
    }
}
