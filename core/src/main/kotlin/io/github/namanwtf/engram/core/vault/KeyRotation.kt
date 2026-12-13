package io.github.namanwtf.engram.core.vault

import io.github.namanwtf.engram.core.crypto.Aead
import io.github.namanwtf.engram.core.crypto.BackupWords
import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.crypto.Hkdf
import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.SqlDb
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.inbox.SealedInbox
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * A change of the master key needs free storage it does not have: the re-key writes every page of the database again, and keeps the
 * old pages in its journal until it commits. [needed] is the free space in bytes it asks for.
 */
class NotEnoughSpaceException(val needed: Long) : java.io.IOException("a change of key needs $needed bytes of free storage")

/** What a change of the master key needs from the phone: the database (SQLCipher there) and the device key (the Keystore there). */
interface RotationHost {
    /** Opens the database file with [dbKey]; null when that key does not open it. */
    fun openDb(dbKey: ByteArray): SqlDb?
    /** Changes the key of the open database in place, all pages in one transaction (SQLCipher `PRAGMA rekey`). */
    fun rekey(db: SqlDb, dbKey: ByteArray)
    fun closeDb(db: SqlDb)
    /** The master key wrapped by the device key (what `vault/mk.ks` holds). */
    fun deviceWrap(master: ByteArray): ByteArray
    /** Held while an envelope is written and while the inbox's key pair changes, so no envelope is sealed to a key on its way out. */
    val inboxLock: Any

    /**
     * Small files other than envelopes sealed to `inbox.pub` (a [SealedBox] each, read whole), which must be sealed again to the new
     * key too: on the phone, the location fixes buffered while locked. Read under [withSealLocks].
     */
    fun otherSealedFiles(): List<File> = emptyList()

    /** Runs [block] while nothing can seal to the inbox key: [inboxLock], and the lock of whatever writes [otherSealedFiles]. */
    fun <T> withSealLocks(block: () -> T): T = synchronized(inboxLock) { block() }
}

/**
 * New backup words cut off the old ones (D139): a new master key, not only a new wrap of the old one. Every snapshot carries
 * `mk.rec`, so if new words only wrapped the same master key again, the old words and any old snapshot would give the master key of
 * every later snapshot. So "Make new words" (and "forget everything", which makes new words for an empty memory) changes everything
 * the master key reaches:
 *
 * - the database: every attachment's wrapped file key is wrapped again under the new file key, then the database is re-keyed in place
 *   (the attachment files themselves keep their own random keys and bytes: a file that was in an old snapshot is in it already, and a
 *   newer one's key is only in the re-keyed database);
 * - the inbox: a new key pair; envelopes still waiting are sealed again to the new public key;
 * - `words.sealed`, `mk.rec` (under the new words) and `mk.ks` (under the device key).
 *
 * **A crash at any point loses nothing.** [prepare] writes the new keys beside the old ones (`vault/rotate.*`, never in a snapshot)
 * and, last, `vault/rotate.ok`; from then on the change only goes forward, and [finish] picks it up wherever it stopped, at the next
 * unlock or recovery. The new master key is kept in `rotate.back`, sealed under a key derived from the old master key, so either key
 * finds it, without the Keystore. The old master key opens everything until the database is re-keyed, which is one transaction. While
 * any `rotate.*` file is there no snapshot is taken ([io.github.namanwtf.engram.core.backup.SnapshotFormat.ROTATION_PREFIX]).
 */
class KeyRotation(filesDir: File, private val host: RotationHost, private val freeSpace: () -> Long = { filesDir.usableSpace }) {
    private val dbFile = File(filesDir, "engram.db")
    private val vault = File(filesDir, "vault")
    private val inbox = File(filesDir, "inbox")
    private fun f(name: String) = File(vault, name)

    /**
     * Envelopes the last [finish] deleted: set aside ones (`.failed`, never filed again, and sealed to a key that is going away) and
     * waiting ones that could not be sealed again for a reason other than a read or write error. The caller notes them in the audit.
     */
    var envelopesDropped = 0
        private set

    /** [envelopesDropped], once: zeroed after it is read, so the next opening does not note them again. */
    fun takeDropped(): Int = envelopesDropped.also { envelopesDropped = 0 }

