package io.github.namanwtf.engram.core.crypto

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HKDF with HMAC-SHA-256 (RFC 5869). */
object Hkdf {
    private const val HASH_LEN = 32

    fun extract(salt: ByteArray?, ikm: ByteArray): ByteArray {
        val s = if (salt == null || salt.isEmpty()) ByteArray(HASH_LEN) else salt
        return hmac(s, ikm)
    }

    fun expand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * HASH_LEN) { "length" }
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t.fill(0)
            t = mac.doFinal()
            val n = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            counter++
        }
        t.fill(0)
        return out
    }

    /** Extract then expand. The intermediate key (and every block of the expand) is zeroed before this returns. */
    fun derive(ikm: ByteArray, salt: ByteArray?, info: String, length: Int = 32): ByteArray {
        val prk = extract(salt, ikm)
        try { return expand(prk, info.toByteArray(Charsets.UTF_8), length) } finally { prk.fill(0) }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
