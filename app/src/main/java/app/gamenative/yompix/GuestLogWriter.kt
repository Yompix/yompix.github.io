package app.gamenative.yompix

import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import timber.log.Timber

/**
 * Ignyx Play: writes the game's output (Wine, DXVK, the Vulkan wrapper) to the session log on a thread of
 * its own, through one open, buffered file.
 *
 * Before, every output line was appended with File.appendText on the thread that reads the game's
 * stdout/stderr: an open, a write and a close (plus a size check) per line, on shared storage. In bursts
 * (texture streaming makes the wrapper print a line per texture copy, thousands a second) that reader
 * fell behind, the 64 KB pipe filled, and the game's own thread that printed the line blocked in write()
 * until the reader caught up: a frame stall with the GPU idle. Now the reader only hands the line to an
 * in-memory queue and never waits; the file gets the same lines, in the same order, written in batches.
 *
 * The file is flushed whenever the queue is empty, so a reader of the log (the crash helper, the report)
 * sees every line that has arrived. If the queue ever fills (far beyond normal output), lines are skipped
 * rather than stalling the game, and a note with the number of skipped lines goes into the log.
 */
object GuestLogWriter {
    private const val TAG = "GuestLogWriter"

    /** The size limit of a normal session's log, as before (a debug run has none). */
    private const val DEFAULT_LIMIT_CHARS = 16_000_000L

    /** At most this many characters wait in memory (~16 MB); more output than that is skipped. */
    private const val MAX_QUEUED_CHARS = 8_000_000L
    private const val MAX_BATCH_LINES = 4096
    private const val IDLE_POLL_MS = 500L

    private val queue = LinkedBlockingQueue<String>()
    private val queuedChars = AtomicLong()
    private val skipped = AtomicLong()
    private val lock = Any()

    // Guarded by lock.
    private var out: Writer? = null
    private var writtenChars = 0L
    private var limitChars = DEFAULT_LIMIT_CHARS
    private var thread: Thread? = null

    /** Starts writing to [file] (appending), closing the previous session's log first. */
    fun start(file: File, unlimited: Boolean) {
        synchronized(lock) {
            closeLocked()
            skipped.set(0)
            writtenChars = if (file.exists()) file.length() else 0L
            limitChars = if (unlimited) Long.MAX_VALUE else DEFAULT_LIMIT_CHARS
            out = runCatching {
                BufferedWriter(OutputStreamWriter(FileOutputStream(file, true), Charsets.UTF_8), 64 * 1024)
            }.onFailure { Timber.tag(TAG).w(it, "Could not open the session log") }.getOrNull()
            ensureThreadLocked()
        }
    }

    /** Hands one output line to the writer. Never blocks the caller. */
    fun offer(line: String) {
        val size = line.length + 1L
        if (queuedChars.get() + size > MAX_QUEUED_CHARS) {
            skipped.incrementAndGet()
            return
        }
        queuedChars.addAndGet(size)
        queue.offer(line)
    }

    /** Writes every line received so far to the file. For readers of the log (report, crash helper). */
    fun flush() {
        synchronized(lock) {
            drainLocked(Int.MAX_VALUE)
            noteSkippedLocked()
            flushLocked()
        }
    }

    /** Writes what is left and closes the log. */
    fun close() {
        synchronized(lock) { closeLocked() }
    }

    private fun closeLocked() {
        drainLocked(Int.MAX_VALUE)
        noteSkippedLocked()
        runCatching { out?.close() }
        out = null
    }

    private fun ensureThreadLocked() {
        if (thread?.isAlive == true) return
        thread = Thread({ loop() }, "guest-log-writer").apply {
            isDaemon = true
            start()
        }
    }

    private fun loop() {
        while (true) {
            try {
                val first = queue.poll(IDLE_POLL_MS, TimeUnit.MILLISECONDS)
                synchronized(lock) {
                    if (first != null) {
                        queuedChars.addAndGet(-(first.length + 1L))
                        writeLocked(first)
                        drainLocked(MAX_BATCH_LINES)
                    }
                    noteSkippedLocked()
                    // Caught up: put everything on disk, so the log is current for anyone who reads it.
                    if (queue.isEmpty()) flushLocked()
                }
            } catch (_: InterruptedException) {
                return
            } catch (e: Throwable) {
                Timber.tag(TAG).w(e, "Session log writer error")
            }
        }
    }

    private fun drainLocked(max: Int) {
        var n = 0
        while (n < max) {
            val line = queue.poll() ?: return
            queuedChars.addAndGet(-(line.length + 1L))
            writeLocked(line)
            n++
        }
    }

    private fun writeLocked(line: String) {
        val w = out ?: return
        if (writtenChars >= limitChars) return
        try {
            w.write(line)
            w.write('\n'.code)
            writtenChars += line.length + 1L
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Session log write failed; logging stops for this session")
            runCatching { w.close() }
            out = null
        }
    }

    private fun noteSkippedLocked() {
        val n = skipped.getAndSet(0)
        if (n > 0) writeLocked("[ignyx] $n log lines skipped: the game printed faster than the log could be written")
    }

    private fun flushLocked() {
        val w = out ?: return
        try {
            w.flush()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Session log flush failed; logging stops for this session")
            runCatching { w.close() }
            out = null
        }
    }
}
