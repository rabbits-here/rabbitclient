package org.levimc.launcher.core.replay

import java.io.File
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Local `.rbr` recorder. It is storage-only: something must feed it real game events.
 *
 * The event producer never blocks on disk. Events go into a bounded queue and a single
 * writer thread appends them to the `.rbr.partial` file. When the queue is full, new events
 * are dropped and counted, so a slow disk cannot stall the caller. Timestamps come from a
 * monotonic clock and are clamped so the file stays in order.
 *
 * This class does not read Minecraft memory or hook the game. See docs/replay/FEASIBILITY.md.
 */
class ReplayRecorder(
    target: File,
    header: ReplayHeader,
    private val queueCapacity: Int = 4096,
    private val maxFileBytes: Long = ReplayConstants.MAX_REPLAY_FILE_BYTES,
    private val checkpointEnabled: Boolean = true,
    private val clockUs: () -> Long = { System.nanoTime() / 1000L }
) : AutoCloseable {

    private sealed interface Command {
        data class Event(val timestampUs: Long, val type: ReplayEventType, val payload: String) : Command
        data class Checkpoint(val timestampUs: Long, val snapshot: String) : Command
        data object Finish : Command
        data object Cancel : Command
    }

    private val targetFile = target
    private val header = header
    private val queue = ArrayBlockingQueue<Command>(queueCapacity.coerceAtLeast(1))

    @Volatile
    private var started = false
    @Volatile
    private var finishing = false
    @Volatile
    private var cancelled = false
    @Volatile
    private var startedAtUs = 0L
    @Volatile
    private var lastTimestampUs = -1L

    private val errorRef = AtomicReference<IOException?>(null)
    private val statsLock = Any()
    private var eventsWritten = 0
    private var eventsDropped = 0
    private var checkpointsWritten = 0
    private var bytesWritten = 0L
    private var overflowed = false

    private var writerThread: Thread? = null
    private var summary: ReplaySummary? = null

    val target: File get() = targetFile

    /** Starts the writer thread. Safe to call more than once. */
    @Synchronized
    fun start(): ReplayRecorder {
        if (started) return this
        startedAtUs = clockUs()
        lastTimestampUs = -1L
        started = true
        val thread = Thread({ runWriter() }, "rabbit-replay-recorder")
        thread.isDaemon = true
        writerThread = thread
        thread.start()
        return this
    }

    private fun elapsedUs(): Long {
        val now = clockUs() - startedAtUs
        return if (now < 0L) 0L else now
    }

    /**
     * Queues one event. Returns false when the queue is full (the event was dropped) or the
     * recorder is finishing, cancelled, or failed.
     */
    fun record(type: ReplayEventType, payload: String): Boolean {
        if (!started || finishing || cancelled || errorRef.get() != null) return false
        if (payload.toByteArray(Charsets.UTF_8).size > ReplayConstants.MAX_EVENT_PAYLOAD_BYTES) {
            errorRef.compareAndSet(null, ReplayLimitException("Replay event payload is too large"))
            return false
        }
        val timestamp = nextTimestamp()
        val accepted = queue.offer(Command.Event(timestamp, type, payload))
        if (!accepted) {
            synchronized(statsLock) {
                eventsDropped++
                overflowed = true
            }
        }
        return accepted
    }

    /** Queues a state snapshot if checkpoint support is on. */
    fun checkpoint(snapshot: String): Boolean {
        if (!checkpointEnabled || !started || finishing || cancelled || errorRef.get() != null) return false
        if (snapshot.toByteArray(Charsets.UTF_8).size > ReplayConstants.MAX_SNAPSHOT_BYTES) {
            errorRef.compareAndSet(null, ReplayLimitException("Replay checkpoint snapshot is too large"))
            return false
        }
        val timestamp = nextTimestamp()
        return queue.offer(Command.Checkpoint(timestamp, snapshot))
    }

    private fun nextTimestamp(): Long = synchronized(this) {
        val now = elapsedUs()
        val next = if (now < lastTimestampUs) lastTimestampUs else now
        lastTimestampUs = next
        next
    }

    fun stats(): ReplayRecorderStats = synchronized(statsLock) {
        ReplayRecorderStats(
            eventsWritten = eventsWritten,
            eventsDropped = eventsDropped,
            checkpointsWritten = checkpointsWritten,
            bytesWritten = bytesWritten,
            overflowed = overflowed,
            failed = errorRef.get() != null,
            lastError = errorRef.get()?.message
        )
    }

    @Throws(IOException::class)
    fun finish(): ReplaySummary {
        if (!started) throw IllegalStateException("Recorder was not started")
        finishing = true
        val thread = writerThread
        val queued = queue.offer(Command.Finish)
        if (!queued && thread != null) {
            // Queue is full: wait for the writer to drain, then enqueue Finish.
            var tries = 0
            while (!queue.offer(Command.Finish, 250, TimeUnit.MILLISECONDS)) {
                tries++
                if (thread != null && !thread.isAlive) break
                if (tries > 240) break
            }
        }
        thread?.join(30_000L)
        if (thread != null && thread.isAlive) {
            throw IOException("Replay writer did not finish in time")
        }
        errorRef.get()?.let { throw it }
        return summary ?: throw IOException("Replay writer stopped without a summary")
    }

    /** Stops and deletes the partial file. */
    fun cancel() {
        if (cancelled) return
        cancelled = true
        finishing = true
        val thread = writerThread
        if (thread != null) {
            queue.clear()
            queue.offer(Command.Cancel)
            thread.join(10_000L)
        } else {
            ReplayFormat.partialFileFor(targetFile).delete()
        }
    }

    override fun close() {
        if (!cancelled && writerThread?.isAlive == true && summary == null) cancel()
    }

    private fun runWriter() {
        var writer: ReplayFormat.Writer? = null
        try {
            writer = ReplayFormat.Writer(targetFile, header, maxFileBytes)
            while (true) {
                val command = queue.take()
                when (command) {
                    is Command.Event -> {
                        writer.append(ReplayEvent(command.timestampUs, command.type, command.payload))
                        synchronized(statsLock) {
                            eventsWritten++
                            bytesWritten = writer.currentBytes
                        }
                    }
                    is Command.Checkpoint -> {
                        writer.addCheckpoint(command.timestampUs, command.snapshot)
                        synchronized(statsLock) {
                            checkpointsWritten++
                            bytesWritten = writer.currentBytes
                        }
                    }
                    Command.Finish -> {
                        // Drain any events queued before Finish.
                        while (true) {
                            val pending = queue.poll() ?: break
                            when (pending) {
                                is Command.Event -> {
                                    writer.append(ReplayEvent(pending.timestampUs, pending.type, pending.payload))
                                    synchronized(statsLock) { eventsWritten++ }
                                }
                                is Command.Checkpoint -> {
                                    writer.addCheckpoint(pending.timestampUs, pending.snapshot)
                                    synchronized(statsLock) { checkpointsWritten++ }
                                }
                                else -> {}
                            }
                        }
                        val dropped = synchronized(statsLock) { eventsDropped }
                        if (dropped > 0) {
                            // Keep a note in the file so a later reader knows events were lost.
                            val last = writer.currentBytes
                            writer.append(
                                ReplayEvent(
                                    lastEventTimestamp(),
                                    ReplayEventType.RECORDER_NOTE,
                                    "{\"note\":\"recording_overflow\",\"dropped_events\":$dropped}"
                                )
                            )
                            synchronized(statsLock) { eventsWritten++ }
                        }
                        summary = writer.finish()
                        synchronized(statsLock) { bytesWritten = summary!!.sizeBytes }
                        return
                    }
                    Command.Cancel -> {
                        writer.abort()
                        return
                    }
                }
            }
        } catch (error: IOException) {
            errorRef.compareAndSet(null, error)
            try {
                writer?.abort()
            } catch (_: Exception) {
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            try {
                writer?.abort()
            } catch (_: Exception) {
            }
        } finally {
            synchronized(statsLock) { bytesWritten = maxOf(bytesWritten, writer?.currentBytes ?: 0L) }
        }
    }

    private fun lastEventTimestamp(): Long = synchronized(this) { lastTimestampUs.coerceAtLeast(0L) }

    companion object {
        /** Recovers every `.rbr.partial` left behind in [directory] after a crash. */
        fun recoverIncomplete(directory: File): List<Pair<File, ReplayRecoveryResult>> =
            ReplayFormat.recoverAllPartials(directory)
    }
}
