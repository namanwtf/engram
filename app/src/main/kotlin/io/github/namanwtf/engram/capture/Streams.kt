package io.github.namanwtf.engram.capture

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Reads at most [limit] bytes; returns null if the stream is longer (so a huge file is skipped, not truncated). */
internal fun readLimited(input: InputStream, limit: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        if (out.size() + n > limit) return null
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}
