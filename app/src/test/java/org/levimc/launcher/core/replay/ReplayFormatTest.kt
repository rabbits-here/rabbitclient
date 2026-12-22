package org.levimc.launcher.core.replay

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayFormatTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val header = ReplayHeader(
        minecraftVersion = "1.26.70.3",
        worldName = "Test World",
        playerName = "Rabbit",
        dimension = "overworld",
        recordedAtEpochMs = 1_700_000_000_000L
    )

    @Test
    fun writeAndReadRoundTrip() {
        val file = File(temp.root, "roundtrip.rbr")
        val writer = ReplayFormat.Writer(file, header)
        writer.append(event(0, ReplayEventType.WORLD_BOOTSTRAP, "{\"seed\":42}"))
        writer.append(event(100_000, ReplayEventType.PLAYER_STATE, "{\"x\":1.5}"))
        writer.addCheckpoint(100_000, "{\"snapshot\":\"two-events\"}")
        writer.append(event(500_000, ReplayEventType.BLOCK_CHANGE, "{\"pos\":[1,2,3]}"))
        val written = writer.finish()

        assertEquals(3, written.eventCount)
        assertEquals(500_000L, written.durationUs)
        assertEquals(1, written.checkpointCount)
        assertTrue(file.isFile)
        assertFalse(ReplayFormat.partialFileFor(file).exists())

        val recording = ReplayFormat.readRecording(file)
        assertEquals(3, recording.events.size)
        assertEquals("{\"seed\":42}", recording.events[0].payload)
        assertEquals(ReplayEventType.BLOCK_CHANGE, recording.events[2].type)
        assertEquals(500L, recording.summary.durationMs)
        assertEquals(1, recording.checkpoints.size)
        assertEquals(2, recording.checkpoints[0].eventIndex)
        assertEquals("{\"snapshot\":\"two-events\"}", recording.checkpoints[0].snapshot)
    }

    @Test
    fun writerRejectsNonDirectoryParent() {
        val parent = File(temp.root, "not-a-folder")
        parent.writeText("plain file")
        try {
            ReplayFormat.Writer(File(parent, "clip.rbr"), header)
            fail("Expected IOException")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("Could not create replay directory"))
        }
    }

    @Test
    fun emptyRecordingIsValid() {
        val file = File(temp.root, "empty.rbr")
        val writer = ReplayFormat.Writer(file, header)
        val summary = writer.finish()
        assertEquals(0, summary.eventCount)
        assertEquals(0L, summary.durationUs)
        val recording = ReplayFormat.readRecording(file)
        assertTrue(recording.events.isEmpty())
    }

    @Test
    fun writerRejectsWrongExtension() {
        try {
            ReplayFormat.Writer(File(temp.root, "clip.flrreplay"), header)
            fail("Expected ReplayFormatException")
        } catch (error: ReplayFormatException) {
            assertTrue(error.message!!.contains(".rbr"))
        }
    }

    @Test
    fun writerRejectsOutOfOrderEvents() {
        val file = File(temp.root, "order.rbr")
        val writer = ReplayFormat.Writer(file, header)
        writer.append(event(500_000, ReplayEventType.PLAYER_STATE, "{}"))
        try {
            writer.append(event(400_000, ReplayEventType.PLAYER_STATE, "{}"))
            fail("Expected ReplayFormatException")
        } catch (error: ReplayFormatException) {
            assertTrue(error.message!!.contains("timestamp order"))
        } finally {
            writer.abort()
        }
        assertFalse(file.exists())
    }

    @Test
    fun writerHonoursSizeLimit() {
        val file = File(temp.root, "limit.rbr")
        val writer = ReplayFormat.Writer(file, header, maxBytes = 512L)
        try {
            val payload = "x".repeat(200)
            repeat(10) { writer.append(event(it * 1000L, ReplayEventType.GAME_EVENT, payload)) }
            fail("Expected ReplayLimitException")
        } catch (error: ReplayLimitException) {
            assertTrue(error.message!!.contains("size limit"))
        } finally {
            writer.abort()
        }
        assertFalse(file.exists())
        assertFalse(ReplayFormat.partialFileFor(file).exists())
    }

    @Test
    fun rejectsBadMagic() {
        val file = validFile("magic.rbr")
        RandomAccessFile(file, "rw").use { it.seek(0); it.write("XXXX".toByteArray(StandardCharsets.US_ASCII)) }
        val message = expectFormatError(file)
        assertTrue(message, message.contains("Not a Rabbit replay"))
    }

    @Test
    fun rejectsUnsupportedVersion() {
        val file = validFile("version.rbr")
        RandomAccessFile(file, "rw").use { it.seek(4); it.writeInt(2) }
        val message = expectFormatError(file)
        assertTrue(message, message.contains("Unsupported Rabbit replay version"))
    }

    @Test
    fun rejectsCorruptChecksum() {
        val file = validFile("corrupt.rbr")
        // Flip a byte inside the event payload area (after the prefix + header).
        val offset = 20L
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(offset)
            val original = raf.readByte().toInt()
            raf.seek(offset)
            raf.writeByte(original xor 0x55)
        }
        val message = expectFormatError(file)
        assertTrue(message, message.contains("checksum") || message.contains("damaged"))
    }

    @Test
    fun rejectsTruncatedFile() {
        val file = validFile("truncated.rbr")
        RandomAccessFile(file, "rw").use { it.setLength(it.length() - 10) }
        val message = expectFormatError(file)
        assertTrue(message, message.contains("incomplete") || message.contains("trailer") || message.contains("damaged"))
    }

    @Test
    fun rejectsFileSmallerThanHeaderAndTrailer() {
        val file = File(temp.root, "tiny.rbr")
        file.writeBytes(byteArrayOf(1, 2, 3))
        val message = expectFormatError(file)
        assertTrue(message, message.contains("too small"))
    }

    @Test
    fun rejectsEventCountMismatch() {
        val file = File(temp.root, "count.rbr")
        writeRawRecording(file, byteArrayOf(), zeroCheckpointIndex(), eventCount = 3, durationUs = 0L)
        val message = expectFormatError(file)
        assertTrue(message, message.contains("count mismatch"))
    }

    @Test
    fun rejectsUnknownEventTypeAndOutOfOrderEvents() {
        val unknown = File(temp.root, "unknown-type.rbr")
        val badType = record(1000L, 99, "{}".toByteArray())
        writeRawRecording(unknown, badType, zeroCheckpointIndex(), eventCount = 1, durationUs = 1000L)
        assertTrue(expectFormatError(unknown).contains("unknown type code"))

        val unordered = File(temp.root, "unordered.rbr")
        val events = record(2000L, 1, "{}".toByteArray()) + record(1000L, 1, "{}".toByteArray())
        writeRawRecording(unordered, events, zeroCheckpointIndex(), eventCount = 2, durationUs = 2000L)
        assertTrue(expectFormatError(unordered).contains("order"))
    }

    @Test
    fun rejectsOversizedFile() {
        val file = File(temp.root, "huge.rbr")
        RandomAccessFile(file, "rw").use { it.setLength(ReplayConstants.MAX_REPLAY_FILE_BYTES + 1) }
        val message = expectFormatError(file)
        assertTrue(message, message.contains("larger than"))
    }

    @Test
    fun readSummaryDoesNotLoadEventsIntoMemoryObject() {
        val file = validFile("summary.rbr")
        val summary = ReplayFormat.readSummary(file)
        assertEquals(3, summary.eventCount)
        assertEquals("Test World", summary.header.worldName)
        assertEquals("1.26.70.3", summary.header.minecraftVersion)
        assertEquals(1, summary.checkpointCount)
    }

    @Test
    fun partialWithCompleteRecordingIsRenamed() {
        val finalFile = File(temp.root, "complete.rbr")
        writeValid(finalFile)
        val partial = ReplayFormat.partialFileFor(finalFile)
        assertTrue(finalFile.renameTo(partial))
        assertFalse(finalFile.exists())

        val result = ReplayFormat.recoverPartial(partial)
        assertTrue(result is ReplayRecoveryResult.Recovered)
        result as ReplayRecoveryResult.Recovered
        assertEquals(3, result.summary.eventCount)
        assertTrue(finalFile.isFile)
        assertFalse(partial.exists())
    }

    @Test
    fun truncatedPartialSalvagesCompleteEventsAndKeepsDamagedCopy() {
        val partial = File(temp.root, "crashed.rbr.partial")
        // Header + three complete events + a truncated fourth record.
        val headerJson = "{\"app\":\"Rabbit Client\",\"worldName\":\"Crash\"}".toByteArray(StandardCharsets.UTF_8)
        val bytes = ByteArrayOutputStream()
        val data = DataOutputStream(bytes)
        data.write("RBR1".toByteArray(StandardCharsets.US_ASCII))
        data.writeInt(1)
        data.writeInt(headerJson.size)
        data.write(headerJson)
        data.write(record(0L, 1, "{\"n\":0}".toByteArray()))
        data.write(record(1000L, 2, "{\"n\":1}".toByteArray()))
        data.write(record(2000L, 5, "{\"n\":2}".toByteArray()))
        val fourth = record(3000L, 1, "{\"n\":3}".toByteArray())
        data.write(fourth, 0, fourth.size / 2)
        FileOutputStream(partial).use { it.write(bytes.toByteArray()) }

        val result = ReplayFormat.recoverPartial(partial)
        assertTrue("Expected Salvaged but was $result", result is ReplayRecoveryResult.Salvaged)
        result as ReplayRecoveryResult.Salvaged
        assertEquals(3, result.eventsKept)
        assertTrue(result.bytesDropped > 0)
        assertTrue(result.file.isFile)
        assertTrue(result.damagedFile.isFile)
        assertFalse(partial.exists())

        val recording = ReplayFormat.readRecording(result.file)
        assertEquals(3, recording.events.size)
        assertEquals(2000L, recording.events.last().timestampUs)
        assertTrue(recording.summary.header.notes.contains("Recovered"))
    }

    @Test
    fun partialWithoutHeaderIsUnrecoverableAndKept() {
        val partial = File(temp.root, "garbage.rbr.partial")
        partial.writeBytes("not a replay at all".toByteArray(StandardCharsets.UTF_8))
        val result = ReplayFormat.recoverPartial(partial)
        assertTrue(result is ReplayRecoveryResult.Unrecoverable)
        assertTrue(partial.exists())
        assertFalse(File(temp.root, "garbage.rbr").exists())
    }

    @Test
    fun partialWithHeaderButNoEventsIsUnrecoverable() {
        val partial = File(temp.root, "noevents.rbr.partial")
        val headerJson = "{\"app\":\"Rabbit Client\"}".toByteArray(StandardCharsets.UTF_8)
        val bytes = ByteArrayOutputStream()
        val data = DataOutputStream(bytes)
        data.write("RBR1".toByteArray(StandardCharsets.US_ASCII))
        data.writeInt(1)
        data.writeInt(headerJson.size)
        data.write(headerJson)
        data.write(record(1000L, 1, "{\"n\":0}".toByteArray()), 0, 10)
        partial.writeBytes(bytes.toByteArray())
        val result = ReplayFormat.recoverPartial(partial)
        assertTrue(result is ReplayRecoveryResult.Unrecoverable)
        assertTrue(partial.exists())
    }

    @Test
    fun recoverAllPartialsFindsOnlyPartialFiles() {
        writeValid(File(temp.root, "a.rbr"))
        val partial = File(temp.root, "b.rbr.partial")
        partial.writeBytes("broken".toByteArray())
        val results = ReplayFormat.recoverAllPartials(temp.root)
        assertEquals(1, results.size)
        assertEquals(partial.name, results[0].first.name)
    }

    @Test
    fun rejectsNonPartialFileForRecovery() {
        val result = ReplayFormat.recoverPartial(File(temp.root, "normal.rbr"))
        assertTrue(result is ReplayRecoveryResult.Unrecoverable)
    }

    private fun byteArrayOf(vararg bytes: Byte) = bytes

    private fun zeroCheckpointIndex(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).also { it.writeInt(0) }.flush()
        return bytes.toByteArray()
    }

    private fun event(timestampUs: Long, type: ReplayEventType, payload: String) =
        ReplayEvent(timestampUs, type, payload)

    private fun validFile(name: String): File {
        val file = File(temp.root, name)
        writeValid(file)
        return file
    }

    private fun writeValid(file: File) {
        val writer = ReplayFormat.Writer(file, header)
        writer.append(event(0, ReplayEventType.WORLD_BOOTSTRAP, "{\"seed\":42}"))
        writer.append(event(100_000, ReplayEventType.PLAYER_STATE, "{\"x\":1.5}"))
        writer.addCheckpoint(100_000, "{\"snapshot\":\"two-events\"}")
        writer.append(event(500_000, ReplayEventType.BLOCK_CHANGE, "{\"pos\":[1,2,3]}"))
        writer.finish()
    }

    private fun record(timestampUs: Long, typeCode: Int, payload: ByteArray): ByteArray {
        val bytes = ByteArrayOutputStream()
        val data = DataOutputStream(bytes)
        data.writeLong(timestampUs)
        data.writeInt(typeCode)
        data.writeInt(payload.size)
        data.write(payload)
        return bytes.toByteArray()
    }

    /** Builds a structurally custom `.rbr` file with a valid checksum. */
    private fun writeRawRecording(
        file: File,
        eventsBytes: ByteArray,
        indexBytes: ByteArray,
        eventCount: Int,
        durationUs: Long
    ) {
        val headerJson = "{\"app\":\"Rabbit Client\"}".toByteArray(StandardCharsets.UTF_8)
        val prefix = ByteArrayOutputStream()
        val prefixData = DataOutputStream(prefix)
        prefixData.write("RBR1".toByteArray(StandardCharsets.US_ASCII))
        prefixData.writeInt(1)
        prefixData.writeInt(headerJson.size)
        prefixData.write(headerJson)
        val body = ByteArrayOutputStream()
        body.write(prefix.toByteArray())
        body.write(eventsBytes)
        val indexOffset = body.size().toLong()
        body.write(indexBytes)
        val crc = CRC32()
        val beforeTrailer = body.toByteArray()
        crc.update(beforeTrailer)
        val trailer = ByteArrayOutputStream()
        val trailerData = DataOutputStream(trailer)
        trailerData.writeLong(indexOffset)
        trailerData.writeInt(eventCount)
        trailerData.writeLong(durationUs)
        trailerData.writeInt(crc.value.toInt())
        trailerData.writeInt(ReplayFormat.TRAILER_MAGIC)
        trailerData.writeInt(0)
        body.write(trailer.toByteArray())
        FileOutputStream(file).use { it.write(body.toByteArray()) }
    }

    private fun expectFormatError(file: File): String {
        try {
            ReplayFormat.readRecording(file)
            fail("Expected ReplayFormatException for ${file.name}")
        } catch (error: ReplayFormatException) {
            return error.message ?: ""
        }
        return ""
    }
}
