package io.github.namanwtf.engram.core.inbox

import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.NewCapture
import java.io.File

/** What became of one envelope of the inbox. */
enum class Filed {
    /** Opened and stored: the file is gone. */
    STORED,
    /** Opened, and the store did not keep it (the source is off): the file is gone. */
    REFUSED,
    /** Could not be opened (damaged, not for this vault, too large): the file is gone. */
    REJECTED,
    /** Opened or tried and failed for another reason (out of memory, a full disk): left for the next drain. */
    RETRY,
    /** Failed [SealedInbox.MAX_TRIES] times, or the process died that often while it was open: renamed `.failed`, out of the way. */
    SET_ASIDE,
    /** The memory locked while it was being opened: left as it was, and not counted as a try. */
    LOCKED,
}

/**
 * The per-envelope work of the sealed inbox, kept apart from the vault so it can be tested on the JVM.
 *
 * Every attempt is counted in a small `<name>.try` file **before** the envelope is opened, so an envelope that kills the process (an
 * out-of-memory kill, a native crash) is still counted, and set aside after [MAX_TRIES] instead of blocking the inbox forever. Any
 * failure while opening or storing, an [OutOfMemoryError] included, is caught and counted; none of them stops the drain.
 */
object SealedInbox {
    const val MAX_TRIES = 3
    const val ENVELOPE = ".env"
    const val FAILED = ".failed"
    const val TRIES = ".try"

    /**
     * Opens [f] as a stream and hands the capture to [store]: true when it was stored, false when the store refused it, null when the
     * memory locked meanwhile (nothing is changed then). The decrypted attachment arrays are zeroed afterwards.
     */
    fun fileOne(f: File, inboxPrivate: ByteArray, inboxPublic: ByteArray, maxBytes: Long, store: (NewCapture) -> Boolean?): Filed {
        val tries = triesOf(f)
        if (tries >= MAX_TRIES) return setAside(f)
        writeTries(f, tries + 1) // before the work: a kill while this envelope is open still counts
        var capture: NewCapture? = null
        try {
            // only opening decides that an envelope is bad and may be deleted; a failure of the store below is a retry, never a deletion
            capture = try {
                if (f.length() > maxBytes) throw CryptoException("too large")
                f.inputStream().buffered(64 * 1024).use { Envelope.open(inboxPrivate, inboxPublic, it, f.length()) }
            } catch (e: CryptoException) {
                f.delete(); clearTries(f)
                return Filed.REJECTED
            }
            val kept = store(capture)
            if (kept == null) { writeTries(f, tries); return Filed.LOCKED }
            f.delete(); clearTries(f)
            return if (kept) Filed.STORED else Filed.REFUSED
        } catch (t: Throwable) {
            // an OutOfMemoryError on a huge envelope too, or a failure of the store: counted, and never lets this envelope block the ones
            // behind it
            capture?.attachments?.forEach { it.bytes.fill(0) }
            capture = null
            return if (tries + 1 >= MAX_TRIES) setAside(f) else Filed.RETRY
        } finally {
            capture?.attachments?.forEach { it.bytes.fill(0) }
        }
    }

    /**
     * Deletes the envelopes in [dir] (waiting or set aside) whose capture source is [source], reading only the header of each. Envelopes
     * that cannot be opened are left for the drain to reject. Returns how many were deleted.
     */
    fun purgeSource(dir: File, inboxPrivate: ByteArray, inboxPublic: ByteArray, maxBytes: Long, source: CaptureSource): Int {
        var deleted = 0
        for (f in envelopes(dir, withFailed = true)) {
            val s = try {
                if (f.length() > maxBytes) null else f.inputStream().buffered(64 * 1024).use { Envelope.peekSource(inboxPrivate, inboxPublic, it) }
            } catch (_: Throwable) { null }
            if (s == source && f.delete()) { clearTries(f); deleted++ }
        }
        return deleted
    }

    /**
     * Deletes every envelope in [dir] (waiting, set aside, half-written) and the try counts. Needs no key. The caller holds the lock that
     * writers of envelopes take, so a half-written envelope is never pulled from under its writer. Returns how many envelopes.
     */
    fun purgeAll(dir: File): Int {
        var deleted = 0
        for (f in dir.listFiles().orEmpty()) {
            val n = f.name
            val envelope = n.endsWith(ENVELOPE) || n.endsWith(ENVELOPE + FAILED)
            if ((envelope || n.endsWith(TRIES) || n.endsWith(".tmp")) && f.delete() && envelope) deleted++
        }
        return deleted
    }

    /**
     * Deletes what an earlier process left half-done in [dir]: envelopes whose writing never finished (`.env.tmp`), try counts being
     * written (`.try.tmp`) and try counts whose envelope is gone. The caller holds the lock that writers of envelopes take, so nothing
     * found here is still being written. Returns how many files were deleted.
     */
    fun cleanStale(dir: File): Int {
        var deleted = 0
        for (f in dir.listFiles().orEmpty()) {
            val n = f.name
            val stale = n.endsWith(ENVELOPE + ".tmp") || n.endsWith(TRIES + ".tmp") ||
                (n.endsWith(TRIES) && !File(dir, n.removeSuffix(TRIES)).exists())
            if (stale && f.delete()) deleted++
        }
        return deleted
    }

    /** The waiting envelopes, oldest first (names start with a time-ordered id). */
    fun envelopes(dir: File, withFailed: Boolean = false): List<File> =
        dir.listFiles { x -> x.name.endsWith(ENVELOPE) || (withFailed && x.name.endsWith(ENVELOPE + FAILED)) }.orEmpty().sortedBy { it.name }

    fun triesOf(f: File): Int = runCatching { triesFile(f).readText().trim().toInt() }.getOrDefault(0).coerceAtLeast(0)

    private fun triesFile(f: File) = File(f.parentFile, f.name + TRIES)
    /** Written to a temporary file and renamed over the count, so a kill in the middle never leaves a half-written (zero) count. */
    private fun writeTries(f: File, n: Int) {
        if (n <= 0) { clearTries(f); return }
        runCatching {
            val target = triesFile(f)
            val tmp = File(f.parentFile, target.name + ".tmp")
            tmp.writeText(n.toString())
            if (!tmp.renameTo(target)) { target.delete(); if (!tmp.renameTo(target)) tmp.delete() }
        }
    }
    private fun clearTries(f: File) { triesFile(f).delete() }

    private fun setAside(f: File): Filed {
        f.renameTo(File(f.parentFile, f.name + FAILED))
        clearTries(f)
        return Filed.SET_ASIDE
    }
}
