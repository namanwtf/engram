package io.github.namanwtf.engram.vault

import android.content.Context
import android.os.BatteryManager
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.capture.CallLogSource
import io.github.namanwtf.engram.capture.FixBuffer
import io.github.namanwtf.engram.capture.NotificationAccess
import io.github.namanwtf.engram.capture.PlacesSource
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.backup.InboxKeyCheck
import io.github.namanwtf.engram.core.backup.SnapshotFormat
import io.github.namanwtf.engram.core.backup.SnapshotSettle
import io.github.namanwtf.engram.core.backup.VaultSnapshot
import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.core.crypto.Aead
import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.export.ExportFormat
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.inbox.Filed
import io.github.namanwtf.engram.core.inbox.SealedInbox
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.vault.KeyRotation
import io.github.namanwtf.engram.core.vault.NotEnoughSpaceException
import io.github.namanwtf.engram.core.vault.RotationHost
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ocr.OcrJobService
import io.github.namanwtf.engram.core.shots.ShotPreviews
import io.github.namanwtf.engram.shots.ShotsJobService
import io.github.namanwtf.engram.ocr.OcrRunner
import io.github.namanwtf.engram.backup.BackupPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.BufferedOutputStream
import io.github.namanwtf.engram.brief.Briefs
import io.github.namanwtf.engram.remind.Reminders
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

enum class VaultState { UNINITIALIZED, LOCKED, UNLOCKED }

/** An unlocked memory: the keys, the open database and the store. Everything here is dropped on lock. */
class Session(val keys: VaultKeys, val db: SqlCipherDb, val store: MemoryStore)

class KeyLostException(cause: Throwable) : Exception("The device key is gone (reset or restored phone). Use the recovery phrase.", cause)

/**
 * Owns the key hierarchy on this phone: the Keystore-wrapped master key, the recovery-wrapped copy, the sealed inbox, the encrypted
 * database and files. Unlock = unwrap the master key and open the database; lock = wipe and close. See docs/threat-model.md.
 * [enqueue] works in every state (it only needs the public inbox key); the inbox is drained into the memory when unlocked.
 */
class Vault(private val context: Context, private val clock: () -> Long = System::currentTimeMillis) {
    private val root = File(context.filesDir, "vault").apply { mkdirs() }
    private val inboxDir = File(context.filesDir, "inbox").apply { mkdirs() }
    private val dbFile = File(context.filesDir, "engram.db")
    private val blobDir = File(context.filesDir, "blobs")
    /** Where a vault snapshot is read into before anything of it is put in place ([restoreSnapshot]); never in a snapshot. */
    private val staging = File(context.filesDir, "restore.staging")
    /** A change of the master key (new words, D139): crash-safe, finished at the next unlock or recovery if it was cut off. */
    private val rotation = KeyRotation(context.filesDir, object : RotationHost {
        override fun openDb(dbKey: ByteArray) = SqlCipherDb.openOrNull(dbFile, dbKey)
        override fun rekey(db: io.github.namanwtf.engram.core.db.SqlDb, dbKey: ByteArray) {
            // a disk that fills up part way rolls the re-key back; it is said as such, not as a damaged memory
            try { (db as SqlCipherDb).rekey(dbKey) } catch (e: android.database.sqlite.SQLiteFullException) { throw NotEnoughSpaceException(dbFile.length() + KeyRotation.SPACE_MARGIN).initCause(e) }
        }
        override fun closeDb(db: io.github.namanwtf.engram.core.db.SqlDb) = db.close()
        override fun deviceWrap(master: ByteArray): ByteArray = keystore.wrap(master)
        override val inboxLock: Any get() = inboxDir
        // the location fixes buffered while locked are sealed to the inbox key too (D141): sealed again with the envelopes, and no
        // fix is sealed meanwhile (FixBuffer.add seals and writes under FixBuffer's own lock)
        override fun otherSealedFiles(): List<File> = FixBuffer.sealedFiles(context)
        override fun <T> withSealLocks(block: () -> T): T = synchronized(inboxDir) { synchronized(FixBuffer) { block() } }
    })
    private val keystore = KeystoreWrapper()
    private val words = BackupWordsFile(root)
    /** One thread for the inbox and for closing a locked session, so the two never overlap and a close always runs after the work it interrupted. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, WORKER_NAME).apply { isDaemon = true } }

    private val _state = MutableStateFlow(if (File(root, "vault.ok").exists()) VaultState.LOCKED else VaultState.UNINITIALIZED)
    val state: StateFlow<VaultState> = _state

    @Volatile var session: Session? = null
        private set

    /** True while a restore fills a new vault: the inbox is not drained (see [createForRestore]). */
    @Volatile private var holdInbox = false

    /** Bumped by every [lock]; an unlock that finds it changed while it was opening locks again. */
    @Volatile private var lockCount = 0

    /** The close of the last session that was locked, queued on [worker]. Anything that opens or deletes the files waits for it. */
    @Volatile private var closing: Future<*>? = null

    /**
     * Bumped by [unlock], [recover], [create], [createForRestore], [restoreSnapshot] and [destroy] **before** they touch a file. A
     * vault snapshot copies the files only while it stays the same ([stillLocked]); it is checked after every read, so a copy that
     * overlaps any of them is dropped. Nothing here ever waits for a snapshot: the copy notices and stops (D132).
     */
    private val generation = AtomicLong()

    init { synchronized(live) { live.removeAll { it.get() == null }; live += java.lang.ref.WeakReference(this) } }

    private val _inboxCount = MutableStateFlow(countInbox())
    /** Envelopes waiting to be opened (shown while locked: "3 things are waiting"). */
    val pendingInbox: StateFlow<Int> = _inboxCount

    fun keyProtection(): String = keystore.protection()

    // ---- lifecycle ------------------------------------------------------------------------------------------------------