    /** Test hook: called before each step, by name, so a test can stop the change there as a crash would. */
    internal var beforeStep: (String) -> Unit = {}

    /** A change was prepared and has not finished: [finish] it before the memory opens. */
    fun pending(): Boolean = f(OK).exists()

    /** Deletes the files of a change whose preparation never finished (nothing else was touched yet). */
    fun discardUnprepared() {
        if (pending()) return
        for (n in FILES) { f(n).delete(); f("$n.tmp").delete() }
    }

    /**
     * Prepares a change from [oldMaster] (the open memory's) to a new master key, for the new words [newEntropy]. Writes only new
     * files; the old ones still open everything. The caller zeroes both arguments.
     */
    fun prepare(oldMaster: ByteArray, newEntropy: ByteArray) {
        require(newEntropy.size == 32)
        discardUnprepared()
        check(!pending()) { "a change of key is already under way" }
        // refused before anything is written: once rotate.ok is there the change only goes forward, and must be able to
        requireSpace()
        val m2 = VaultKeys.newMasterKey()
        val k2 = VaultKeys(m2.copyOf())
        val back = backKey(oldMaster)
        try {
            write(BACK, Aead.seal(back, m2, BACK_AAD))
            write(REC, VaultKeys.wrapForRecovery(m2, newEntropy))
            write(WORDS, BackupWords.seal(k2, newEntropy))
            val pair = SealedBox.generateKeyPair()
            write(PUB, pair.public.encoded)
            write(KEY, Aead.seal(k2.inbox, pair.private.encoded, INBOX_AAD))
            beforeStep("prepared")
            write(OK, "1".toByteArray()) // from here on the change only goes forward
        } finally { m2.fill(0); k2.wipe(); back.fill(0) }
    }

    /**
     * Finishes a prepared change, from wherever it stopped; [master] is the key the caller could open (from `mk.ks` or from
     * `mk.rec`: the old one or, once those were swapped, the new one). Returns the new master key (the caller zeroes it). Without a
     * prepared change, returns a copy of [master].
     */
    fun finish(master: ByteArray): ByteArray {
        envelopesDropped = 0
        if (!pending()) { discardUnprepared(); return master.copyOf() }
        // which key is [master]? the old one opens rotate.back; the new one does not
        val back = f(BACK).takeIf { it.exists() }?.readBytes()
        val m2: ByteArray
        val m1: ByteArray?
        val fromBack = back?.let { b -> backKey(master).let { k -> try { Aead.open(k, b, BACK_AAD) } catch (_: CryptoException) { null } finally { k.fill(0) } } }
        if (fromBack != null) { m1 = master.copyOf(); m2 = fromBack } else { m1 = null; m2 = master.copyOf() }
        val k1 = m1?.let { VaultKeys(it.copyOf()) }
        val k2 = VaultKeys(m2.copyOf())
        try {
            // before anything is touched: the key taken as the new one must be the one the new words were sealed for
            val words = (f(WORDS).takeIf { it.exists() } ?: f("words.sealed")).readBytes()
            val rec = (f(REC).takeIf { it.exists() } ?: f("mk.rec")).readBytes()
            BackupWords.open(k2, words, rec)?.fill(0) ?: throw CryptoException("this key does not finish the change of key")
            rekeyDatabase(k1, k2)
            swapInbox(k1, k2)
            beforeStep("words")
            if (f(WORDS).exists()) rename(WORDS, "words.sealed")
            beforeStep("rec")
            if (f(REC).exists()) rename(REC, "mk.rec")
            beforeStep("ks")
            writeFile(f("mk.ks"), host.deviceWrap(m2))
            beforeStep("done")
            f(BACK).delete()
            f(OK).delete()
            discardUnprepared()
            return m2
        } catch (t: Throwable) {
            m2.fill(0)
            throw t
        } finally {
            m1?.fill(0); k1?.wipe(); k2.wipe()
        }
    }

