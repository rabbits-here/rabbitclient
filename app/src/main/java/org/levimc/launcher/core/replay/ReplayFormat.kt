package org.levimc.launcher.core.replay

import com.google.gson.GsonBuilder
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

class ReplayFormatException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Raised when a recording would grow past its configured byte budget. */
class ReplayLimitException(message: String) : IOException(message)

sealed class ReplayRecoveryResult {
    /** The `.partial` file was already complete; it was validated and renamed to `.rbr`. */
    data class Recovered(val file: File, val summary: ReplaySummary) : ReplayRecoveryResult()

    /** Events before the damage were saved into a new `.rbr`; the damaged file is kept. */
    data class Salvaged(
        val file: File,
        val eventsKept: Int,
        val bytesDropped: Long,
        val damagedFile: File
    ) : ReplayRecoveryResult()

    data class Unrecoverable(val reason: String) : ReplayRecoveryResult()
}

/**
 * Rabbit Replay Recording format, `.rbr`, version 1.
 *
 * Layout (big-endian, like DataOutputStream):
 * ```
 * "RBR1"           4 bytes  magic
 * int              format version (1)
 * int              header JSON length
 * bytes            header JSON (UTF-8, [ReplayHeader])
 * repeated events:
 *   long           timestamp in microseconds from recording start (non-decreasing)
 *   int            event type code (ReplayEventType ordinal + 1)
 *   int            payload length
 *   bytes          payload UTF-8 (JSON)
 * index (at indexOffset):
 *   int            checkpoint count
 *   repeated:
 *     int          eventIndex (events applied before this snapshot)
 *     long         timestampUs
 *     int          snapshot length
 *     bytes        snapshot UTF-8 (JSON)
 *     long         byte offset of the next event record
 * trailer (fixed 32 bytes, last bytes of the file):
 *   long           indexOffset
 *   int            eventCount
 *   long           durationUs
 *   int            CRC32 of every byte before the trailer
 *   int            trailer magic 0x52425245 ("RBRE")
 *   int            reserved (0)
 * ```
 * A file is written to `<name>.rbr.partial`, flushed and synced, then renamed atomically to
 * `<name>.rbr`. The original recording is never modified by the editor.
 */
object ReplayFormat {
    const val MAGIC_TEXT = "RBR1"
    const val FORMAT_VERSION = 1
    const val PARTIAL_SUFFIX = ".partial"
    const val TRAILER_MAGIC = 0x52425245
    const val TRAILER_SIZE = 32
    private const val PREFIX_SIZE = 12 // magic + version + header length

    private val GSON = GsonBuilder().disableHtmlEscaping().create()

    @JvmStatic
    fun typeCode(type: ReplayEventType): Int = type.ordinal + 1

    @JvmStatic
    fun typeFromCode(code: Int): ReplayEventType? =
        ReplayEventType.values().getOrNull(code - 1)

    @JvmStatic
    fun partialFileFor(target: File): File = File(target.parentFile, target.name + PARTIAL_SUFFIX)

    // ---------------------------------------------------------------- writer

    /**
     * Streaming writer. Not thread-safe: [ReplayRecorder] serialises calls on its writer thread.
     */
    class Writer(
        final val target: File,
        private val header: ReplayHeader,
        private val maxBytes: Long = ReplayConstants.MAX_REPLAY_FILE_BYTES
    ) : AutoCloseable {
        private val partial = partialFileFor(target)
        private var output: FileOutputStream? = null
        private var buffered: BufferedOutputStream? = null
        private val crc = CRC32()
        private val checkpoints = ArrayList<IndexedCheckpoint>()
        private var eventCount = 0
        private var bytesWritten = 0L
        private var lastTimestampUs = Long.MIN_VALUE
        private var lastCheckpointIndex = -1
        private var finished = false

        private data class IndexedCheckpoint(
            val eventIndex: Int,
            val timestampUs: Long,
            val snapshot: String,
            val byteOffset: Long
        )

        init {
            if (!target.name.endsWith("." + ReplayConstants.EXT_RBR, ignoreCase = true)) {
                throw ReplayFormatException("Replay file must end with .${ReplayConstants.EXT_RBR}")
            }
            val parent = target.parentFile
            if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                throw IOException("Could not create replay directory: ${parent.path}")
            }
            if (partial.exists() && !partial.delete()) {
                throw IOException("Could not replace old partial recording: ${partial.name}")
            }
            val headerJson = GSON.toJson(header).toByteArray(StandardCharsets.UTF_8)
            if (headerJson.size > ReplayConstants.MAX_HEADER_BYTES) {
                throw ReplayLimitException("Replay header is too large")
            }
            val stream = FileOutputStream(partial)
            output = stream
            buffered = BufferedOutputStream(stream, 64 * 1024)
            writeRaw(MAGIC_TEXT.toByteArray(StandardCharsets.US_ASCII))
            writeInt(FORMAT_VERSION)
            writeInt(headerJson.size)
            writeRaw(headerJson)
        }