    /**
     * Creates the vault and leaves it unlocked. The backup words are kept sealed inside it, to be read in Settings > Backup after a
     * screen-lock check (D100); nothing is shown here.
     */
    @Synchronized fun create() {
        createWith(Recovery.newEntropy())
    }

    /**
     * Creates an empty vault for a restore: a new master key and a new device key, wrapped for recovery with the phrase of the export
     * ([entropy], which the person has just typed and the export's header has accepted), so the same 17 words open the restored memory.
     * Leaves the vault unlocked, with the inbox held, so nothing lands in the memory the restore is about to fill. A capture that arrives
     * meanwhile (a share from another app) is refused, not filed later: when [endRestore] opens the inbox, the restore has just switched
     * share off, so the store turns it away and the envelope is deleted. The caller fills the vault
     * with [io.github.namanwtf.engram.core.export.Restorer], then calls [endRestore], or [destroy]s it if that fails.
     */
    @Synchronized fun createForRestore(entropy: ByteArray) {
        require(entropy.size == 32) { "entropy must be 32 bytes" }
        holdInbox = true
        // the entropy becomes this memory's backup words, kept sealed inside it like those of a new memory (D100)
        try { createWith(entropy) } catch (e: Throwable) { holdInbox = false; throw e }
    }

    /** The restore is in: the inbox is opened again (a capture that waited there is refused, every source being off now). */
    fun endRestore() { holdInbox = false; if (session != null) drainAsync() }

    /**
     * The export root of this vault ([io.github.namanwtf.engram.core.export.ExportFormat.exportRoot]), when [phrase] is this vault's
     * phrase: the phrase must unwrap the stored recovery copy of the master key, and that must be the master key of the open memory.
     * Null when it is not (or the memory is locked). The phrase is not kept; the caller zeroes the returned key when done. Only used
     * when this memory keeps no backup words (made by 0.1.0 and never recovered); otherwise see [storedExportRoot].
     */
    fun exportRootFor(phrase: String): ByteArray? {
        val s = session ?: return null
        val entropy = Recovery.fromPhrase(phrase) ?: return null
        try {
            val rec = File(root, "mk.rec").takeIf { it.exists() }?.readBytes() ?: return null
            val master = try { VaultKeys.unwrapFromRecovery(rec, entropy) } catch (_: CryptoException) { return null }
            val current = s.keys.masterCopy()
            try {
                return if (java.security.MessageDigest.isEqual(master, current)) ExportFormat.exportRoot(entropy) else null
            } finally { master.fill(0); current.fill(0) }
        } finally { entropy.fill(0) }
    }

    /**
     * The export root made from the backup words kept in this memory (D106: after a fresh screen-lock check, the person no longer types
     * them for an export). Null when none are kept or the memory is locked. The caller zeroes the result.
     */
    fun storedExportRoot(): ByteArray? {
        val s = session ?: return null
        return runCatching { synchronized(s.store.lock) { words.exportRoot(if (session === s) s.keys else null) } }.getOrNull()
    }

    /**
     * Whether this vault keeps backup words at all (the sealed file exists; it is opened, and checked, only by [storedExportRoot]). Needs
     * no key: automatic backup (D130) says "type your words" for a memory that has none.
     */
    fun keepsBackupWords(): Boolean = words.exists()

    private fun createWith(entropy: ByteArray) {
        check(_state.value == VaultState.UNINITIALIZED) { "vault exists" }
        closeOthers()
        awaitClose() // the files below are deleted: no close may still be reading them
        generation.incrementAndGet()
        staging.deleteRecursively()
        // an earlier attempt that died half-way left files but no vault.ok: start clean
        listOf(root, inboxDir, blobDir).forEach { d -> d.listFiles()?.forEach { it.delete() } }
        listOf("engram.db", "engram.db-journal", "engram.db-wal", "engram.db-shm").forEach { File(context.filesDir, it).delete() }
        keystore.delete()
        keystore.ensureKey()
        val master = VaultKeys.newMasterKey()
        val keys = VaultKeys(master.copyOf())
        try {
            writeAtomic(File(root, "mk.ks"), keystore.wrap(master))
            writeAtomic(File(root, "mk.rec"), VaultKeys.wrapForRecovery(master, entropy))
            val pair = SealedBox.generateKeyPair()
            writeAtomic(File(root, "inbox.pub"), pair.public.encoded)
            writeAtomic(File(root, "inbox.key"), Aead.seal(keys.inbox, pair.private.encoded, INBOX_AAD))
            words.write(keys, entropy)
            open(keys) // the database must open before the vault counts as created
            writeAtomic(File(root, "vault.ok"), "1".toByteArray()) // last: its presence means every file above is complete
        } catch (e: Throwable) {
            closeNow(detach(emit = false))
            _state.value = VaultState.UNINITIALIZED
            root.listFiles()?.forEach { it.delete() }
            File(context.filesDir, "engram.db").delete()
            keys.wipe()
            throw e
        } finally {
            master.fill(0)
            entropy.fill(0)
        }
    }

    /** Unwraps the master key with the Keystore and opens the memory. The caller has already checked who the user is (biometric / PIN). */
    @Synchronized fun unlock() {
        if (_state.value == VaultState.UNLOCKED) return
        check(_state.value == VaultState.LOCKED) { "no vault" }
        generation.incrementAndGet() // first: a snapshot being copied stops at its next read
        val before = lockCount
        val master = try { keystore.unwrap(File(root, "mk.ks").readBytes()) } catch (e: Exception) { throw KeyLostException(e) }
        open(VaultKeys(finishRotation(master)))
        if (lockCount != before) lock() // a lock was asked for while this was opening (screen off): it still applies
    }

