package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.matters.Candidate
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM with a key in memory: stands in for the Keystore key `engram.brief.v1` on the JVM. */
class JvmSealer : DigestSealer {
    var key: ByteArray? = ByteArray(32).also { SecureRandom().nextBytes(it) }
        private set

    private fun k(): SecretKeySpec = SecretKeySpec(key ?: ByteArray(32).also { SecureRandom().nextBytes(it); key = it }, "AES")

    override fun seal(plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k(), GCMParameterSpec(128, iv)) }
        return iv + c.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, k(), GCMParameterSpec(128, sealed, 0, 12)) }
        return c.doFinal(sealed, 12, sealed.size - 12)
    }

    override fun destroyKey() { key = null }
}

internal fun line(
    kind: LineKind, text: String, who: String? = null, at: Long? = null, localOnly: Boolean = false, sensitive: Boolean = false,
    loopKind: BriefLoopKind? = null, count: Int = 0, shareable: String? = null,
) = BriefLine(
    kind, "$kind:$text", text, Why(WhyKind.DUE_TODAY), who = who, at = at, localOnly = localOnly, sensitive = sensitive,
    loopKind = loopKind, count = count, shareable = shareable, candidate = Candidate(kind = "item", itemId = null, title = text, createdAt = 0),
)
