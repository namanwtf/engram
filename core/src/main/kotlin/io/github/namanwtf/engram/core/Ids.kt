package io.github.namanwtf.engram.core

import java.security.SecureRandom

/** Time-ordered, URL-safe ids (a ULID-like layout: 10 characters of time, 16 of randomness, Crockford base 32). */
object Ids {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val random = SecureRandom()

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