    /** Opens the vault with the recovery phrase (a new phone, a reset Keystore) and re-wraps the master key with a fresh device key. */
    @Synchronized fun recover(phrase: String): Boolean {
        val entropy = Recovery.fromPhrase(phrase) ?: return false
        generation.incrementAndGet()
        val before = lockCount
        val keys = try { // every way out zeroes the entropy, a wrong phrase included
            val rec = File(root, "mk.rec").takeIf { it.exists() }?.readBytes() ?: return false
            val master = try { VaultKeys.unwrapFromRecovery(rec, entropy) } catch (_: CryptoException) { return false }
            try {
                closeNow(detach(emit = true))
                keystore.delete(); keystore.ensureKey()
                writeAtomic(File(root, "mk.ks"), keystore.wrap(master))
            } catch (e: Throwable) { master.fill(0); throw e }
            val k = VaultKeys(finishRotation(master))
            // the words just typed are the backup words: kept, so Settings can show them again (a vault from 0.1.0 had none)
            runCatching { if (words.read(k) == null) words.write(k, entropy) }
            k
        } finally { entropy.fill(0) }
        open(keys)
        if (lockCount != before) lock() // a lock was asked for while this was opening (screen off): it still applies
        return true
    }

    // ---- vault snapshots (automatic backup, D131 and D132) -----------------------------------------------------------------

    /**
     * For a vault snapshot: waits until the last session is closed (its database file closed, its keys zeroed) and returns the
     * generation the copy must keep ([stillLocked]); null when the vault is open, not set up, or was opened meanwhile. Never takes the
     * Vault's monitor, so an unlock is never kept waiting by it. Call off the main thread.
     */
    fun lockedGeneration(): Long? {
        if (_state.value != VaultState.LOCKED || changingKey) return null
        val g = generation.get()
        awaitClose()
        if (session != null || _state.value != VaultState.LOCKED || !File(root, "vault.ok").exists()) return null
        return g.takeIf { generation.get() == it }
    }

    /** True while nothing has opened, recovered, restored or deleted the vault since [lockedGeneration] returned [g]. */
    fun stillLocked(g: Long): Boolean = generation.get() == g && !changingKey && session == null && _state.value == VaultState.LOCKED

    /**
     * Restores a vault snapshot (snapshot format 1) onto this phone with the backup words alone ([entropy], zeroed when done), into a
     * new vault: the words open the snapshot's `mk.rec` before anything is written ([ExportException.Reason.WRONG_PHRASE] otherwise),
     * every part is read into a staging directory and checked against the trailer, then:
     *
     * 1. the master key is wrapped by a new device key (`mk.ks`); every other file is put in place as it was (the snapshot's `mk.rec`
     *    stays, so the same words keep opening it), and the words are kept sealed inside it (D100);
     * 2. the database opens (SQLCipher under the key from the master key: a wrong or changed file does not open), migrations run, and
     *    it must pass `PRAGMA quick_check` and have every attachment file it names;
     * 3. the envelopes that waited in the snapshot's inbox are filed, through the same path as every capture, with the switches as
     *    they were when they were captured;
     * 4. every capture source is set off and no other app stays approved (D93, [SnapshotSettle]);
     * 5. `vault.ok` is written and the memory opens, unlocked, with the inbox held until [endRestore].
     *
     * Any failure deletes everything (as [destroy]) and throws [ExportException] (DAMAGED when the restored memory does not open);
     * nothing of a bad snapshot stays. Returns the snapshot's header.
     */
    @Synchronized fun restoreSnapshot(input: InputStream, entropy: ByteArray, progress: (Long) -> Unit = {}, cancelled: () -> Boolean = { false }): SnapshotFormat.Header {
        check(_state.value == VaultState.UNINITIALIZED) { "vault exists" }
        closeOthers()
        generation.incrementAndGet()
        holdInbox = true
        var restored: io.github.namanwtf.engram.core.backup.RestoredSnapshot? = null
        var keys: VaultKeys? = null
        try {
            // nothing on this phone is touched until the words have opened the snapshot and every part of it has been read and checked
            restored = VaultSnapshot.restore(input, entropy, staging, Schema.VERSION, progress, cancelled) // reads it, never changes it
            listOf(root, inboxDir, blobDir).forEach { d -> d.listFiles()?.forEach { it.delete() } }
            listOf("engram.db", "engram.db-journal", "engram.db-wal", "engram.db-shm").forEach { File(context.filesDir, it).delete() }
            keystore.delete()
            keystore.ensureKey()
            writeAtomic(File(root, "mk.ks"), keystore.wrap(restored.master))
            for (path in restored.paths) {
                val to = File(context.filesDir, path)
                to.parentFile?.mkdirs()
                if (!File(staging, path).renameTo(to)) throw ExportException(ExportException.Reason.NO_ROOM, "could not put $path in place")
            }
            val k = VaultKeys(restored.master.copyOf()).also { keys = it }
            words.write(k, entropy)
            settleRestored(k, restored.header)
            writeAtomic(File(root, "vault.ok"), "1".toByteArray()) // last: its presence means every file above is complete
            keys = null
            open(k)
            return restored.header
        } catch (e: Throwable) {
            keys?.wipe()
            closeNow(detach(emit = false))
            _state.value = VaultState.UNINITIALIZED
            listOf(root, inboxDir, blobDir).forEach { d -> d.listFiles()?.forEach { it.delete() } }
            listOf("engram.db", "engram.db-journal", "engram.db-wal", "engram.db-shm").forEach { File(context.filesDir, it).delete() }
            runCatching { keystore.delete() }
            holdInbox = false
            _inboxCount.value = countInbox()
            throw when (e) {
                is ExportException -> e
                is IOException -> ExportException(ExportException.Reason.NO_ROOM, "the restored memory could not be written", e)
                else -> ExportException(ExportException.Reason.DAMAGED, "the restored memory did not open", e)
            }
        } finally {
            staging.deleteRecursively()
            restored?.master?.fill(0)
            entropy.fill(0)
        }
    }