        val eventsWritten: Int get() = eventCount
        val currentBytes: Long get() = bytesWritten

        fun append(event: ReplayEvent) {
            check(!finished) { "Replay writer is already closed" }
            if (event.timestampUs < 0) {
                throw ReplayFormatException("Replay event timestamp is negative")
            }
            if (event.timestampUs < lastTimestampUs) {
                throw ReplayFormatException(
                    "Replay events must be in timestamp order (${event.timestampUs} < $lastTimestampUs)"
                )
            }
            if (eventCount >= ReplayConstants.MAX_EVENTS) {
                throw ReplayLimitException("Replay has too many events (limit ${ReplayConstants.MAX_EVENTS})")
            }
            val payload = event.payload.toByteArray(StandardCharsets.UTF_8)
            if (payload.size > ReplayConstants.MAX_EVENT_PAYLOAD_BYTES) {
                throw ReplayLimitException("Replay event payload is too large (${payload.size} bytes)")
            }
            val recordSize = 8L + 4L + 4L + payload.size
            if (bytesWritten + recordSize + TRAILER_SIZE > maxBytes) {
                throw ReplayLimitException("Replay file size limit reached (${maxBytes} bytes)")
            }
            writeLong(event.timestampUs)
            writeInt(typeCode(event.type))
            writeInt(payload.size)
            writeRaw(payload)
            lastTimestampUs = event.timestampUs
            eventCount++
        }

        /** Records a snapshot of engine state after [eventsWritten] events. */
        fun addCheckpoint(timestampUs: Long, snapshot: String) {
            check(!finished) { "Replay writer is already closed" }
            if (checkpoints.size >= ReplayConstants.MAX_CHECKPOINTS) {
                throw ReplayLimitException("Replay has too many checkpoints")
            }
            if (eventCount < lastCheckpointIndex) {
                throw ReplayFormatException("Checkpoints must follow event order")
            }
            val previous = checkpoints.lastOrNull()
            if (previous != null && (eventCount < previous.eventIndex || timestampUs < previous.timestampUs)) {
                throw ReplayFormatException("Checkpoints must be in event and time order")
            }
            val bytes = snapshot.toByteArray(StandardCharsets.UTF_8)
            if (bytes.size > ReplayConstants.MAX_SNAPSHOT_BYTES) {
                throw ReplayLimitException("Replay checkpoint snapshot is too large (${bytes.size} bytes)")
            }
            val estimatedIndex = 4L + checkpoints.sumOf { 4L + 8L + 4L + it.snapshot.toByteArray(StandardCharsets.UTF_8).size + 8L } + bytes.size + 24L
            if (bytesWritten + estimatedIndex + TRAILER_SIZE > maxBytes) {
                throw ReplayLimitException("Replay file size limit reached (${maxBytes} bytes)")
            }
            checkpoints.add(IndexedCheckpoint(eventCount, timestampUs, snapshot, bytesWritten))
            lastCheckpointIndex = eventCount
        }

