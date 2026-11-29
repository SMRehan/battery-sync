package com.rehansyed.batterysync.shared

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Progress maths and the chunked copy loop used to stream the watch APK to the watch (pure, unit-tested). */
object UpdateProgress {
    /** Size of one write to the channel. */
    const val CHUNK_BYTES = 64 * 1024

    /** Percent 0..100 of [done] in [total] bytes; null (indeterminate) when the total is unknown or not positive. Never above 100. */
    fun percent(done: Long, total: Long): Int? {
        if (total <= 0) return null
        return (done.coerceAtLeast(0).coerceAtMost(total) * 100 / total).toInt()
    }

    /** Turns byte counts into a percent that never goes backwards. */
    class Tracker(private val total: Long) {
        private var best = -1

        /** The new percent when it rose, else null (nothing to publish). Null always when the total is unknown. */
        fun update(done: Long): Int? {
            val p = percent(done, total) ?: return null
            if (p <= best) return null
            best = p
            return p
        }
    }

    /** Thrown by [copy] when [copy]'s `isCancelled` said stop. */
    class Cancelled : IOException("copy cancelled")

    /**
     * Copies [input] to [out] in [chunk]-byte writes, calling [onBytes] with the running total after each
     * write. On success flushes and closes [out] (closing the stream is what tells the receiver the file
     * is complete). On failure or cancel [out] is NOT closed here: the caller closes the channel, so the
     * receiver sees an abnormal close instead of a normal end of a partial file. Returns the bytes copied.
     */
    fun copy(
        input: InputStream,
        out: OutputStream,
        chunk: Int = CHUNK_BYTES,
        isCancelled: () -> Boolean = { false },
        onBytes: (Long) -> Unit = {},
    ): Long {
        val buf = ByteArray(chunk)
        var total = 0L
        while (true) {
            if (isCancelled()) throw Cancelled()
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
            onBytes(total)
        }
        out.flush()
        out.close()
        return total
    }
}