    /** Steps 2 to 4 of [restoreSnapshot], on a database opened only for them (the switches are copied out only once they are off). */
    private fun settleRestored(keys: VaultKeys, header: SnapshotFormat.Header) {
        val db = SqlCipherDb.open(dbFile, keys.db)
        try {
            Schema.migrate(db)
            val check = db.query("PRAGMA quick_check") { it.getString(0) }
            if (check != listOf("ok")) throw ExportException(ExportException.Reason.DAMAGED, "the restored database is damaged")
            val missing = db.query("SELECT blob_name FROM attachments") { it.getString(0) }.count { !File(blobDir, it).isFile }
            if (missing > 0) throw ExportException(ExportException.Reason.DAMAGED, "$missing attachment files are missing")
            // inbox.pub travels in the clear: it must be the half of the key pair inbox.key holds, or captures made from now on would
            // be sealed to a key someone else may hold (D131)
            val priv = Aead.open(keys.inbox, File(root, "inbox.key").readBytes(), INBOX_AAD)
            try {
                if (!InboxKeyCheck.matches(File(root, "inbox.pub").readBytes(), priv)) throw ExportException(ExportException.Reason.DAMAGED, "inbox.pub does not belong to inbox.key")
            } finally { priv.fill(0) }
            // files no attachment row names (a snapshot can carry any allowed name) are not kept
            val named = db.query("SELECT blob_name FROM attachments") { it.getString(0) }.toSet()
            blobDir.listFiles()?.forEach { if (it.name !in named) it.delete() }
            val store = MemoryStore(db, keys, FileBlobStore(blobDir))
            store.open()
            try { SnapshotSettle.settle(store, header) } finally { runCatching { store.close() } }
        } finally { runCatching { db.close() } }
    }

    // ---- the backup words (D100) ------------------------------------------------------------------------------------------

    /**
     * The backup words, read from inside the open memory; null when none are kept. Throws [IllegalStateException] when locked. The
     * screen asks for the screen lock first (a fresh check, not the unlock of a minute ago).
     */
    fun backupWords(): String? {
        val s = session ?: throw IllegalStateException("locked")
        return synchronized(s.store.lock) { words.read(if (session === s) s.keys else null) }
    }

    /**
     * Keeps the backup words the person typed, for a memory that has none (made by 0.1.0): only when they are this memory's words
     * (they open its recovery copy to the open master key). False when they are not. Throws when locked. The phrase is not kept.
     */
    @Synchronized fun keepBackupWords(phrase: String): Boolean {
        val s = session ?: throw IllegalStateException("locked")
        val entropy = Recovery.fromPhrase(phrase) ?: return false
        try {
            return synchronized(s.store.lock) { words.keep(if (session === s) s.keys else null, entropy) }
        } finally { entropy.fill(0) }
    }

    /**
     * Makes new backup words for the open memory and returns them. The old words stop working, and so does every backup made before
     * with them, for anything made from now on: the memory gets a **new master key** (D139, [KeyRotation]): the database is re-keyed,
     * every file key wrapped again, the inbox gets a new key pair, and `mk.rec`, `mk.ks` and the kept words are written for the new
     * key. A crash part way loses nothing and the next unlock finishes it. The memory is closed meanwhile (with no LOCKED state shown)
     * and opens again with the new key. Throws when locked. Call off the main thread: the database is written again, page by page.
     */
    @Synchronized fun newBackupWords(): String {
        val s = session ?: throw IllegalStateException("locked")
        val before = lockCount // a screen-off lock while the keys change still applies once the memory opens again
        runCatching { drain() } // what waits in the inbox is filed first, so few envelopes need sealing again
        afterDrain()
        // the session is taken out of use here, or not at all: a lock during the drain (the screen went off) already queued its close,
        // which wipes the keys, so nothing is changed then. From here no snapshot starts or goes on until the change is over.
        synchronized(stateLock) {
            if (session !== s || _state.value != VaultState.UNLOCKED) throw IllegalStateException("locked")
            changingKey = true
            generation.incrementAndGet()
            session = null // without LOCKED shown: the memory opens again in a moment
        }
        try {
            val m1 = s.keys.masterCopy() // the session is ours alone now: nothing else closes it or wipes its keys
            val entropy = Recovery.newEntropy()
            try {
                closeNow(s)
                generation.incrementAndGet() // right before the files change
                val m2 = try {
                    worker.submit(Callable { rotation.prepare(m1, entropy); rotation.finish(m1) }).get()
                } catch (e: java.util.concurrent.ExecutionException) {
                    // the memory opens again with whatever key now opens it (the change finishes at the next unlock if it could not now);
                    // this retry right away does not use up one of the changes that may stop on an item (D139)
                    runCatching { if (!rotation.pending()) open(VaultKeys(m1.copyOf())) else open(VaultKeys(worker.submit(Callable { rotation.finish(m1, countTries = false) }).get())) }
                        .onFailure { synchronized(stateLock) { _state.value = VaultState.LOCKED } }
                    endKeyChange()
                    if (lockCount != before) lock()
                    throw e.cause ?: e
                }
                open(VaultKeys(m2))
                endKeyChange() // before the lock below, so the daily job it arms sees a locked vault it may copy
                if (lockCount != before) lock() // the screen went off meanwhile: it stays locked (BackupModel then does not show the words)
                return Recovery.toPhrase(entropy)
            } finally { m1.fill(0); entropy.fill(0) }
        } finally {
            endKeyChange()
        }
    }

    /** The change of key is over: the generation moves on (a snapshot started before is dropped), then snapshots may run again. */
    private fun endKeyChange() {
        if (!changingKey) return
        generation.incrementAndGet()
        changingKey = false
    }

    /** True from the moment [newBackupWords] takes the session until the change of key is over: no snapshot is taken meanwhile. */
    @Volatile private var changingKey = false

    /** Test hook: runs in [newBackupWords] right after the inbox is drained (a test locks there, as the screen going off would). */
    @androidx.annotation.VisibleForTesting internal var afterDrain: () -> Unit = {}