        /** Writes index and trailer, syncs the file and renames it to the final `.rbr` name. */
        fun finish(): ReplaySummary {
            check(!finished) { "Replay writer is already closed" }
            if (eventCount == 0) {
                // An empty recording is valid: a player may leave the world before any event.
                lastTimestampUs = 0L
            }
            val durationUs = if (eventCount == 0) 0L else lastTimestampUs.coerceAtLeast(0L)
            flush()
            val indexOffset = bytesWritten
            val indexBuffer = ByteArrayOutputStream()
            val index = java.io.DataOutputStream(indexBuffer)
            index.writeInt(checkpoints.size)
            for (checkpoint in checkpoints) {
                val snapshot = checkpoint.snapshot.toByteArray(StandardCharsets.UTF_8)
                index.writeInt(checkpoint.eventIndex)
                index.writeLong(checkpoint.timestampUs)
                index.writeInt(snapshot.size)
                index.write(snapshot)
                index.writeLong(checkpoint.byteOffset)
            }
            index.flush()
            writeRaw(indexBuffer.toByteArray())
            val checksum = crc.value.toInt()
            val trailerBuffer = ByteArrayOutputStream(TRAILER_SIZE)
            val trailer = java.io.DataOutputStream(trailerBuffer)
            trailer.writeLong(indexOffset)
            trailer.writeInt(eventCount)
            trailer.writeLong(durationUs)
            trailer.writeInt(checksum)
            trailer.writeInt(TRAILER_MAGIC)
            trailer.writeInt(0)
            trailer.flush()
            val stream = output ?: throw IOException("Replay output is closed")
            buffered?.flush()
            stream.write(trailerBuffer.toByteArray())
            stream.flush()
            stream.fd.sync()
            buffered?.close()
            output = null
            buffered = null
            finished = true
            try {
                moveAtomically(partial, target)
            } catch (error: IOException) {
                throw ReplayFormatException("Could not finalize replay file: ${error.message}", error)
            }
            val size = target.length()
            return ReplaySummary(FORMAT_VERSION, header, eventCount, durationUs, checkpoints.size, size)
        }

        /** Closes and deletes the partial file. */
        fun abort() {
            if (finished) return
            finished = true
            try {
                buffered?.close()
            } catch (_: IOException) {
            }
            try {
                output?.close()
            } catch (_: IOException) {
            }
            buffered = null
            output = null
            partial.delete()
        }

        override fun close() {
            if (!finished) abort()
        }

        private fun writeInt(value: Int) {
            writeRaw(byteArrayOf(
                (value ushr 24).toByte(), (value ushr 16).toByte(),
                (value ushr 8).toByte(), value.toByte()
            ))
        }

        private fun writeLong(value: Long) {
            writeRaw(byteArrayOf(
                (value ushr 56).toByte(), (value ushr 48).toByte(),
                (value ushr 40).toByte(), (value ushr 32).toByte(),
                (value ushr 24).toByte(), (value ushr 16).toByte(),
                (value ushr 8).toByte(), value.toByte()
            ))
        }

        private fun writeRaw(bytes: ByteArray) {
            val sink = buffered ?: throw IOException("Replay output is closed")
            sink.write(bytes)
            crc.update(bytes)
            bytesWritten += bytes.size
        }

