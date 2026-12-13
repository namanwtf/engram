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
     * What the last [finish] deleted and did not carry to the new key: set-aside envelopes (`.failed`, never filed again, and sealed
     * to a key that is going away), waiting envelopes and buffered fixes that are certainly damaged, and those that failed
     * [MAX_ITEM_TRIES] changes in a row. Also kept in [DROPPED] until [takeDropped] reads it, so a crash before the memory opens does
     * not lose the note.
     */
    var envelopesDropped = 0
        private set

    /** How many items changes of key deleted since the last call (from [DROPPED]), once: the caller notes them in the audit. */
    fun takeDropped(): Int {
        envelopesDropped = 0
        val file = f(DROPPED)
        val n = runCatching { file.readText().trim().toInt() }.getOrDefault(0)
        file.delete()
        return n.coerceAtLeast(0)
    }

    private fun noteDropped() {
        envelopesDropped++
        val file = f(DROPPED)
        // the count only feeds the activity log: a failure here never stops the change
        runCatching { writeFile(file, ((runCatching { file.readText().trim().toInt() }.getOrDefault(0)) + 1).toString().toByteArray()) }
    }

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
     * prepared change, returns a copy of [master]. [countTries]: false for a retry that only reopens the memory right after a failed
     * change in the same session (it does not use up one of the [MAX_ITEM_TRIES] changes that may stop).
     */
    fun finish(master: ByteArray, countTries: Boolean = true): ByteArray {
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
            swapInbox(k1, k2, countTries)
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
    private fun swapInbox(k1: VaultKeys?, k2: VaultKeys, countTries: Boolean) {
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
                        // room to seal the largest item again (one at a time, each beside its old copy until the rename), checked here too:
                        // a change resumed at an unlock is past the re-key's check. A set-aside one is deleted, not sealed again.
                        val largest = (SealedInbox.envelopes(inbox, withFailed = true).filterNot { it.name.endsWith(SealedInbox.FAILED) } +
                            host.otherSealedFiles()).maxOfOrNull { it.length() } ?: 0L
                        requireSpace(largest + INBOX_MARGIN)
                        val tries = Tries(f(TRIES))
                        // after MAX_ITEM_TRIES changes stopped here, this pass is the last chance: an item that fails now is deleted
                        val lastChance = tries.stopped >= MAX_ITEM_TRIES
                        if (countTries) save(tries) { it.stopped++ } // on disk before any work: a process killed meanwhile counts too
                        val pass = Pass(tries, lastChance, countTries)
                        for (e in SealedInbox.envelopes(inbox, withFailed = true)) {
                            beforeStep("reseal:${e.name}")
                            // set aside: never filed again, and sealed to a key that is going away; deleted, not carried along
                            if (e.name.endsWith(SealedInbox.FAILED)) { drop(e); noteDropped(); continue }
                            if (priv1 == null || pub1 == null) continue // no old key to open it with: the drain rejects it later
                            carry(pass, "inbox/${e.name}", e, { alreadyNew(e, priv2, pub2) }, { reseal(e, priv1, pub1, priv2, pub2) }, { drop(e) })
                        }
                        for (x in host.otherSealedFiles()) {
                            beforeStep("reseal:${x.name}")
                            if (priv1 == null || pub1 == null) { x.delete(); noteDropped(); continue }
                            carry(pass, "other/${x.name}", x, { alreadyNewSmall(x, priv2, pub2) }, { resealSmall(x, priv1, pub1, priv2, pub2) }, { x.delete() || !x.exists() })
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

    /** One pass over the items: the counts read at its start, and whether it is the last chance ([MAX_ITEM_TRIES] passes stopped). */
    private class Pass(val tries: Tries, val lastChance: Boolean, val counted: Boolean)

    /**
     * Carries one sealed item ([key]) to the new key, so that no item keeps the memory closed for good and no good one is lost to a
     * passing failure:
     *
     * - [work] returns false when the item is certainly damaged ([CryptoException]: it does not open, or it is too large): deleted at
     *   once, as the inbox would reject it.
     * - Anything else it throws (a read or write error, no memory on a busy heap) stops the change, to be tried again at the next
     *   unlock; the stopped passes are counted in [TRIES] (on disk before each pass's work). After [MAX_ITEM_TRIES] stopped passes the
     *   next is the last chance: an item that fails then is deleted and the change goes on, so the memory opens by the
     *   ([MAX_ITEM_TRIES] + 1)th unlock however many items fail. On that pass each item is noted on disk before its work; one noted
     *   twice (it killed the process on two last-chance passes) is deleted, untried, by the pass after.
     * - A count that cannot be written stops the change ([NotEnoughSpaceException] when the storage is full, so unlock and recovery
     *   say "free some space"); an item is never deleted because its count could not be written. Nor for a write error with the
     *   storage short of room for [item] (it filled after the check): that stops the change as no space too, on the last chance as well.
     *
     * Every deletion is counted in [DROPPED] for the activity log (even one whose file could not be deleted).
     */
    private fun carry(pass: Pass, key: String, item: File, isNew: () -> Boolean, work: () -> Boolean, drop: () -> Boolean) {
        if (isNew()) return // sealed to the new key already (a change that stopped half way)
        // its last chance was cut off by the process dying twice: deleted untried (once could be a passing kill, as a swipe away)
        if ((pass.tries.last[key] ?: 0) >= LAST_CHANCE_KILLS) { drop(); noteDropped(); return }
        if (pass.lastChance && pass.counted) persist { pass.tries.note(key) }
        val kept = try { work() } catch (t: Throwable) {
            // a storage that filled after the check is no reason to delete a capture, on any pass: the change stops, and unlock and
            // recovery say "free some space" rather than a bare failure
            val needed = item.length() + INBOX_MARGIN
            if (t is java.io.IOException && freeSpace() < needed) {
                // and this stop is neither a kill nor a try: the item's note and the pass's count are taken back (in place, which
                // needs no room), so a full storage never adds up to a last chance or to the deletion of an item untried
                if (pass.counted) {
                    if (pass.lastChance) runCatching { pass.tries.unnote(key) }
                    runCatching { pass.tries.uncount() }
                }
                throw NotEnoughSpaceException(needed).apply { initCause(t) }
            }
            if (!pass.lastChance) throw t // the change stops here, and the next unlock tries again
            false
        }
        if (!kept) { drop(); noteDropped() }
    }

    /** Changes [tries] and writes them to disk; a write that fails stops the change, as no space when the storage is full. */
    private fun save(tries: Tries, change: (Tries) -> Unit) {
        change(tries)
        persist { tries.save() }
    }

    /** Runs a write of [TRIES]; one that fails stops the change, as no space when the storage is full. */
    private fun persist(write: () -> Unit) {
        try { write() } catch (e: Throwable) {
            if (freeSpace() < INBOX_MARGIN) throw NotEnoughSpaceException(INBOX_MARGIN).apply { initCause(e) }
            throw (e as? java.io.IOException) ?: java.io.IOException("could not count the tries of a change of key", e)
        }
    }

    /** Whether [e] opens with the new inbox key (its header only). Never throws. */
    private fun alreadyNew(e: File, priv2: ByteArray, pub2: ByteArray): Boolean =
        try { e.inputStream().buffered().use { Envelope.peekSource(priv2, pub2, it) }; true } catch (_: Throwable) { false }

    /**
     * Seals [e] again to the new inbox key: true once it is. False when it is certainly damaged (it does not open: [CryptoException],
     * or it is larger than any envelope). Anything else is thrown (see [carry]).
     */
    private fun reseal(e: File, priv1: ByteArray, pub1: ByteArray, priv2: ByteArray, pub2: ByteArray): Boolean {
        if (e.length() > Envelope.MAX_SEALED_BYTES) return false // the inbox rejects it unopened too
        val c = try { e.inputStream().buffered(64 * 1024).use { open(priv1, pub1, it, e.length()) } }
        catch (_: CryptoException) { return false } catch (_: io.github.namanwtf.engram.core.crypto.StreamAead.StreamDamaged) { return false }
        val tmp = File(e.parentFile, e.name + ".tmp")
        try {
            FileOutputStream(tmp).use { fos -> val out = BufferedOutputStream(fos, 64 * 1024); Envelope.sealTo(pub2, c, out); out.flush(); fos.fd.sync() }
            if (!tmp.renameTo(e)) throw java.io.IOException("could not seal ${e.name} again")
            return true
        } finally { tmp.delete(); c.attachments.forEach { it.bytes.fill(0) } }
    }

    /** Whether the small sealed file [x] opens with the new inbox key. Never throws. */
    private fun alreadyNewSmall(x: File, priv2: ByteArray, pub2: ByteArray): Boolean =
        try { SealedBox.open(priv2, pub2, x.readBytes()).fill(0); true } catch (_: Throwable) { false }

    /** [reseal] for a small sealed file read whole (no envelope inside): false when it is certainly damaged; anything else thrown. */
    private fun resealSmall(x: File, priv1: ByteArray, pub1: ByteArray, priv2: ByteArray, pub2: ByteArray): Boolean {
        val sealed = x.readBytes()
        val plain = try { SealedBox.open(priv1, pub1, sealed) } catch (_: CryptoException) { return false }
        try { writeFile(x, SealedBox.seal(pub2, plain)) } finally { plain.fill(0) }
        return true
    }

    /**
     * What [carry] keeps across changes that stopped ([TRIES]): `stopped=N`, the passes over the items that began (and did not end:
     * the file goes when the change is done), and a `last=<item>` line each time an item is begun in a last-chance pass (appended,
     * not the file written again per item).
     */
    private class Tries(private val file: File) {
        var stopped = 0
        /** How many last-chance passes began each item. */
        val last = mutableMapOf<String, Int>()

        init {
            runCatching {
                for (l in file.readLines()) when {
                    l.startsWith("stopped=") -> stopped = l.removePrefix("stopped=").trim().toIntOrNull() ?: 0
                    l.startsWith("last=") -> l.removePrefix("last=").let { last[it] = (last[it] ?: 0) + 1 }
                }
            }
        }

        fun save() = writeFile(file, (listOf("stopped=$stopped") + last.flatMap { (k, n) -> List(n) { "last=$k" } }).joinToString("\n", postfix = "\n").toByteArray())

        private var beforeNote = -1L

        /** Notes that a last-chance pass begins [key]: one line added to the end, on disk before the item's work. */
        fun note(key: String) {
            beforeNote = file.length()
            FileOutputStream(file, true).use { it.write("last=$key\n".toByteArray()); it.flush(); it.fd.sync() }
            last[key] = (last[key] ?: 0) + 1
        }

        /**
         * Takes back this pass's count: the first line, `stopped=N`, written over in place as `stopped=N-1` padded with spaces to the
         * same length (no new room needed on a full storage).
         */
        fun uncount() {
            if (stopped <= 0) return
            val old = "stopped=$stopped"
            val new = "stopped=${stopped - 1}".padEnd(old.length).toByteArray()
            java.io.RandomAccessFile(file, "rw").use { raf ->
                val head = ByteArray(old.length).also { raf.readFully(it) }
                check(String(head) == old) { "not the count this pass wrote" }
                raf.seek(0); raf.write(new); raf.fd.sync()
            }
            stopped--
        }

        /** Takes back the last [note] (of [key]) by cutting the file back to its length before it. */
        fun unnote(key: String) {
            check(beforeNote >= 0)
            java.io.RandomAccessFile(file, "rw").use { it.setLength(beforeNote); it.fd.sync() }
            beforeNote = -1
            last[key] = (last[key] ?: 1) - 1
        }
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

    private fun requireSpace(needed: Long = spaceNeeded()) {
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
        /** The passes that stopped while carrying the inbox to the new key; deleted with the other files once the change is done. */
        const val TRIES = "rotate.tries"
        val FILES = listOf(BACK, REC, WORDS, PUB, KEY, TRIES)
        /** How many items changes of key deleted, until the memory opens and notes them (not a `rotate.*` file: no snapshot waits on it). */
        const val DROPPED = "key-change.dropped"
        /** Changes of key that may stop on the inbox's items before one that fails is deleted (the inbox sets one aside after as many). */
        const val MAX_ITEM_TRIES = SealedInbox.MAX_TRIES
        /** Last-chance passes an item may kill the process on before the next deletes it untried. */
        const val LAST_CHANCE_KILLS = 2
        /** Room beyond the largest item of the inbox to seal it again, and for the counts of [TRIES]. */
        const val INBOX_MARGIN = 4L * 1024 * 1024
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