    private fun rekeyDatabase(k1: VaultKeys?, k2: VaultKeys) {
        val old = k1?.let { host.openDb(it.db) }
        if (old != null) {
            try {
                // one transaction: every wrapped file key under the new file key, and the note that it was done
                if (old.query("SELECT value FROM meta WHERE key = ?", listOf(META)) { it.getString(0) }.isEmpty()) {
                    old.transaction {
                        val rows = old.query("SELECT id, wrapped_key FROM attachments") { it.getString(0) to it.getBlob(1) }
                        for ((id, wrapped) in rows) {
                            // a key that does not open (or a row without one) was unreadable before and stays so; it never stops the change
                            val dek = try { Aead.open(k1.files, wrapped, id.toByteArray()) } catch (_: Exception) { continue }
                            try { old.execute("UPDATE attachments SET wrapped_key = ? WHERE id = ?", listOf(Aead.seal(k2.files, dek, id.toByteArray()), id)) } finally { dek.fill(0) }
                        }
                        old.execute("INSERT INTO meta(key, value) VALUES(?, '1') ON CONFLICT(key) DO UPDATE SET value = '1'", listOf(META))
                    }
                }
                beforeStep("rewrapped")
                requireSpace()
                host.rekey(old, k2.db)
                beforeStep("rekeyed")
                old.execute("DELETE FROM meta WHERE key = ?", listOf(META))
            } finally { host.closeDb(old) }
            return
        }
        val db = host.openDb(k2.db) ?: throw CryptoException("neither the old nor the new key opens the database")
        try { db.execute("DELETE FROM meta WHERE key = ?", listOf(META)) } finally { host.closeDb(db) }
    }

    /**
     * The inbox's new key pair. Envelopes still waiting are sealed again to the new public key, then `inbox.pub` is replaced, then
     * `inbox.key`. In that order a crash between the two renames leaves the new public key with the new private key still in
     * `rotate.key`: a capture made while locked meanwhile is sealed to the new key and opens once `rotate.key` is put in place. Each
     * state the renames can leave is picked up: both `rotate.*` there (nothing renamed yet), only `rotate.key` (the public key is in
     * place), only `rotate.pub` (an older order of the renames), neither (done).
     */
    private fun swapInbox(k1: VaultKeys?, k2: VaultKeys) {
        if (!f(KEY).exists()) {
            if (f(PUB).exists()) rename(PUB, "inbox.pub") // the private key is in place already: only the public half is left
            return
        }
        val priv2 = Aead.open(k2.inbox, f(KEY).readBytes(), INBOX_AAD)
        try {
            if (f(PUB).exists()) {
                val pub2 = f(PUB).readBytes()
                val pub1 = f("inbox.pub").takeIf { it.exists() }?.readBytes()
                val priv1 = if (pub1 == null) null else k1?.let { k -> try { Aead.open(k.inbox, f("inbox.key").readBytes(), INBOX_AAD) } catch (_: CryptoException) { null } }
                try {
                    host.withSealLocks {
                        for (e in SealedInbox.envelopes(inbox, withFailed = true)) {
                            beforeStep("reseal:${e.name}")
                            // set aside: never filed again, and sealed to a key that is going away; deleted, not carried along
                            if (e.name.endsWith(SealedInbox.FAILED) || priv1 == null || pub1 == null) {
                                if (e.name.endsWith(SealedInbox.FAILED) && drop(e)) envelopesDropped++
                                continue
                            }
                            if (!reseal(e, priv1, pub1, priv2, pub2) && drop(e)) envelopesDropped++
                        }
                        for (x in host.otherSealedFiles()) {
                            beforeStep("reseal:${x.name}")
                            if (priv1 == null || pub1 == null || !resealSmall(x, priv1, pub1, priv2, pub2)) x.delete()
                        }
                        beforeStep("inbox")
                        rename(PUB, "inbox.pub")
                    }
                } finally { priv1?.fill(0) }
            }
            beforeStep("inbox-key")
            rename(KEY, "inbox.key")
        } finally { priv2.fill(0) }
    }

