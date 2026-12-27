package io.github.namanwtf.engram.core

import java.security.MessageDigest
import java.security.SecureRandom

/** Time-ordered, URL-safe ids (a ULID-like layout: 10 characters of time, 16 of randomness, Crockford base 32). */
object Ids {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val random = SecureRandom()

    /**
     * A stable, well-distributed 26-character Crockford base-32 tag derived from [parts] by SHA-256 (the parts joined by `|`). For ids
     * that must be the same on every device restored from the same memory and must not drift with anything local — signal ids (spec 2.4)
     * and nudge ids (spec 6.9). 26 characters carry 130 bits, so a collision is not a concern; callers prepend their own prefix.
     */
    fun stable26(vararg parts: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("|").toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(26)
        var acc = 0; var bits = 0; var i = 0
        while (sb.length < 26) {
            if (bits < 5) { acc = (acc shl 8) or (h[i % h.size].toInt() and 0xff); bits += 8; i++ }
            sb.append(ALPHABET[(acc ushr (bits - 5)) and 31]); bits -= 5
        }
        return sb.toString()
    }

    fun new(nowMs: Long): String {
        val sb = StringBuilder(26)
        var t = nowMs
        val time = CharArray(10)
        for (i in 9 downTo 0) { time[i] = ALPHABET[(t and 31).toInt()]; t = t ushr 5 }
        sb.append(time)
        val bytes = ByteArray(10).also { random.nextBytes(it) }
        var bits = 0; var acc = 0
        for (b in bytes) {
            acc = (acc shl 8) or (b.toInt() and 0xff); bits += 8
            while (bits >= 5) { sb.append(ALPHABET[(acc shr (bits - 5)) and 31]); bits -= 5 }
            acc = acc and ((1 shl bits) - 1)
        }
        return sb.toString().take(26)
    }
}
