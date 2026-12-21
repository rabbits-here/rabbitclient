package org.levimc.launcher.core.replay

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

class AddonTraceException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Converts a trace from the Bedrock Script API add-on recorder
 * (`tools/replay-addon/rabbit_replay_bp`) into a Rabbit `.rbr` recording.
 *
 * The trace is PARTIAL data: sampled player pose (every 2 ticks by default), player block
 * break/place events, nearby entity events and world time. It has no camera control, no full
 * world snapshot and no client-only state. The imported `.rbr` keeps that fact in its header
 * notes. Playback stays unavailable, because no runtime can rebuild the world from this data.
 *
 * Accepted input:
 * - the raw trace text (header JSON line + one event JSON line per line), or
 * - copied chat export lines that contain `RBR|` chunks, ending with `RBR|END`.
 */
object AddonTraceImporter {
    const val EXT_TRACE = "rbrtrace"
    const val MAGIC = "RBRTRACE1"
    const val CHAT_PREFIX = "RBR|"
    const val CHAT_CONT_PREFIX = "RBR+|"
    const val MAX_TRACE_CHARS = 4 * 1024 * 1024
    private const val DEFAULT_TICK_RATE = 20
    private const val MAX_TICKS = 1_000_000_000L

    private val GSON = GsonBuilder().disableHtmlEscaping().create()

    data class Result(
        val file: File,
        val summary: ReplaySummary,
        val warnings: List<String>,
        /** true = trace ends with `recording_started`, false = clean stop/limit, null = unknown. */
        val activeAtEnd: Boolean? = null,
        val lastNote: String? = null
    )

    @JvmStatic
    fun isTraceName(name: String?): Boolean =
        name != null && name.endsWith("." + EXT_TRACE, ignoreCase = true)