        private fun flush() {
            buffered?.flush()
        }
    }

    // ---------------------------------------------------------------- reader

    private data class Trailer(
        val indexOffset: Long,
        val eventCount: Int,
        val durationUs: Long,
        val checksum: Int
    )

    private data class Layout(
        val header: ReplayHeader,
        val eventsStart: Long,
        val trailer: Trailer,
        val checkpoints: List<ReplayCheckpoint>,
        val sizeBytes: Long
    )

    /** Validates the whole file (header, index, checksum) without loading events into memory. */
    @JvmStatic
    @Throws(ReplayFormatException::class)
    fun readSummary(file: File): ReplaySummary {
        val layout = readLayout(file)
        return ReplaySummary(
            formatVersion = FORMAT_VERSION,
            header = layout.header,
            eventCount = layout.trailer.eventCount,
            durationUs = layout.trailer.durationUs,
            checkpointCount = layout.checkpoints.size,
            sizeBytes = layout.sizeBytes
        )
    }

    /** Validates and loads every event and checkpoint. */
    @JvmStatic
    @Throws(ReplayFormatException::class)
    fun readRecording(file: File): ReplayRecording {
        val layout = readLayout(file)
        val checkpoints = layout.checkpoints
        val events = ArrayList<ReplayEvent>(minOf(layout.trailer.eventCount, 65_536))
        var lastTimestamp = Long.MIN_VALUE
        RandomAccessFile(file, "r").use { input ->
            input.seek(layout.eventsStart)
            var position = layout.eventsStart
            while (position < layout.trailer.indexOffset) {
                if (layout.trailer.indexOffset - position < 16L) {
                    throw ReplayFormatException("Replay event record is truncated")
                }
                val timestampUs = input.readLong()
                val typeCode = input.readInt()
                val payloadLength = input.readInt()
                position += 16L
                if (payloadLength < 0 || payloadLength > ReplayConstants.MAX_EVENT_PAYLOAD_BYTES) {
                    throw ReplayFormatException("Replay event payload length is invalid ($payloadLength)")
                }
                if (payloadLength > layout.trailer.indexOffset - position) {
                    throw ReplayFormatException("Replay event payload is truncated")
                }
                val type = typeFromCode(typeCode)
                    ?: throw ReplayFormatException("Replay event has an unknown type code ($typeCode)")
                if (timestampUs < 0) throw ReplayFormatException("Replay event timestamp is negative")
                if (timestampUs < lastTimestamp) {
                    throw ReplayFormatException("Replay events are out of timestamp order")
                }
                val payload = ByteArray(payloadLength)
                input.readFully(payload)
                position += payloadLength
                events.add(ReplayEvent(timestampUs, type, String(payload, StandardCharsets.UTF_8)))
                lastTimestamp = timestampUs
                if (events.size > ReplayConstants.MAX_EVENTS) {
                    throw ReplayFormatException("Replay has too many events")
                }
            }
            if (events.size != layout.trailer.eventCount) {
                throw ReplayFormatException(
                    "Replay event count mismatch: header says ${layout.trailer.eventCount}, file has ${events.size}"
                )
            }
        }
        return ReplayRecording(
            summary = ReplaySummary(
                FORMAT_VERSION, layout.header, layout.trailer.eventCount, layout.trailer.durationUs,
                checkpoints.size, layout.sizeBytes
            ),
            events = events,
            checkpoints = checkpoints
        )
    }

    @Throws(ReplayFormatException::class)
    private fun readLayout(file: File): Layout {
        if (!file.isFile) throw ReplayFormatException("Replay file does not exist")
        val size = file.length()
        if (size < PREFIX_SIZE + TRAILER_SIZE) {
            throw ReplayFormatException("Replay file is too small to be valid")
        }
        if (size > ReplayConstants.MAX_REPLAY_FILE_BYTES) {
            throw ReplayFormatException("Replay file is larger than the supported limit")
        }
        try {
            RandomAccessFile(file, "r").use { input ->
                val magic = ByteArray(4)
                input.readFully(magic)
                if (String(magic, StandardCharsets.US_ASCII) != MAGIC_TEXT) {
                    throw ReplayFormatException("Not a Rabbit replay (.rbr) file")
                }
                val version = input.readInt()
                if (version != FORMAT_VERSION) {
                    throw ReplayFormatException("Unsupported Rabbit replay version ($version)")
                }
                val headerLength = input.readInt()
                if (headerLength <= 0 || headerLength > ReplayConstants.MAX_HEADER_BYTES) {
                    throw ReplayFormatException("Replay header length is invalid ($headerLength)")
                }
                if (PREFIX_SIZE + headerLength.toLong() + TRAILER_SIZE > size) {
                    throw ReplayFormatException("Replay header is truncated")
                }
                val headerBytes = ByteArray(headerLength)
                input.readFully(headerBytes)
                val header = try {
                    GSON.fromJson(String(headerBytes, StandardCharsets.UTF_8), ReplayHeader::class.java)
                        ?: throw ReplayFormatException("Replay header is empty")
                } catch (error: ReplayFormatException) {
                    throw error
                } catch (error: Exception) {
                    throw ReplayFormatException("Replay header is damaged", error)
                }

                input.seek(size - TRAILER_SIZE)
                val indexOffset = input.readLong()
                val eventCount = input.readInt()
                val durationUs = input.readLong()
                val checksum = input.readInt()
                val trailerMagic = input.readInt()
                input.readInt() // reserved
                if (trailerMagic != TRAILER_MAGIC) {
                    throw ReplayFormatException("Replay file is incomplete or damaged (no trailer)")
                }
                if (eventCount < 0 || eventCount > ReplayConstants.MAX_EVENTS) {
                    throw ReplayFormatException("Replay event count is invalid ($eventCount)")
                }
                if (durationUs < 0) throw ReplayFormatException("Replay duration is invalid")
                val eventsStart = PREFIX_SIZE + headerLength.toLong()
                if (indexOffset < eventsStart || indexOffset > size - TRAILER_SIZE) {
                    throw ReplayFormatException("Replay index offset is invalid")
                }
                verifyChecksum(input, size - TRAILER_SIZE, checksum)

                val checkpoints = ArrayList<ReplayCheckpoint>()
                input.seek(indexOffset)
                val checkpointCount = input.readInt()
                if (checkpointCount < 0 || checkpointCount > ReplayConstants.MAX_CHECKPOINTS) {
                    throw ReplayFormatException("Replay checkpoint count is invalid ($checkpointCount)")
                }
                var previousIndex = -1
                var previousTime = Long.MIN_VALUE
                for (i in 0 until checkpointCount) {
                    if (size - 32 - input.filePointer < 20L) {
                        throw ReplayFormatException("Replay checkpoint index is truncated")
                    }
                    val eventIndex = input.readInt()
                    val timestampUs = input.readLong()
                    val snapshotLength = input.readInt()
                    if (eventIndex < 0 || eventIndex > eventCount || eventIndex < previousIndex) {
                        throw ReplayFormatException("Replay checkpoint index is invalid")
                    }
                    if (timestampUs < 0 || timestampUs < previousTime) {
                        throw ReplayFormatException("Replay checkpoint time is invalid")
                    }
                    if (snapshotLength < 0 || snapshotLength > ReplayConstants.MAX_SNAPSHOT_BYTES) {
                        throw ReplayFormatException("Replay checkpoint snapshot length is invalid")
                    }
                    if (size - 32 - input.filePointer < snapshotLength + 8L) {
                        throw ReplayFormatException("Replay checkpoint snapshot is truncated")
                    }
                    val snapshot = ByteArray(snapshotLength)
                    input.readFully(snapshot)
                    input.readLong() // byte offset of next event (informational)
                    checkpoints.add(ReplayCheckpoint(eventIndex, timestampUs, String(snapshot, StandardCharsets.UTF_8)))
                    previousIndex = eventIndex
                    previousTime = timestampUs
                }
                val indexEnd = input.filePointer
                if (indexEnd != size - TRAILER_SIZE) {
                    throw ReplayFormatException("Replay index size does not match the trailer")
                }
                return Layout(
                    header, eventsStart, Trailer(indexOffset, eventCount, durationUs, checksum),
                    checkpoints, size
                )
            }
        } catch (error: ReplayFormatException) {
            throw error
        } catch (error: IOException) {
            throw ReplayFormatException("Could not read replay: ${error.message}", error)
        }
    }

    private fun verifyChecksum(input: RandomAccessFile, length: Long, expected: Int) {
        input.seek(0)
        val crc = CRC32()
        val buffer = ByteArray(64 * 1024)
        var remaining = length
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read <= 0) break
            crc.update(buffer, 0, read)
            remaining -= read
        }
        if (remaining != 0L) throw ReplayFormatException("Replay file is truncated")
        if (crc.value.toInt() != expected) {
            throw ReplayFormatException("Replay checksum does not match. The file is damaged.")
        }
    }

    // ---------------------------------------------------------------- recovery

    /**
     * Recovers a `<name>.rbr.partial` file:
     * 1. If it is already a complete, valid recording, rename it to `<name>.rbr`.
     * 2. Otherwise keep every complete event written before the damage and write a new `.rbr`.
     * 3. If even the header is missing, return [ReplayRecoveryResult.Unrecoverable] and leave the
     *    partial file untouched.
     */
    @JvmStatic
    fun recoverPartial(partial: File): ReplayRecoveryResult {
        if (!partial.isFile) return ReplayRecoveryResult.Unrecoverable("Partial recording does not exist")
        if (!partial.name.endsWith(PARTIAL_SUFFIX)) {
            return ReplayRecoveryResult.Unrecoverable("Not a partial replay file")
        }
        val target = File(partial.parentFile, partial.name.removeSuffix(PARTIAL_SUFFIX))
        try {
            val recording = readRecording(partial)
            moveAtomically(partial, target)
            return ReplayRecoveryResult.Recovered(target, recording.summary)
        } catch (_: ReplayFormatException) {
            // Fall through to salvage below.
        }

        val header: ReplayHeader
        val events = ArrayList<ReplayEvent>()
        var consumed = 0L
        val originalLength = partial.length()
        try {
            RandomAccessFile(partial, "r").use { input ->
                val magic = ByteArray(4)
                if (originalLength < PREFIX_SIZE) {
                    return ReplayRecoveryResult.Unrecoverable("Partial recording is too short to contain a header")
                }
                input.readFully(magic)
                if (String(magic, StandardCharsets.US_ASCII) != MAGIC_TEXT) {
                    return ReplayRecoveryResult.Unrecoverable("Partial recording has no Rabbit replay header")
                }
                val version = input.readInt()
                if (version != FORMAT_VERSION) {
                    return ReplayRecoveryResult.Unrecoverable("Partial recording has unsupported version $version")
                }
                val headerLength = input.readInt()
                if (headerLength <= 0 || headerLength > ReplayConstants.MAX_HEADER_BYTES ||
                    PREFIX_SIZE + headerLength.toLong() > originalLength
                ) {
                    return ReplayRecoveryResult.Unrecoverable("Partial recording header is incomplete")
                }
                val headerBytes = ByteArray(headerLength)
                input.readFully(headerBytes)
                header = try {
                    GSON.fromJson(String(headerBytes, StandardCharsets.UTF_8), ReplayHeader::class.java)
                        ?: return ReplayRecoveryResult.Unrecoverable("Partial recording header is empty")
                } catch (error: Exception) {
                    return ReplayRecoveryResult.Unrecoverable("Partial recording header is damaged")
                }
                consumed = input.filePointer
                var lastTimestamp = Long.MIN_VALUE
                while (input.filePointer + 16 <= originalLength) {
                    val timestampUs = input.readLong()
                    val typeCode = input.readInt()
                    val payloadLength = input.readInt()
                    if (timestampUs < 0 || timestampUs < lastTimestamp) break
                    val type = typeFromCode(typeCode) ?: break
                    if (payloadLength < 0 || payloadLength > ReplayConstants.MAX_EVENT_PAYLOAD_BYTES) break
                    if (input.filePointer + payloadLength > originalLength) break
                    val payload = ByteArray(payloadLength)
                    input.readFully(payload)
                    events.add(ReplayEvent(timestampUs, type, String(payload, StandardCharsets.UTF_8)))
                    lastTimestamp = timestampUs
                    consumed = input.filePointer
                    if (events.size >= ReplayConstants.MAX_EVENTS) break
                }
            }
        } catch (error: IOException) {
            return ReplayRecoveryResult.Unrecoverable("Could not read partial recording: ${error.message}")
        }

        if (events.isEmpty()) {
            return ReplayRecoveryResult.Unrecoverable(
                "Partial recording has no complete events to recover (${originalLength} bytes)"
            )
        }

        return try {
            val recoveredHeader = header.copy(
                notes = listOf(header.notes, "Recovered from an incomplete recording").filter { it.isNotBlank() }.joinToString(" | ")
            )
            // Write to a separate staging file: the Writer's own .partial path is the damaged
            // source file for the normal target name, so it must not be reused here.
            val staging = File(partial.parentFile, target.name.removeSuffix("." + ReplayConstants.EXT_RBR) + ".recovered." + ReplayConstants.EXT_RBR)
            val summary = Writer(staging, recoveredHeader).use { writer ->
                for (event in events) writer.append(event)
                writer.finish()
            }
            moveAtomically(staging, target)
            val damaged = File(partial.parentFile, partial.name + ".damaged")
            moveAtomically(partial, damaged)
            ReplayRecoveryResult.Salvaged(target, summary.eventCount, originalLength - consumed, damaged)
        } catch (error: IOException) {
            ReplayRecoveryResult.Unrecoverable("Could not write recovered recording: ${error.message}")
        }
    }

    /** Finds and recovers every `*.rbr.partial` file in [directory]. */
    @JvmStatic
    fun recoverAllPartials(directory: File): List<Pair<File, ReplayRecoveryResult>> {
        val files = directory.listFiles { file ->
            file.isFile && file.name.endsWith("." + ReplayConstants.EXT_RBR + PARTIAL_SUFFIX)
        } ?: return emptyList()
        return files.sortedBy { it.name }.map { it to recoverPartial(it) }
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: UnsupportedOperationException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
