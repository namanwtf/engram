package io.github.namanwtf.engram.core.link

import java.io.OutputStream

/**
 * Passes bytes to [out] in slices of at most [slice] bytes and calls [beforeSlice] before each one. The Android service uses it to feed
 * a pipe: [beforeSlice] waits until the pipe can take [slice] bytes without blocking (and throws when the reader is not reading or has
 * gone), so a client that never reads cannot hold the writer for ever, and one that closes its end stops it at the next slice.
 */
class PacedOutput(private val out: OutputStream, private val slice: Int, private val beforeSlice: () -> Unit) : OutputStream() {
    init { require(slice > 0) }

    override fun write(b: Int) { beforeSlice(); out.write(b) }

    override fun write(b: ByteArray, off: Int, len: Int) {
        var at = off
        val end = off + len
        while (at < end) {
            beforeSlice()
            val n = minOf(slice, end - at)
            out.write(b, at, n)
            at += n
        }
    }

    override fun flush() = out.flush()
    override fun close() = out.close()
}
