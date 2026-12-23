package org.levimc.launcher.core.replay

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.TreeMap

class AddonTraceException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Converts a trace from the Bedrock Script API add-on recorder
 * (`tools/replay-addon/rabbit_replay_bp`) into a Rabbit `.rbr` recording.
 *
 * The trace is PARTIAL data: sampled player pose (every 2 ticks by default), player block
 * break/place events, nearby entity movement events and world time/weather. It has no full
 * world snapshot and no client-only state. The imported `.rbr` keeps that fact in its header
 * notes. Rabbit can play this data back with the Script API pack (player teleport, tracked
 * block changes, nearby entities, free camera and FOV commands) in a test world.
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
    private const val MAX_CHAT_CHUNKS = 100_000
    private val CHAT_SEQ_PATTERN = Regex("""^(\d+)/(\d+)\|""")

    private data class ChatChunk(val start: Boolean, val chunk: String)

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

    /** Checks whether bytes/text at the start of a selected file look like an add-on trace. */
    @JvmStatic
    fun looksLikeTraceContent(prefix: String): Boolean {
        val text = prefix.removePrefix("\uFEFF").trimStart()
        if (text.isEmpty()) return false
        if (text.contains(CHAT_PREFIX) || text.contains(CHAT_CONT_PREFIX)) return true
        return text.startsWith("{") && text.contains("\"format\"") && text.contains(MAGIC)
    }

    /**
     * Returns the trace text. If [raw] contains chat export chunks (`RBR|` starts a trace line,
     * `RBR+|` continues a long line), it joins them. Numbered chunks (`RBR|1/57|...`) are
     * collected by number so exact duplicates are ignored, out-of-order pages are sorted,
     * missing chunks fail with a clear error, and conflicting duplicates fail. Legacy
     * unnumbered chunks are still accepted. Text that already starts with `{` is used as is.
     */
    @JvmStatic
    fun extractText(raw: String): String {
        // A UTF-8 BOM is accepted by looksLikeTraceContent(); strip it here too so a file
        // with a BOM reaches the trace parser instead of failing as a non-JSON header.
        val trimmed = raw.removePrefix("\uFEFF").trim()
        if (trimmed.startsWith("{")) return trimmed
        if (!raw.contains(CHAT_PREFIX) && !raw.contains(CHAT_CONT_PREFIX)) return trimmed
        val chunks = TreeMap<Int, ChatChunk>()
        var total = -1
        var sawSequenced = false
        var sawLegacy = false
        val legacy = StringBuilder()
        var legacyLineStarted = false
        for (line in raw.lineSequence()) {
            val text = line.trim()
            val contIndex = text.indexOf(CHAT_CONT_PREFIX)
            val start: Boolean
            val payload: String
            if (contIndex >= 0) {
                start = false
                payload = text.substring(contIndex + CHAT_CONT_PREFIX.length)
            } else {
                val index = text.indexOf(CHAT_PREFIX)
                if (index < 0) continue
                start = true
                payload = text.substring(index + CHAT_PREFIX.length)
            }
            if (payload == "END") {
                // Legacy exports stop at END. Numbered pages can be copied in any order, so a
                // final page's END marker must not hide an earlier page pasted after it.
                if (sawLegacy && !sawSequenced) break
                continue
            }
            val match = CHAT_SEQ_PATTERN.find(payload)?.takeIf { it.range.first == 0 }
            if (match != null) {
                val seq: Int
                val count: Int
                try {
                    seq = match.groupValues[1].toInt()
                    count = match.groupValues[2].toInt()
                } catch (error: NumberFormatException) {
                    throw AddonTraceException("Invalid chat chunk number in export line", error)
                }
                if (seq < 1 || count < 1 || seq > count || count > MAX_CHAT_CHUNKS) {
                    throw AddonTraceException("Invalid chat chunk number in export line")
                }
                if (sawLegacy) throw AddonTraceException("Mixed numbered and legacy chat export lines")
                sawSequenced = true
                if (total < 0) total = count else if (total != count) {
                    throw AddonTraceException("Chat lines come from different exports")
                }
                val chunk = payload.substring(match.value.length)
                val previous = chunks[seq]
                if (previous != null) {
                    if (previous.start == start && previous.chunk == chunk) continue
                    throw AddonTraceException("Duplicate chat chunk $seq has different data")
                }
                chunks[seq] = ChatChunk(start, chunk)
                continue
            }
            if (sawSequenced) throw AddonTraceException("Mixed numbered and legacy chat export lines")
            sawLegacy = true
            if (!start) {
                if (!legacyLineStarted) {
                    throw AddonTraceException(
                        "Chat export is missing earlier chunks (continuation before first RBR| line)"
                    )
                }
                legacy.append(payload)
            } else {
                if (legacy.isNotEmpty()) legacy.append('\n')
                legacy.append(payload)
                legacyLineStarted = true
            }
        }
        if (sawSequenced) {
            if (total <= 0) throw AddonTraceException("Chat export has no trace chunks")
            val missing = ArrayList<Int>()
            for (seq in 1..total) if (!chunks.containsKey(seq)) missing.add(seq)
            if (missing.isNotEmpty()) {
                throw AddonTraceException("Chat export is missing chunk(s): ${formatMissingChunks(missing)}")
            }
            val out = StringBuilder()
            var lineStarted = false
            for (seq in 1..total) {
                val item = chunks.getValue(seq)
                if (item.start) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append(item.chunk)
                    lineStarted = true
                } else {
                    if (!lineStarted) {
                        throw AddonTraceException(
                            "Chat export is missing the start of a trace line (chunk $seq)"
                        )
                    }
                    out.append(item.chunk)
                }
            }
            return out.toString().trim()
        }
        if (!sawLegacy) throw AddonTraceException("Chat export has no trace lines")
        return legacy.toString().trim()
    }

    private fun formatMissingChunks(missing: List<Int>): String {
        val ranges = ArrayList<String>()
        var start = missing[0]
        var previous = start
        for (index in 1 until missing.size) {
            val value = missing[index]
            if (value == previous + 1) {
                previous = value
                continue
            }
            ranges.add(if (start == previous) "$start" else "$start-$previous")
            start = value
            previous = value
        }
        ranges.add(if (start == previous) "$start" else "$start-$previous")
        return ranges.joinToString(", ")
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

        val warnings = ArrayList<String>()
        val tickRateValue = header.get("tickRate")
        val rawTickRate = header.number("tickRate")
        val tickRate: Int = when {
            tickRateValue == null -> DEFAULT_TICK_RATE
            rawTickRate != null && rawTickRate.isFinite() &&
                rawTickRate >= 1.0 && rawTickRate <= 1000.0 &&
                rawTickRate == rawTickRate.toInt().toDouble() -> {
                val value = rawTickRate.toInt()
                if (value != DEFAULT_TICK_RATE) {
                    warnings.add("Trace tick rate is $value; timestamps use that tick rate")
                }
                value
            }
            else -> {
                val clamped = (rawTickRate?.takeIf { it.isFinite() }?.toInt() ?: DEFAULT_TICK_RATE)
                    .coerceIn(1, 1000)
                warnings.add("Trace tick rate was invalid and was clamped to $clamped")
                clamped
            }
        }
        val tickUs = 1_000_000L / tickRate

        val addonVersion = header.string("addonVersion")
        val moduleVersion = header.string("moduleVersion")
        val sourceInfo = listOf(
            addonVersion.takeIf { it.isNotBlank() }?.let { "add-on $it" },
            moduleVersion.takeIf { it.isNotBlank() }?.let { "@minecraft/server $it" }
        ).filterNotNull().joinToString(", ")
        val replayHeader = ReplayHeader(
            minecraftVersion = header.string("minecraftVersion").ifBlank { "unknown (Bedrock Script API)" },
            worldName = header.string("world"),
            playerName = header.string("player"),
            dimension = header.string("dimension"),
            recordedAtEpochMs = header.number("recordedAtMs")?.toLong() ?: 0L,
            notes = "Imported from a Bedrock Script API add-on trace. Partial data: sampled player " +
                "pose, block changes, nearby entities and world state only; no full world snapshot " +
                "or client-only state." + if (sourceInfo.isEmpty()) "" else " Source: $sourceInfo."
        )

        // File.mkdirs() returns false when the directory already exists. Check isDirectory.
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Could not create replay directory")
        }
        val base = safeBaseName(displayName)
        val target = uniqueDestination(directory, base + "." + ReplayConstants.EXT_RBR)

        var skipped = 0
        var clampedTicks = 0
        var invalidTicks = 0
        var oversizedTicks = 0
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
                        lastEventNote = null
                        continue
                    }
                    val kind = event.string("k")
                    val type = when (kind) {
                        "player" -> ReplayEventType.PLAYER_STATE
                        "break", "place" -> ReplayEventType.BLOCK_CHANGE
                        "entity_spawn" -> ReplayEventType.ENTITY_SPAWN
                        "entity_remove" -> ReplayEventType.ENTITY_DESPAWN
                        "entity_move", "entity_hurt" -> ReplayEventType.ENTITY_STATE
                        "world", "weather" -> ReplayEventType.WORLD_STATE
                        "note" -> ReplayEventType.RECORDER_NOTE
                        else -> {
                            skipped++
                            lastEventNote = null
                            continue
                        }
                    }
                    val tickValue = event.get("t")
                    val rawTickNumber = event.number("t")
                    val rawTick = rawTickNumber?.takeIf { it.isFinite() }?.toLong()
                    if (tickValue != null && (rawTickNumber == null || !rawTickNumber.isFinite())) {
                        invalidTicks++
                    }
                    var ticks = if (tickValue != null && rawTick == null) {
                        lastTicks
                    } else {
                        (rawTick ?: lastTicks).coerceAtLeast(0L)
                    }
                    if (rawTick != null && (rawTick < 0L || ticks < lastTicks)) clampedTicks++
                    if (ticks > MAX_TICKS) {
                        oversizedTicks++
                        ticks = MAX_TICKS
                    }
                    if (ticks < lastTicks) ticks = lastTicks
                    lastTicks = ticks
                    var timestampUs = ticks * tickUs
                    if (timestampUs < lastTimestampUs) timestampUs = lastTimestampUs
                    lastTimestampUs = timestampUs

                    val payload = JsonObject()
                    for ((key, value) in event.entrySet()) {
                        if (key == "t" || key == "k") continue
                        payload.add(key, value)
                    }
                    if (kind == "break" || kind == "place") payload.addProperty("action", kind)
                    writer.append(ReplayEvent(timestampUs, type, GSON.toJson(payload)))
                    // Keep the last valid recorder note across normal events. A trace with
                    // recording_started and later player samples is still recording at export
                    // time because it has no stop/limit note. A damaged/skipped line resets the
                    // note above so the end state becomes unknown instead of a false claim.
                    if (kind == "note") lastEventNote = event.string("note").ifBlank { null }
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
        if (invalidTicks > 0) {
            warnings.add("$invalidTicks event tick value(s) were not valid numbers; the previous tick was used")
        }
        if (clampedTicks > 0) {
            warnings.add("$clampedTicks event tick(s) were negative or out of order; timestamps were clamped to keep event order")
        }
        if (oversizedTicks > 0) {
            warnings.add("$oversizedTicks event tick(s) exceeded the maximum supported tick and were clamped")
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
