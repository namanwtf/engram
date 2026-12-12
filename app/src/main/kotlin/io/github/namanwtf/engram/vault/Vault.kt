package io.github.namanwtf.engram.vault

import android.content.Context
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.crypto.Aead
import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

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
    private val keystore = KeystoreWrapper()
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "engram-inbox").apply { isDaemon = true } }

    private val _state = MutableStateFlow(if (File(root, "vault.ok").exists()) VaultState.LOCKED else VaultState.UNINITIALIZED)
    val state: StateFlow<VaultState> = _state

    @Volatile var session: Session? = null
        private set

    private val _inboxCount = MutableStateFlow(countInbox())
    /** Envelopes waiting to be opened (shown while locked: "3 things are waiting"). */
    val pendingInbox: StateFlow<Int> = _inboxCount

    fun keyProtection(): String = keystore.protection()

    // ---- lifecycle ------------------------------------------------------------------------------------------------------

    /** Creates the vault and returns the recovery phrase (shown once, never stored). Leaves the vault unlocked. */
    @Synchronized fun create(): String {
        check(_state.value == VaultState.UNINITIALIZED) { "vault exists" }
        // an earlier attempt that died half-way left files but no vault.ok: start clean
        listOf(root, inboxDir, blobDir).forEach { d -> d.listFiles()?.forEach { it.delete() } }
        listOf("engram.db", "engram.db-journal", "engram.db-wal", "engram.db-shm").forEach { File(context.filesDir, it).delete() }
        keystore.delete()
        keystore.ensureKey()
        val master = VaultKeys.newMasterKey()
        val keys = VaultKeys(master.copyOf())
        val entropy = Recovery.newEntropy()
        try {
            writeAtomic(File(root, "mk.ks"), keystore.wrap(master))
            writeAtomic(File(root, "mk.rec"), VaultKeys.wrapForRecovery(master, entropy))
            val pair = SealedBox.generateKeyPair()
            writeAtomic(File(root, "inbox.pub"), pair.public.encoded)
            writeAtomic(File(root, "inbox.key"), Aead.seal(keys.inbox, pair.private.encoded, INBOX_AAD))
            open(keys) // the database must open before the vault counts as created
            writeAtomic(File(root, "vault.ok"), "1".toByteArray()) // last: its presence means every file above is complete
        } catch (e: Throwable) {
            lockLocked()
            root.listFiles()?.forEach { it.delete() }
            File(context.filesDir, "engram.db").delete()
            keys.wipe()
            throw e
        } finally {
            master.fill(0)
        }
        val phrase = Recovery.toPhrase(entropy)
        entropy.fill(0)
        return phrase
    }

    /** Unwraps the master key with the Keystore and opens the memory. The caller has already checked who the user is (biometric / PIN). */
    @Synchronized fun unlock() {
        if (_state.value == VaultState.UNLOCKED) return
        check(_state.value == VaultState.LOCKED) { "no vault" }
        val master = try { keystore.unwrap(File(root, "mk.ks").readBytes()) } catch (e: Exception) { throw KeyLostException(e) }
        open(VaultKeys(master))
    }

    /** Opens the vault with the recovery phrase (a new phone, a reset Keystore) and re-wraps the master key with a fresh device key. */
    @Synchronized fun recover(phrase: String): Boolean {
        val entropy = Recovery.fromPhrase(phrase) ?: return false
        val rec = File(root, "mk.rec").takeIf { it.exists() }?.readBytes() ?: return false
        val master = try { VaultKeys.unwrapFromRecovery(rec, entropy) } catch (_: CryptoException) { return false }
        lockLocked()
        keystore.delete(); keystore.ensureKey()
        writeAtomic(File(root, "mk.ks"), keystore.wrap(master))
        open(VaultKeys(master))
        return true
    }

    @Synchronized fun lock() = lockLocked()

    private fun lockLocked() {
        val s = session ?: return
        session = null // new work stops here; an envelope that is being stored finishes first (it holds the store lock)
        synchronized(s.store.lock) {
            runCatching { s.store.close() }
            runCatching { s.db.close() }
            s.keys.wipe()
        }
        _state.value = VaultState.LOCKED
    }

    private fun open(keys: VaultKeys) {
        var db: SqlCipherDb? = null
        try {
            db = SqlCipherDb.open(dbFile, keys.db)
            Schema.migrate(db)
            val store = MemoryStore(db, keys, FileBlobStore(blobDir))
            store.open()
            runCatching { store.forgetter.compactIfNeeded() } // a forget that could not finish compacting last time
            session = Session(keys, db, store)
            mirrorConsents(store)
            _state.value = VaultState.UNLOCKED
        } catch (e: Throwable) {
            runCatching { db?.close() }
            keys.wipe()
            throw e
        }
        drainAsync()
    }

    /** Copies the on/off state of each capture source to plain preferences so outside entry points can refuse while locked. */
    fun mirrorConsents(store: MemoryStore = session!!.store) {
        val prefs = AppPrefs(context)
        CaptureSource.entries.forEach { prefs.setSourceOn(it.wire, store.consents.isEnabled(it.wire)) }
    }

    // ---- the sealed inbox -----------------------------------------------------------------------------------------------

    /**
     * Seals a capture to the inbox public key and writes it to disk. Works while locked. When unlocked it is ingested at once.
     * The inbox is capped (count and bytes) so another app cannot fill the disk through a share intent.
     */
    fun enqueue(c: NewCapture) {
        val pub = File(root, "inbox.pub").takeIf { it.exists() }?.readBytes() ?: error("Engram is not set up yet")
        val sealed = Envelope.seal(pub, c)
        synchronized(inboxDir) {
            val files = inboxDir.listFiles { x -> x.name.endsWith(".env") }.orEmpty()
            check(files.size < MAX_INBOX_FILES && files.sumOf { it.length() } + sealed.size <= MAX_INBOX_BYTES) { "the inbox is full" }
            writeAtomic(File(inboxDir, Ids.new(clock()) + ".env"), sealed)
        }
        _inboxCount.value = countInbox()
        if (session != null) drainAsync()
    }

    fun drainAsync() { worker.execute { runCatching { drain() } } }

    private val failures = HashMap<String, Int>()

    /**
     * Opens every envelope and stores it. An envelope that cannot be opened (damaged, or not made for this vault) is deleted and noted
     * in the audit log; one that opens but cannot be stored is retried at the next unlock and set aside after three tries, so it can
     * never block the ones behind it. Returns the number stored.
     */
    fun drain(): Int {
        var s = session ?: return 0
        val pub = File(root, "inbox.pub").readBytes()
        val priv = Aead.open(s.keys.inbox, File(root, "inbox.key").readBytes(), INBOX_AAD)
        var stored = 0
        try {
            for (f in (inboxDir.listFiles { x -> x.name.endsWith(".env") } ?: emptyArray()).sortedBy { it.name }) {
                s = session ?: break // locked meanwhile: stop, the rest waits for the next unlock
                val capture = try {
                    if (f.length() > MAX_ENVELOPE_BYTES) throw CryptoException("too large")
                    Envelope.open(priv, pub, f.readBytes())
                } catch (e: CryptoException) {
                    s.store.audit.log("engram", "inbox_rejected", "none", "an envelope could not be opened and was deleted")
                    f.delete(); continue
                } catch (e: Exception) { continue }
                try {
                    synchronized(s.store.lock) {
                        if (session !== s) return stored
                        if (s.store.capture(capture) is CaptureResult.Stored) stored++
                    }
                    f.delete()
                    failures.remove(f.name)
                } catch (e: Exception) {
                    val n = (failures[f.name] ?: 0) + 1
                    failures[f.name] = n
                    if (n >= 3) { f.renameTo(File(f.parentFile, f.name + ".failed")); failures.remove(f.name) }
                }
            }
        } finally { priv.fill(0) }
        _inboxCount.value = countInbox()
        return stored
    }

    private fun countInbox() = inboxDir.listFiles { x -> x.name.endsWith(".env") }?.size ?: 0

    /** Writes to a temporary file, forces it to disk, then renames (so a power cut leaves the old file or the new one, never half). */
    private fun writeAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(tmp).use { it.write(bytes); it.flush(); it.fd.sync() }
        if (!tmp.renameTo(target)) { target.delete(); check(tmp.renameTo(target)) { "could not write ${target.name}" } }
    }

    /** Deletes everything (the vault, the database, files and the inbox) and the device key. Used by "forget everything and start over". */
    @Synchronized fun destroy() {
        lockLocked()
        File(root, "vault.ok").delete() // first: from here on the vault no longer counts as existing, whatever happens next
        listOf(root, inboxDir, blobDir).forEach { d -> d.listFiles()?.forEach { it.delete() } }
        listOf("engram.db", "engram.db-journal", "engram.db-wal", "engram.db-shm").forEach { File(context.filesDir, it).delete() }
        keystore.delete()
        AppPrefs(context).clear()
        _inboxCount.value = 0
        _state.value = VaultState.UNINITIALIZED
    }

    private companion object {
        val INBOX_AAD = "engram/inbox-key/v1".toByteArray()
        const val MAX_INBOX_FILES = 500
        const val MAX_INBOX_BYTES = 256L * 1024 * 1024
        const val MAX_ENVELOPE_BYTES = 64L * 1024 * 1024
    }
}