    /**
     * Seals [e] again to the new inbox key; true when it is sealed to it now (or was already: a change that stopped half way). False
     * when it cannot be: it does not open ([CryptoException]: damaged, too large or not for this key, as the inbox would reject it), or
     * opening or sealing it failed for any reason but a read or write error (no memory for a large one, say). The caller deletes it then:
     * one envelope never stops the change, which would keep the memory closed. A read or write error ([java.io.IOException]) is thrown,
     * so the change stops here and is tried again at the next unlock.
     */
    private fun reseal(e: File, priv1: ByteArray, pub1: ByteArray, priv2: ByteArray, pub2: ByteArray): Boolean {
        val already = try { e.inputStream().buffered().use { Envelope.peekSource(priv2, pub2, it) }; true }
        catch (io: java.io.IOException) { throw io } catch (_: Throwable) { false }
        if (already) return true
        if (e.length() > Envelope.MAX_SEALED_BYTES) return false // the inbox rejects it unopened too
        val c = try { e.inputStream().buffered(64 * 1024).use { open(priv1, pub1, it, e.length()) } }
        catch (io: java.io.IOException) { throw io } catch (_: Throwable) { return false }
        val tmp = File(e.parentFile, e.name + ".tmp")
        try {
            FileOutputStream(tmp).use { fos -> val out = BufferedOutputStream(fos, 64 * 1024); Envelope.sealTo(pub2, c, out); out.flush(); fos.fd.sync() }
            if (!tmp.renameTo(e)) throw java.io.IOException("could not seal ${e.name} again")
            return true
        } catch (io: java.io.IOException) {
            throw io
        } catch (_: Throwable) {
            return false
        } finally { tmp.delete(); c.attachments.forEach { it.bytes.fill(0) } }
    }

    /** [reseal] for a small sealed file read whole (no envelope inside); false (the caller deletes it) as for an envelope. */
    private fun resealSmall(x: File, priv1: ByteArray, pub1: ByteArray, priv2: ByteArray, pub2: ByteArray): Boolean {
        val sealed = x.readBytes() // a read error stops the change
        try { SealedBox.open(priv2, pub2, sealed).fill(0); return true } catch (_: Throwable) { } // sealed to the new key already
        val plain = try { SealedBox.open(priv1, pub1, sealed) } catch (_: Throwable) { return false }
        try { writeFile(x, SealedBox.seal(pub2, plain)) } finally { plain.fill(0) }
        return true
    }

    /** Opens an envelope; a test replaces it to fail as a phone short of memory would. */
    internal var open: (ByteArray, ByteArray, java.io.InputStream, Long) -> io.github.namanwtf.engram.core.model.NewCapture =
        { priv, pub, input, len -> Envelope.open(priv, pub, input, len) }

    /** Deletes an envelope that is not carried to the new key, and its try count. */
    private fun drop(e: File): Boolean {
        File(e.parentFile, e.name.removeSuffix(SealedInbox.FAILED) + SealedInbox.TRIES).delete()
        return e.delete() || !e.exists()
    }

    /** Free space the re-key needs: the database's size (its journal holds the old pages) plus [SPACE_MARGIN]. */
    fun spaceNeeded(): Long = dbFile.length() + SPACE_MARGIN

    private fun requireSpace() {
        val needed = spaceNeeded()
        if (freeSpace() < needed) throw NotEnoughSpaceException(needed)
    }

    private fun backKey(master: ByteArray): ByteArray = Hkdf.derive(master, null, "engram/rotate-back/v1")

    private fun write(name: String, bytes: ByteArray) = writeFile(f(name), bytes)

    private fun rename(from: String, to: String) {
        val a = f(from); val b = f(to)
        if (!a.renameTo(b)) { b.delete(); if (!a.renameTo(b)) throw java.io.IOException("could not put $to in place") }
    }

    companion object {
        const val OK = "rotate.ok"
        const val BACK = "rotate.back"
        const val REC = "rotate.rec"
        const val WORDS = "rotate.words"
        const val PUB = "rotate.pub"
        const val KEY = "rotate.key"
        val FILES = listOf(BACK, REC, WORDS, PUB, KEY)
        private const val META = "key_rotation_rewrapped"
        /** Room beyond the database's size: the new key files, the envelopes sealed again, and the file system's own needs. */
        const val SPACE_MARGIN = 64L * 1024 * 1024
        private val BACK_AAD = "engram/rotate-back/v1".toByteArray()
        /** The same associated data the vault seals `inbox.key` with. */
        val INBOX_AAD = "engram/inbox-key/v1".toByteArray()

        fun writeFile(target: File, bytes: ByteArray) {
            val tmp = File(target.parentFile, target.name + ".tmp")
            FileOutputStream(tmp).use { it.write(bytes); it.flush(); it.fd.sync() }
            if (!tmp.renameTo(target)) { target.delete(); check(tmp.renameTo(target)) { "could not write ${target.name}" } }
        }
    }
}