    /** Finishes a change of the master key that was cut off (from the old or the new [master]); returns the key to open with. */
    private fun finishRotation(master: ByteArray): ByteArray {
        if (!rotation.pending()) { rotation.discardUnprepared(); return master }
        try {
            awaitClose()
            return if (Thread.currentThread().name == WORKER_NAME) rotation.finish(master)
            else try { worker.submit(Callable { rotation.finish(master) }).get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
        } finally { master.fill(0) }
    }

    /**
     * After "forget everything": new words (and a new master key) for the empty memory; the kept words are replaced only when the change
     * succeeds. Throws as [newBackupWords] does ([io.github.namanwtf.engram.core.vault.NotEnoughSpaceException] among others); nothing
     * is changed then, and the old words still open the memory.
     */
    fun replaceBackupWordsAfterForget(): String = newBackupWords()

    /**
     * Locks the memory. Never blocks the caller (it is called from the main thread): the vault is LOCKED and [session] is null when this
     * returns, so no new work can start, and the database is closed and the keys are zeroed on the worker thread as soon as the work
     * that was in flight (a VACUUM, an envelope being stored) lets go. [unlock], [recover], [create] and [destroy] wait for that close.
     */
    fun lock() {
        lockCount++
        // the close is queued inside the same critical section that takes the session away, so an unlock that starts right after
        // always sees it and waits for it
        synchronized(stateLock) {
            val s = session ?: return
            session = null
            _state.value = VaultState.LOCKED
            closing = worker.submit { closeSession(s) }.also { f -> closes.removeIf { it.isDone }; closes += f }
        }
    }

    /** Takes the session out of use. Short, never waits on the store or on the Vault monitor; safe from any thread. */
    private fun detach(emit: Boolean): Session? = synchronized(stateLock) {
        val s = session ?: return null
        session = null // new work stops here
        if (emit) _state.value = VaultState.LOCKED
        s
    }

    private val stateLock = Any()


    /** Closes and wipes now, on the calling thread (which must not be the main thread). Used where the files are about to change. */
    private fun closeNow(s: Session?) {
        awaitClose()
        if (s != null) closeSession(s, brief = false)
    }

    /**
     * [brief]: the briefs' digest is made first (an ordinary lock). Not where the files are about to change (deleting, recovering,
     * restoring, a new key): the keys are wiped without that delay, and the digest is made at the next unlock.
     */
    private fun closeSession(s: Session, brief: Boolean = true) {
        // the briefs' digest (D161), from the memory as it is now, for the alarms that fire while it is closed; within a time budget,
        // so the keys are never kept in memory long for it (past the budget the digest is deleted and the brief says to open Engram)
        if (brief) runCatching { Briefs.compute(context, s.store, countInbox(), budgetMs = Briefs.LOCK_BUDGET_MS) { true } }
        // an envelope that is being stored finishes first (it holds the store lock); then nothing can touch the database again
        synchronized(s.store.lock) {
            // a forget whose compaction could not finish (or one put off for the charger, while charging) is finished before the
            // file is left closed, so a vault snapshot taken while locked copies a file without its traces (D134). secure_delete is
            // on for every connection (SqlCipherDb.open); the journal is a rollback journal, deleted at each commit, and there is no
            // WAL, so the checkpoint is a safeguard: the closed database is the one file engram.db and nothing beside it.
            // With a backup folder chosen, one put off for the charger runs now whatever the battery, so the next snapshot is clean
            // (D134). If one still cannot finish (no room for VACUUM), the snapshot waits: the flag below is read while locked.
            val backingUp = runCatching { BackupPrefs(context).folder != null }.getOrDefault(false)
            runCatching { s.store.forgetter.compactIfNeeded(includeDue = charging() || backingUp) }
            runCatching {
                val pending = s.store.forgetter.compactionPending() || (backingUp && s.store.forgetter.compactionDue())
                BackupPrefs(context).forgetPending = pending
            }
            runCatching { s.db.execute("PRAGMA wal_checkpoint(TRUNCATE)") }
            runCatching { s.store.close() }
            runCatching { s.db.close() }
            s.keys.wipe()
        }
    }

    /**
     * Before the files are deleted or made anew: every other [Vault] object of this process closes its session (as a lock does, without
     * the briefs' digest) and this waits for it. The app makes one Vault, so this finds none there; the instrumented tests make several,
     * and one left open would otherwise keep a connection to the deleted database whose next read (a digest refresh, a drain queued on
     * its thread) takes the new database's journal for a hot journal of its own, rolls it back and deletes it under the new vault.
     * Queued work of the other vault finds no session and does nothing.
     */
    private fun closeOthers() {
        if (Thread.currentThread().name == WORKER_NAME) return // never from a vault's own thread (a close there waits on nothing here)
        val others = synchronized(live) { live.removeAll { it.get() == null }; live.mapNotNull { it.get() }.filter { it !== this } }
        for (o in others) o.closeForAnother()
    }

    /** Another Vault is about to delete or make the files: this one's session goes, and its close is awaited. */
    private fun closeForAnother() {
        generation.incrementAndGet() // a snapshot this one was copying stops
        val c = synchronized(stateLock) {
            val s = session
            if (s == null) closing else {
                session = null
                _state.value = VaultState.LOCKED
                worker.submit { closeSession(s, brief = false) }.also { f -> closing = f; closes.removeIf { it.isDone }; closes += f }
            }
        } ?: return
        var interrupted = false
        while (true) {
            try { c.get(OTHER_CLOSE_WAIT_S, TimeUnit.SECONDS); break } catch (_: InterruptedException) { interrupted = true } catch (_: Exception) { break }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    /**
     * Waits until the last locked session has been closed, so the database file is never open twice; and any other [Vault]'s close
     * still running on the same files. The app makes one Vault, but a second one (the instrumented tests make several) must not delete
     * or create the database while another's close still reads it: that close's connection would take the new database's journal for
     * a hot journal of its own deleted file, roll it back and delete it under the new one (SQLite's "disk I/O error", code 5898).
     */
    private fun awaitClose() {
        var interrupted = false
        val c = synchronized(stateLock) { closing } // set in the same critical section that takes the session away
        while (true) {
            try { c?.get(); break } catch (_: InterruptedException) { interrupted = true } catch (_: Exception) { break }
        }
        // another Vault's close never waits on this one, so this cannot deadlock; the bound only keeps a stuck close from hanging here
        if (Thread.currentThread().name != WORKER_NAME) for (other in closes.toList()) {
            if (other === c) continue
            while (true) {
                try { other.get(OTHER_CLOSE_WAIT_S, TimeUnit.SECONDS); break } catch (_: InterruptedException) { interrupted = true } catch (_: Exception) { break }
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    private fun open(keys: VaultKeys) {
        awaitClose() // the file may still be open from the session that was just locked
        var db: SqlCipherDb? = null
        try {
            db = SqlCipherDb.open(dbFile, keys.db)
            // the time indexes (D151) only speed up reading a day (the brief's): if they cannot be made (a full phone), the memory opens without them
            val indexFailure = Schema.migrate(db)
            val store = MemoryStore(db, keys, FileBlobStore(blobDir))
            store.open()
            if (indexFailure != null) runCatching { store.audit.log("engram", "index_failed", "none", indexFailure.javaClass.simpleName) }
            // a forget that could not finish compacting last time; one that was put off (a calendar sync removed events) while charging
            runCatching { store.forgetter.compactIfNeeded(includeDue = charging()) }
            runCatching { store.audit.prune() } // the activity log keeps 90 days
            // envelopes a change of key could not carry to the new key (D139): deleted, and noted as the drain notes a rejected one
            val dropped = rotation.takeDropped()
            if (dropped > 0) runCatching { store.audit.log("engram", "inbox_rejected", "none", "captures or location fixes that could not be carried to the new key were deleted when the key changed", dropped) }
            // a forget by any path takes the reminder of what it removed with it (D104); one made before this version is caught here
            store.forgetter.onForgotten = { ids -> Reminders.cancel(context, ids) }
            // a note for a screenshot that has a reminder stays on its own (D320)
            store.hasReminder = { id -> Reminders.book(context).at(id) != null }
            // any forget deletes the briefs' digest at once and makes it again from what is left (D161)
            Briefs.attach(context, store) { refreshBriefAsync() }
            Briefs.flushAudit(context, store) // briefs posted while locked, counts only (D166)
            // the extras decided once (D302), and whether What matters counts, before anything reads the memory
            io.github.namanwtf.engram.extras.ExtrasMigration.run(context, store)
            briefAfterDrain = true
            runCatching { Reminders.retainOnly(context, Reminders.book(context).all().keys.filter { store.getItem(it) != null }.toSet()) }
            mirrorConsents(store)
            synchronized(stateLock) {
                session = Session(keys, db, store)
                _state.value = VaultState.UNLOCKED
            }
        } catch (e: Throwable) {
            runCatching { db?.close() }
            keys.wipe()
            throw e
        }
        applySources()
        drainAsync()
        backfillAsync()
    }

    /**
     * Titles for items kept before 0.2.0 (D103), after the unlock, on the worker thread, a small batch at a time: the store's lock is
     * held for one item at a time, and a lock stops it after the batch that is running.
     */
    private fun backfillAsync() {
        val s = session ?: return
        worker.execute {
            while (session === s) {
                if (runCatching { s.store.backfillGists(BACKFILL_BATCH) }.getOrDefault(0) == 0) break
            }
            // the owner's notes of the last weeks, read once by the rules that find their asks (D182); one note at a time under the lock
            if (session === s) runCatching { s.store.loops.reanalyzeOwnerNotes(cancelled = { session !== s }) }
        }
    }

    private fun charging(): Boolean = runCatching { context.getSystemService(BatteryManager::class.java).isCharging }.getOrDefault(false)

    /**
     * Copies the on/off state of each capture source to plain preferences so outside entry points (share, tile, the screenshot watcher,
     * the notification listener) can refuse while locked. Called when the memory opens and after every change of a consent, so the copy
     * never lags the database. Only plain preferences are written (it runs under the store's lock); [applySources] then starts or stops
     * what does the work. A screenshot consent that arrives without a position (a recovered vault on a new phone) starts watching from
     * now, not from the past.
     */
    fun mirrorConsents(store: MemoryStore = session!!.store) {
        val prefs = AppPrefs(context)
        CaptureSource.entries.forEach { prefs.setSourceOn(it.wire, store.consents.isEnabled(it.wire)) }
        // one flag per app that is switched on, read by the notification listener while locked; no trace of the others
        prefs.replaceScoped("notification:", store.consents.notificationApps().map { "notification:$it" }.toSet())
        if (store.consents.isEnabled(CaptureSource.SCREENSHOT.wire) && prefs.lastScreenshotAdded == 0L) prefs.lastScreenshotAdded = clock() / 1000
        // a source or a calendar switched: the briefs' digest goes and is made again (D161)
        if (session?.store === store) { Briefs.invalidate(context); refreshBriefAsync() }
    }

    /**
     * Makes the listener component and the screenshot job follow the copied switches. Talks to Android's package manager and job
     * scheduler, so it is called outside the store's lock. [rebindNotifications]: the notification source was just switched on, so the
     * listener (which steps away while the source is off) is asked to connect again. While an access flow for notifications is waiting
     * in Android's settings the component stays enabled, or the settings page could not list it.
     */
    fun applySources(rebindNotifications: Boolean = false) {
        val prefs = AppPrefs(context)
        val listen = prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false)
        if (listen || prefs.pendingFlow != CaptureSource.NOTIFICATION.wire) runCatching { NotificationAccess.setListening(context, listen, rebindNotifications) }
        runCatching { ScreenshotWatcher.schedule(context) } // arms the job when the source is on and the job is not waiting (no-op otherwise)
        // calls and places (D140, D141): the call log observer and the location requests follow the copied switches too
        runCatching { CallLogSource.observe(context, prefs.sourceOn(CaptureSource.CALL_LOG.wire, false)) }
        runCatching { PlacesSource.arm(context) }
    }

    /**
     * Seals [plain] to the inbox public key, as a capture is sealed while locked: used for the location fixes of an open stay (D141),
     * which only the unlocked memory can read. Null before the vault exists.
     */
    fun sealForMemory(plain: ByteArray): ByteArray? = File(root, "inbox.pub").takeIf { it.exists() }?.readBytes()?.let { SealedBox.seal(it, plain) }

    /** Runs [block] with an opener of what [sealForMemory] sealed (null for anything it cannot open); null while locked. */
    fun <T> withSealedOpener(block: ((ByteArray) -> ByteArray?) -> T): T? {
        val s = session ?: return null
        val pub = File(root, "inbox.pub").readBytes()
        val priv = Aead.open(s.keys.inbox, File(root, "inbox.key").readBytes(), INBOX_AAD)
        try { return block { env -> runCatching { SealedBox.open(priv, pub, env) }.getOrNull() } } finally { priv.fill(0) }
    }

    // ---- the sealed inbox -----------------------------------------------------------------------------------------------

    /**
     * Seals a capture to the inbox public key and writes it to disk. Works while locked. When unlocked it is ingested at once.
     * The inbox is capped (count and bytes) so another app cannot fill the disk through a share intent; notifications have a smaller
     * share of their own and make room for anything else (see [InboxQuota]).
     */
    fun enqueue(c: NewCapture) {
        val size = Envelope.sealedSize(c)
        val notification = c.source == CaptureSource.NOTIFICATION
        synchronized(inboxDir) {
            // read under the lock a change of the inbox key takes (D139): never sealed to a key on its way out
            val pub = File(root, "inbox.pub").takeIf { it.exists() }?.readBytes() ?: error("Engram is not set up yet")
            // the oldest notifications waiting make room, so this capture fits; nothing else is ever dropped
            val dropped = InboxQuota.makeRoom(inboxDir, size, notification) ?: error("the inbox is full")
            AppPrefs(context).addDroppedNotifications(dropped)
            // sealed straight into the file: a long voice note is not copied into another array first
            val target = File(inboxDir, Ids.new(clock()) + if (notification) InboxQuota.NOTIFICATION_SUFFIX else InboxQuota.SUFFIX)
            val tmp = File(inboxDir, target.name + ".tmp")
            try {
                FileOutputStream(tmp).use { fos ->
                    val out = BufferedOutputStream(fos, 64 * 1024)
                    Envelope.sealTo(pub, c, out)
                    out.flush()
                    fos.fd.sync()
                }
                if (!tmp.renameTo(target)) error("could not write the envelope")
            } catch (e: Throwable) {
                tmp.delete()
                throw e
            }
        }
        _inboxCount.value = countInbox()
        if (session != null) drainAsync()
    }

    /** Set at each unlock: the first drain after it works out the briefs' digest. */
    @Volatile private var briefAfterDrain = false

    fun drainAsync() { worker.execute { runCatching { drainNow() } } }

    /**
     * Opens every envelope and stores it. An envelope that cannot be opened (damaged, or not made for this vault) is deleted and noted
     * in the audit log; one that opens but cannot be stored (anything, an out-of-memory error on a huge envelope included) is retried at
     * the next drain and set aside after three tries, which are counted on disk before each try, so it can never block the ones behind
     * it, not even when it kills the process (see [SealedInbox]). Returns the number stored. Runs on the worker thread, after any drain
     * already queued, and waits for it: two drains at once would store the same envelope twice.
     */
    fun drain(): Int =
        if (Thread.currentThread().name == WORKER_NAME) drainNow() else worker.submit(Callable { drainNow() }).get()

    private fun drainNow(): Int {
        if (holdInbox) return 0 // a restore is filling the memory: the inbox waits for [endRestore]
        var s = session ?: return 0
        val pub = File(root, "inbox.pub").readBytes()
        val priv = Aead.open(s.keys.inbox, File(root, "inbox.key").readBytes(), INBOX_AAD)
        var stored = 0
        try {
            runCatching { synchronized(inboxDir) { SealedInbox.cleanStale(inboxDir) } } // left by a process killed mid-write
            for (f in SealedInbox.envelopes(inboxDir)) {
                s = session ?: break // locked meanwhile: stop, the rest waits for the next unlock
                val cur = s
                val filed = SealedInbox.fileOne(f, priv, pub, MAX_ENVELOPE_BYTES) { capture ->
                    synchronized(cur.store.lock) {
                        if (session !== cur) null else cur.store.capture(capture) is CaptureResult.Stored
                    }
                }
                when (filed) {
                    Filed.STORED -> stored++
                    Filed.REJECTED -> runCatching { cur.store.audit.log("engram", "inbox_rejected", "none", "an envelope could not be opened and was deleted") }
                    Filed.SET_ASIDE -> runCatching { cur.store.audit.log("engram", "inbox_set_aside", "none", "an envelope failed three times and was set aside") }
                    Filed.LOCKED -> break
                    Filed.REFUSED, Filed.RETRY -> Unit
                }
            }
        } finally { priv.fill(0) }
        _inboxCount.value = countInbox()
        armDeferredWork(s)
        // the first drain after an unlock brings the digest up to date (D161); later captures wait for the lock, which makes it again
        if (session === s && briefAfterDrain) { briefAfterDrain = false; runCatching { Briefs.compute(context, s.store, countInbox()) { session === s } } }
        return stored
    }

    /**
     * The briefs' digest again, on the worker thread, from the open memory (D161): after a forget, a change of a source or of the
     * briefs' settings. Nothing when locked: the digest made at the lock stands, and a forget while locked is not possible.
     */
    fun refreshBriefAsync() {
        val s = session ?: return
        worker.execute { if (session === s) runCatching { Briefs.compute(context, s.store, countInbox()) { session === s } } }
    }

    /**
     * Pictures waiting to be read: arm the charging-only OCR job. It is armed only when OCR is ready (models and dictionaries that fit);
     * jobs that failed before the installed models last changed are put back in the queue first.
     */
    private fun armDeferredWork(s: Session) {
        val app = context.applicationContext as? EngramApp
        val pending = runCatching {
            synchronized(s.store.lock) {
                if (session !== s) return@synchronized false
                if (app != null) runCatching { OcrRunner.requeueIfModelsChanged(app, s.store) }
                s.store.pendingJobs(MemoryStore.JOB_OCR).isNotEmpty()
            }
        }.getOrDefault(false)
        if (pending) runCatching { OcrJobService.schedule(context) }
        // screenshots kept before previews existed get theirs while charging (D192)
        val previews = runCatching { synchronized(s.store.lock) { session === s && ShotPreviews(s.store).anyMissing() } }.getOrDefault(false)
        if (previews) runCatching { ShotsJobService.schedule(context) }
    }

    /**
     * Deletes envelopes that are still waiting in the inbox, so "forget" also reaches what was captured and not yet filed. With no
     * [source], every pending envelope goes (no key needed). The capture source is inside the sealed payload (the file name only says
     * whether it is a notification, for the inbox quota), so with a [source] the header of each envelope is opened with the inbox key
     * and only those from that source are deleted; that
     * needs the unlocked vault (throws [IllegalStateException] when locked). Envelopes that cannot be opened are left alone: they are
     * rejected at the next drain. Runs on the worker thread, after any drain in progress, and waits for it. Returns how many were deleted.
     */
    fun purgeInbox(source: CaptureSource? = null): Int = worker.submit(Callable { purge(source) }).get()

    private fun purge(source: CaptureSource?): Int {
        val deleted = if (source == null) {
            synchronized(inboxDir) { SealedInbox.purgeAll(inboxDir) } // not while an envelope is being written
        } else {
            val s = session ?: throw IllegalStateException("locked")
            val pub = File(root, "inbox.pub").readBytes()
            val priv = Aead.open(s.keys.inbox, File(root, "inbox.key").readBytes(), INBOX_AAD)
            try { SealedInbox.purgeSource(inboxDir, priv, pub, MAX_ENVELOPE_BYTES, source) } finally { priv.fill(0) }
        }
        // the location fixes of a stay that is still open are part of "everything from places" (D144): the requests follow the switch
        // first (a source that is off is disarmed), then the buffer is cleared, and cleared once more behind any fix still being written
        if (source == null || source == CaptureSource.PLACES) runCatching {
            PlacesSource.arm(context)
            FixBuffer.clear(context)
            PlacesSource.execute { runCatching { FixBuffer.clear(context) } }
        }
        _inboxCount.value = countInbox()
        return deleted
    }

    private fun countInbox() = inboxDir.listFiles { x -> x.name.endsWith(".env") }?.size ?: 0

    /** Deletes everything (the vault, the database, files, the inbox and the imported models) and the device key. Used by "delete the vault". */
    @Synchronized fun destroy() {
        closeOthers()
        generation.incrementAndGet()
        closeNow(detach(emit = false)) // no LOCKED state on the way: the screens go from the open memory straight to the first screen
        File(root, "vault.ok").delete() // first: from here on the vault no longer counts as existing, whatever happens next
        staging.deleteRecursively()
        listOf(root, inboxDir, blobDir).forEach { d -> d.listFiles()?.forEach { it.delete() } }
        listOf("engram.db", "engram.db-journal", "engram.db-wal", "engram.db-shm").forEach { File(context.filesDir, it).delete() }
        runCatching { keystore.delete() } // a failing Keystore must not leave the vault half-destroyed on screen
        runCatching { OcrJobService.cancel(context) }
        runCatching { ShotsJobService.cancel(context) }
        runCatching { io.github.namanwtf.engram.voice.TranscribeJobService.cancel(context) }
        runCatching { ModelPacks.deleteAll(context) } // imported models go too, OCR and speech: "delete the vault" leaves nothing of Engram behind
        AppPrefs(context).clear()
        // automatic backup (D136): the folder's grant goes back to Android and its settings go; the backups stay in the folder
        runCatching { (context.applicationContext as? EngramApp)?.backups?.forgetSetup() ?: io.github.namanwtf.engram.backup.BackupPrefs(context).clear() }
        runCatching { Reminders.clearAll(context) }
        Briefs.destroy(context) // the digest and its key, the alarms and the settings of the briefs
        // the settings went back to their defaults: the switch follows without writing one (a written value would count as the person's)
        (context.applicationContext as? EngramApp)?.resetHideInScreenshots()
        runCatching { NotificationAccess.setListening(context, false) } // every source is off again, the listener with it
        runCatching { PlacesSource.disarm(context); FixBuffer.clear(context); CallLogSource.observe(context, false) }
        runCatching { PlacesSource.execute { runCatching { FixBuffer.clear(context) } } } // behind a fix that was still being written
        holdInbox = false
        _inboxCount.value = 0
        _state.value = VaultState.UNINITIALIZED
    }

    private companion object {
        const val WORKER_NAME = "engram-vault"
        const val BACKFILL_BATCH = 50
        val INBOX_AAD = "engram/inbox-key/v1".toByteArray()
        const val MAX_ENVELOPE_BYTES = Envelope.MAX_SEALED_BYTES
        const val OTHER_CLOSE_WAIT_S = 30L

        /** The closes still running, of every Vault in this process (see [awaitClose]). */
        val closes = java.util.concurrent.ConcurrentLinkedQueue<Future<*>>()

        /** Every Vault object of this process, weakly (see [closeOthers]): one in the app, several in the instrumented tests. */
        val live = ArrayList<java.lang.ref.WeakReference<Vault>>()
    }
}
