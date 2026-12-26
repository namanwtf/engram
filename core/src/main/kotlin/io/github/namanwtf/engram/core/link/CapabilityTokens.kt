package io.github.namanwtf.engram.core.link

import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * The one-time capability tokens of the AI-media proposal (spec/cosmos-link-v1-ai.md, "Passing a file"; D360). Engram mints a token
 * when it is about to ask a trusted provider (Atom) to read one of its files, and puts it in the request as
 * `engram://file/<attachment id>?once=<token>`. The provider fetches the file by calling Engram's own `open(uri)`; [redeem] is what
 * [LinkHandler.openFile] calls to check the token there.
 *
 * A token is the grant for that one file only, and gives nothing else:
 * - **once**: the first `open` from the right app uses it up, whatever the outcome; an `open` from any other app does not;
 * - **in time**: only until the deadline passed to [mint], counted from when the token was made;
 * - **from the right app**: only from the package and signing certificate the request was sent to;
 * - **for the file it names**: never for another file.
 *
 * Tokens are held only in memory, so they die with the process; [clear] drops them all (called when Engram locks, since a token is
 * only ever made while unlocked). Nothing here reads or writes a file or looks at a data class: the token is the whole grant, and the
 * decision of which files may be read at all (never a sensitive item after its first read, never a call or a stay) is made by the
 * caller side before [mint].
 */
class CapabilityTokens(private val random: SecureRandom = SecureRandom()) {
    private data class Grant(val attachmentId: String, val packageName: String, val certSha256: String, val expiresAt: Long)

    private val grants = ConcurrentHashMap<String, Grant>()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    /** A new token for [attachmentId], good only for [packageName] signed with [certSha256], until `now + ttlMs`. 128 random bits, base64url, 22 characters. */
    fun mint(attachmentId: String, packageName: String, certSha256: String, ttlMs: Long, now: Long): String {
        prune(now)
        val bytes = ByteArray(16).also { random.nextBytes(it) }
        val token = encoder.encodeToString(bytes)
        grants[token] = Grant(attachmentId, packageName, certSha256, now + ttlMs)
        return token
    }

    /**
     * Checks [token] for an `open` of [attachmentId] by [caller] at [now], and returns whether it may be served. A token from the right
     * app (its package signed with the token's certificate) is used up whatever the outcome, so it works exactly once; a token offered by
     * any other app is left untouched. Returns false — behave as an unknown id — for a token that is unknown, used, expired, from the
     * wrong app, or made for a different file.
     */
    fun redeem(token: String, attachmentId: String, caller: Caller, now: Long): Boolean {
        val grant = grants[token] ?: return false
        // the wrong app learns nothing and does not use the token up
        val rightApp = caller.packages.any { it.packageName == grant.packageName && grant.certSha256 in it.certSha256 }
        if (!rightApp) return false
        // the right app uses it up on the first try, whatever the outcome (including a wrong file or a passed deadline)
        if (grants.remove(token) == null) return false // a concurrent open already used it
        return now <= grant.expiresAt && attachmentId == grant.attachmentId
    }

    /** Drops every token. Called when Engram locks; tokens are only ever minted while unlocked. */
    fun clear() = grants.clear()

    /** Drops tokens whose deadline has passed. */
    private fun prune(now: Long) {
        if (grants.isEmpty()) return
        grants.entries.removeAll { it.value.expiresAt < now }
    }

    /** How many tokens are live right now (for tests and the audit; never exposed on the Link). */
    fun size(): Int = grants.size

    companion object {
        /** The query that carries a token on a file URI: `engram://file/<id>?once=<token>`. */
        const val ONCE_PARAM = "?once="
        /** A minted token's length: 128 bits in base64url without padding. */
        const val TOKEN_CHARS = 22
    }
}