    /**
     * Returns the trace text. If [raw] contains chat export chunks (`RBR|` starts a trace line,
     * `RBR+|` continues a long line), it joins them until `RBR|END`. Text that already starts
     * with `{` is used as is.
     */
    @JvmStatic
    fun extractText(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) return trimmed
        if (!raw.contains(CHAT_PREFIX) && !raw.contains(CHAT_CONT_PREFIX)) return trimmed
        val builder = StringBuilder()
        for (line in raw.lineSequence()) {
            val text = line.trim()
            val contIndex = text.indexOf(CHAT_CONT_PREFIX)
            if (contIndex >= 0) {
                builder.append(text.substring(contIndex + CHAT_CONT_PREFIX.length))
                continue
            }
            val index = text.indexOf(CHAT_PREFIX)
            if (index < 0) continue
            val chunk = text.substring(index + CHAT_PREFIX.length)
            if (chunk == "END") break
            if (builder.isNotEmpty()) builder.append('\n')
            builder.append(chunk)
        }
        val joined = builder.toString().trim()
        return if (joined.isEmpty()) trimmed else joined
    }

    @JvmStatic
    @Throws(IOException::class)
    fun convert(rawText: String, displayName: String?, directory: File): Result {
        val text = extractText(rawText)
        if (text.isEmpty()) throw AddonTraceException("Add-on trace is empty")
        if (text.length > MAX_TRACE_CHARS) {
            throw AddonTraceException("Add-on trace is too large (limit $MAX_TRACE_CHARS characters)")
        }
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) throw AddonTraceException("Add-on trace is empty")

        val header = try {
            JsonParser.parseString(lines[0]).asJsonObject
        } catch (error: Exception) {
            throw AddonTraceException("Add-on trace header is not valid JSON", error)
        }
        if (header.string("format") != MAGIC) {
            throw AddonTraceException("Not a Rabbit add-on trace (missing $MAGIC header)")
        }

        val tickRate = (header.number("tickRate")?.toInt() ?: DEFAULT_TICK_RATE).coerceIn(1, 1000)
        val tickUs = 1_000_000L / tickRate
        val warnings = ArrayList<String>()
        if (tickRate != DEFAULT_TICK_RATE) {
            warnings.add("Trace tick rate is $tickRate; timestamps use that tick rate")
        }

        val replayHeader = ReplayHeader(
            minecraftVersion = header.string("minecraftVersion").ifBlank { "unknown (Bedrock Script API)" },
            worldName = header.string("world"),
            playerName = header.string("player"),
            dimension = header.string("dimension"),
            recordedAtEpochMs = header.number("recordedAtMs")?.toLong() ?: 0L,
            notes = "Imported from a Bedrock Script API add-on trace. Partial data: sampled player " +
                "pose and script events only; no camera control, no world snapshot, no full " +
                "tick-accurate state."
        )

        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create replay directory")
        }
        val base = safeBaseName(displayName)
        val target = uniqueDestination(directory, base + "." + ReplayConstants.EXT_RBR)

        var skipped = 0
        var lastTicks = 0L
        var lastTimestampUs = 0L
        var lastEventNote: String? = null
        val summary: ReplaySummary = try {
            ReplayFormat.Writer(target, replayHeader).use { writer ->
                for (index in 1 until lines.size) {
                    val event = try {
                        JsonParser.parseString(lines[index]).asJsonObject
                    } catch (_: Exception) {
                        skipped++
                        continue
                    }
                    val kind = event.string("k")
                    val type = when (kind) {
                        "player" -> ReplayEventType.PLAYER_STATE
                        "break", "place" -> ReplayEventType.BLOCK_CHANGE
                        "entity_spawn" -> ReplayEventType.ENTITY_SPAWN
                        "entity_remove" -> ReplayEventType.ENTITY_DESPAWN
                        "entity_hurt" -> ReplayEventType.ENTITY_STATE
                        "world", "weather" -> ReplayEventType.WORLD_STATE
                        "note" -> ReplayEventType.RECORDER_NOTE
                        else -> {
                            skipped++
                            continue
                        }
                    }
                    val ticks = (event.number("t")?.toLong() ?: lastTicks).coerceAtLeast(0L)
                    lastTicks = ticks
                    var timestampUs = if (ticks > MAX_TICKS) Long.MAX_VALUE / 2 else ticks * tickUs
                    if (timestampUs < lastTimestampUs) timestampUs = lastTimestampUs
                    lastTimestampUs = timestampUs

                    val payload = JsonObject()
                    for ((key, value) in event.entrySet()) {
                        if (key == "t" || key == "k") continue
                        payload.add(key, value)
                    }
                    if (kind == "break" || kind == "place") payload.addProperty("action", kind)
                    writer.append(ReplayEvent(timestampUs, type, GSON.toJson(payload)))
                    lastEventNote = if (kind == "note") event.string("note").ifBlank { null } else null
                }
                if (writer.eventsWritten == 0) {
                    writer.abort()
                    throw AddonTraceException("Add-on trace has no events")
                }
                writer.finish()
            }
        } catch (error: IOException) {
            target.delete()
            throw error
        }
        if (skipped > 0) {
            warnings.add("$skipped trace lines were skipped (unknown or damaged event kind)")
        }
        val activeAtEnd = when (lastEventNote) {
            "recording_started" -> true
            "recording_stopped", "event_limit_reached" -> false
            else -> null
        }
        return Result(target, summary, warnings, activeAtEnd, lastEventNote)
    }

    private fun safeBaseName(displayName: String?): String {
        val raw = displayName?.trim().orEmpty()
        val withoutExtension = if (isTraceName(raw)) raw.substringBeforeLast('.') else raw
        return withoutExtension
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .replace(Regex("\\.{2,}"), "_")
            .trim()
            .trimStart('.')
            .ifBlank { "addon-trace" }
            .take(80)
    }

    private fun uniqueDestination(directory: File, name: String): File {
        val first = File(directory, name)
        if (!first.exists()) return first
        val stem = name.substringBeforeLast('.')
        val extension = name.substringAfterLast('.')
        var index = 1
        while (true) {
            val candidate = File(directory, "$stem ($index).$extension")
            if (!candidate.exists()) return candidate
            index++
        }
    }

    private fun JsonObject.string(key: String): String {
        val value = get(key) ?: return ""
        return if (value.isJsonPrimitive) value.asString else ""
    }

    private fun JsonObject.number(key: String): Double? {
        val value = get(key) ?: return null
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return null
        return value.asDouble
    }

    @Suppress("unused")
    private fun String.utf8Size(): Int = toByteArray(StandardCharsets.UTF_8).size
}
