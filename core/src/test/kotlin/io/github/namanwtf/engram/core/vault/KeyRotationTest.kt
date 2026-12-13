package io.github.namanwtf.engram.core.vault

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.backup.SnapshotFormat
import io.github.namanwtf.engram.core.backup.VaultSnapshot
import io.github.namanwtf.engram.core.crypto.Aead
import io.github.namanwtf.engram.core.crypto.BackupWords
import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.SqlDb
import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.inbox.SealedInbox
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.BlobStore
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * New words cut off the old ones (D139). The database here is plain SQLite with the key it would open with kept beside it, so a
 * wrong key does not open it, as with SQLCipher on the phone (where the instrumented test opens the real thing).
 */
class KeyRotationTest {
    private val tmp: File = Files.createTempDirectory("engram-rotation").toFile()
    private val files = File(tmp, "files").apply { mkdirs() }
    private val vault = File(files, "vault").apply { mkdirs() }
    private val inbox = File(files, "inbox").apply { mkdirs() }
    private val dbFile = File(files, "engram.db")
    private val keyFile = File(tmp, "db.key") // where SQLCipher keeps it: in the file itself; here beside it, out of any snapshot
    private val deviceKey = Aead.randomBytes(32)
    private val photo = Random(4).nextBytes(90_000)
    private val inboxAad = KeyRotation.INBOX_AAD

    @AfterTest fun clean() { tmp.deleteRecursively() }

    private class DirBlobs(private val dir: File) : BlobStore {
        init { dir.mkdirs() }
        override fun write(name: String, input: InputStream) { File(dir, name).outputStream().use { input.copyTo(it) } }
        override fun read(name: String): InputStream = File(dir, name).inputStream()
        override fun delete(name: String) { File(dir, name).delete() }
        override fun names(): List<String> = dir.list().orEmpty().toList()
    }

    private inner class Host : RotationHost {
        var failRekey = false
        override fun openDb(dbKey: ByteArray): SqlDb? = if (keyFile.readBytes().contentEquals(dbKey)) JdbcSqlDb(dbFile) else null
        override fun rekey(db: SqlDb, dbKey: ByteArray) { if (failRekey) throw IllegalStateException("crash"); KeyRotation.writeFile(keyFile, dbKey) }
        override fun closeDb(db: SqlDb) = db.close()
        override fun deviceWrap(master: ByteArray): ByteArray = Aead.seal(deviceKey, master)
        override val inboxLock = Any()
        val others = File(files, "places")
        override fun otherSealedFiles(): List<File> = others.listFiles().orEmpty().sortedBy { it.name }
    }

    private val host = Host()

    /** A vault as the phone lays it out, with an item, an attachment, an envelope waiting and one set aside. Returns MK and the words. */
    private fun vault(): Pair<ByteArray, ByteArray> {
        val m = VaultKeys.newMasterKey(); val k = VaultKeys(m.copyOf())
        val e = Recovery.newEntropy()
        KeyRotation.writeFile(File(vault, "mk.ks"), Aead.seal(deviceKey, m))
        KeyRotation.writeFile(File(vault, "mk.rec"), VaultKeys.wrapForRecovery(m, e))
        KeyRotation.writeFile(File(vault, "words.sealed"), BackupWords.seal(k, e))
        val pair = SealedBox.generateKeyPair()
        KeyRotation.writeFile(File(vault, "inbox.pub"), pair.public.encoded)
        KeyRotation.writeFile(File(vault, "inbox.key"), Aead.seal(k.inbox, pair.private.encoded, inboxAad))
        KeyRotation.writeFile(keyFile, k.db)
        val db = JdbcSqlDb(dbFile).also { Schema.migrate(it) }
        val store = MemoryStore(db, VaultKeys(m.copyOf()), DirBlobs(File(files, "blobs"))).also { it.open() }
        store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "Asha's flat is 4B", "", 1L))
        store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.PHOTO, "", "", 2L, attachments = listOf(NewAttachment("image", "image/jpeg", photo.copyOf()))))
        db.close()
        envelope(pair.public.encoded, "waiting while locked", "01KBX00000000000000000000A.env")
        envelope(pair.public.encoded, "set aside", "01KBX00000000000000000000B.env.failed")
        return m to e
    }

    private fun envelope(pub: ByteArray, text: String, name: String) =
        File(inbox, name).outputStream().use { Envelope.sealTo(pub, NewCapture(CaptureSource.SHARE, ItemKind.NOTE, text, "", 3L), it) }

    private fun deviceMaster(): ByteArray = Aead.open(deviceKey, File(vault, "mk.ks").readBytes())

    private fun snapshot(): ByteArray = ByteArrayOutputStream().also { VaultSnapshot(files).write(it, Schema.VERSION, "0a1b2c3d", 1L, { true }) }.toByteArray()

    /** Everything the memory holds opens with [m]: the database, the attachment, the envelopes, and [e] are its kept words. */
    private fun assertWhole(m: ByteArray, e: ByteArray, envelopes: Int = 1) {
        val k = VaultKeys(m.copyOf())
        val db = assertNotNull(host.openDb(k.db), "the database opens with the master key")
        try {
            val store = MemoryStore(db, VaultKeys(m.copyOf()), DirBlobs(File(files, "blobs"))).also { it.open() }
            assertTrue("Asha's flat is 4B" in db.query("SELECT text FROM items") { it.getString(0) })
            val att = db.query("SELECT id FROM attachments") { it.getString(0) }.single()
            assertContentEquals(photo, ByteArrayOutputStream().also { store.openAttachment(att)!!.copyTo(it) }.toByteArray())
            assertEquals(0, db.query("SELECT COUNT(*) FROM meta WHERE key LIKE 'key_rotation%'") { it.getLong(0) }.single())
        } finally { db.close() }
        val pub = File(vault, "inbox.pub").readBytes()
        val priv = Aead.open(k.inbox, File(vault, "inbox.key").readBytes(), inboxAad)
        for (env in SealedInbox.envelopes(inbox, withFailed = true)) {
            assertNotNull(env.inputStream().use { Envelope.open(priv, pub, it, env.length()) }.text, env.name)
        }
        // after a change the set-aside one is gone (it would never be filed, and its key goes); the waiting one is kept
        assertEquals(envelopes, SealedInbox.envelopes(inbox, withFailed = true).size, "no waiting envelope lost")
        assertNotNull(BackupWords.open(k, File(vault, "words.sealed").readBytes(), File(vault, "mk.rec").readBytes()))
        assertContentEquals(m, VaultKeys.unwrapFromRecovery(File(vault, "mk.rec").readBytes(), e))
        assertContentEquals(m, deviceMaster())
        assertTrue(vault.list()!!.none { it.startsWith("rotate.") }, "nothing of the change is left")
    }

    @Test fun newWordsCutOffTheOldWordsAndEveryOldSnapshot() {
        val (m1, e1) = vault()
        val old = snapshot()
        val e2 = Recovery.newEntropy()
        val rotation = KeyRotation(files, host)
        rotation.prepare(m1, e2)
        val m2 = rotation.finish(m1)
        assertFalse(m1.contentEquals(m2), "a new master key, not a new wrap of the old one")
        assertWhole(m2, e2)
        val new = snapshot()

        // someone with the old words and an old snapshot: the old master key
        val staging = File(tmp, "staging")
        val fromOld = VaultSnapshot.restore(ByteArrayInputStream(old), e1.copyOf(), staging, Schema.VERSION)
        assertContentEquals(m1, fromOld.master)
        staging.deleteRecursively()
        // ...opens nothing of the new snapshot: not its mk.rec,
        assertEquals(ExportException.Reason.WRONG_PHRASE, assertFailsWith<ExportException> { VaultSnapshot.restore(ByteArrayInputStream(new), e1.copyOf(), staging, Schema.VERSION) }.reason)
        // not its database, inbox key or wrapped file keys
        val k1 = VaultKeys(m1.copyOf())
        val parts = parts(new)
        assertFalse(parts.getValue("engram.db").let { File(tmp, "new.db").apply { writeBytes(it) } }.let { keyFile.readBytes().contentEquals(k1.db) })
        assertFailsWith<CryptoException> { Aead.open(k1.inbox, parts.getValue(SnapshotFormat.INBOX_KEY), inboxAad) }
        val newDb = JdbcSqlDb(File(tmp, "new.db"))
        val (id, wrapped) = newDb.query("SELECT id, wrapped_key FROM attachments") { it.getString(0) to it.getBlob(1) }.single()
        newDb.close()
        assertFailsWith<CryptoException> { Aead.open(k1.files, wrapped, id.toByteArray()) }
        // the new words open it all
        VaultSnapshot.restore(ByteArrayInputStream(new), e2.copyOf(), staging, Schema.VERSION).master.let { assertContentEquals(m2, it) }
    }

    /** The parts of a snapshot by path (read without any key: the bytes are the vault's own). */
    private fun parts(snapshot: ByteArray): Map<String, ByteArray> {
        val d = java.io.DataInputStream(ByteArrayInputStream(snapshot))
        d.skipBytes(5); d.skipBytes(d.readUnsignedShort())
        val out = LinkedHashMap<String, ByteArray>()
        while (d.readUnsignedByte() == 1) {
            val p = ByteArray(d.readUnsignedShort()).also { d.readFully(it) }.toString(Charsets.UTF_8)
            out[p] = ByteArray(d.readLong().toInt()).also { d.readFully(it) }
        }
        return out
    }

    @Test fun aCrashAtAnyStepLosesNothingAndTheNextUnlockFinishes() {
        val steps = listOf("prepared", "rewrapped", "rekeyed", "reseal:01KBX00000000000000000000A.env", "inbox", "inbox-key", "words", "rec", "ks", "done")
        for (step in steps) {
            tmp.listFiles()!!.forEach { it.deleteRecursively() }
            files.mkdirs(); vault.mkdirs(); inbox.mkdirs()
            val (m1, e1) = vault()
            val e2 = Recovery.newEntropy()
            val rotation = KeyRotation(files, host)
            rotation.beforeStep = { if (it == step) throw IllegalStateException("killed at $it") }
            assertFailsWith<IllegalStateException>(step) { rotation.prepare(m1, e2); rotation.finish(m1) }

            // no snapshot of a vault between two keys
            if (rotation.pending()) assertFailsWith<io.github.namanwtf.engram.core.backup.SnapshotException>(step) { snapshot() }
            // the next unlock: the master key the Keystore gives, whichever it is by now
            val next = KeyRotation(files, host)
            val m = next.finish(deviceMaster())
            if (step == "prepared") {
                assertContentEquals(m1, m, "a change that was never prepared is dropped")
                assertWhole(m1, e1, envelopes = 2)
            } else {
                assertFalse(m.contentEquals(m1), step)
                assertWhole(m, e2)
            }
        }
    }

    @Test fun aCrashThenARecoveryWithEitherWordsFinishes() {
        for (step in listOf("rekeyed", "inbox-key", "rec", "ks")) {
            tmp.listFiles()!!.forEach { it.deleteRecursively() }
            files.mkdirs(); vault.mkdirs(); inbox.mkdirs()
            val (m1, e1) = vault()
            val e2 = Recovery.newEntropy()
            val rotation = KeyRotation(files, host)
            rotation.beforeStep = { if (it == step) throw IllegalStateException("killed") }
            assertFailsWith<IllegalStateException> { rotation.prepare(m1, e2); rotation.finish(m1) }
            // the Keystore is gone: the words the person has (the old ones; the new ones once mk.rec was swapped) open mk.rec
            val rec = File(vault, "mk.rec").readBytes()
            val m = runCatching { VaultKeys.unwrapFromRecovery(rec, e1.copyOf()) }.getOrElse { VaultKeys.unwrapFromRecovery(rec, e2.copyOf()) }
            val done = KeyRotation(files, host).finish(m)
            assertWhole(done, e2)
        }
    }

    @Test fun aFailedRekeyKeepsTheOldKeyWorkingUntilItIsFinished() {
        val (m1, _) = vault()
        val e2 = Recovery.newEntropy()
        host.failRekey = true
        val rotation = KeyRotation(files, host)
        rotation.prepare(m1, e2)
        assertFailsWith<IllegalStateException> { rotation.finish(m1) }
        assertContentEquals(m1, deviceMaster(), "mk.ks still holds the old key")
        assertTrue(rotation.pending())
        host.failRekey = false
        assertWhole(KeyRotation(files, host).finish(deviceMaster()), e2)
    }

    @Test fun aWrongKeyCannotFinishAChange() {
        val (m1, _) = vault()
        val rotation = KeyRotation(files, host)
        rotation.prepare(m1, Recovery.newEntropy())
        assertFailsWith<CryptoException> { rotation.finish(VaultKeys.newMasterKey()) }
        assertTrue(rotation.pending())
        assertNull(File(vault, "mk.ks").takeIf { !it.exists() })
    }

    @Test fun aCaptureMadeBetweenTheTwoInboxRenamesOpensAfterTheChange() {
        val (m1, _) = vault()
        val e2 = Recovery.newEntropy()
        val rotation = KeyRotation(files, host)
        rotation.beforeStep = { if (it == "inbox-key") throw IllegalStateException("killed") }
        assertFailsWith<IllegalStateException> { rotation.prepare(m1, e2); rotation.finish(m1) }
        // locked, the phone captures: sealed to the public key now in place
        envelope(File(vault, "inbox.pub").readBytes(), "shared while the change was cut off", "01KBX00000000000000000000C.env")
        val m2 = KeyRotation(files, host).finish(deviceMaster())
        val k2 = VaultKeys(m2.copyOf())
        val priv = Aead.open(k2.inbox, File(vault, "inbox.key").readBytes(), inboxAad)
        val pub = File(vault, "inbox.pub").readBytes()
        val texts = SealedInbox.envelopes(inbox, withFailed = true).map { f -> f.inputStream().use { Envelope.open(priv, pub, it, f.length()) }.text }
        assertTrue("shared while the change was cut off" in texts)
        assertEquals(2, texts.size)
        assertTrue(vault.list()!!.none { it.startsWith("rotate.") })
    }

    @Test fun onlyThePublicKeyLeftToRenameIsFinishedNotStuck() {
        val (m1, _) = vault()
        val e2 = Recovery.newEntropy()
        val rotation = KeyRotation(files, host)
        rotation.beforeStep = { if (it == "words") throw IllegalStateException("killed") }
        assertFailsWith<IllegalStateException> { rotation.prepare(m1, e2); rotation.finish(m1) }
        // the state the renames left in the other order: the private key in place, rotate.pub still beside it
        val pub2 = File(vault, "inbox.pub").readBytes()
        KeyRotation.writeFile(File(vault, KeyRotation.PUB), pub2)
        KeyRotation.writeFile(File(vault, "inbox.pub"), SealedBox.generateKeyPair().public.encoded)
        val m2 = KeyRotation(files, host).finish(deviceMaster())
        assertContentEquals(pub2, File(vault, "inbox.pub").readBytes())
        assertWhole(m2, e2)
    }

    @Test fun aDamagedEnvelopeIsLeftAndTheChangeFinishes() {
        val (m1, _) = vault()
        File(inbox, "01KBX00000000000000000000D.env").writeBytes(Random(9).nextBytes(500))
        val e2 = Recovery.newEntropy()
        val rotation = KeyRotation(files, host)
        rotation.prepare(m1, e2)
        val m2 = rotation.finish(m1)
        assertFalse(rotation.pending())
        File(inbox, "01KBX00000000000000000000D.env").delete()
        assertWhole(m2, e2)
    }

    @Test fun tooLittleFreeSpaceIsRefusedBeforeAnythingAndSaidAtTheNextUnlock() {
        val (m1, e1) = vault()
        var free = 0L
        val short = KeyRotation(files, host) { free }
        // refused before the change starts: nothing written, the old key opens everything
        assertFailsWith<NotEnoughSpaceException> { short.prepare(m1, Recovery.newEntropy()) }
        assertFalse(short.pending())
        assertTrue(vault.list()!!.none { it.startsWith("rotate.") })
        assertWhole(m1, e1, envelopes = 2)
        // room at the start, then the disk filled up before the re-key: said as such, and finished once there is room
        free = Long.MAX_VALUE
        val e2 = Recovery.newEntropy()
        short.beforeStep = { if (it == "rewrapped") free = 0L }
        short.prepare(m1, e2)
        val err = assertFailsWith<NotEnoughSpaceException> { short.finish(m1) }
        assertTrue(err.needed >= dbFile.length())
        assertTrue(short.pending())
        assertContentEquals(m1, deviceMaster())
        free = Long.MAX_VALUE
        assertWhole(KeyRotation(files, host) { free }.finish(deviceMaster()), e2)
    }

    @Test fun anOutOfMemoryOnceOnlyLosesNothing() {
        val (m1, _) = vault()
        val e2 = Recovery.newEntropy()
        val rotation = KeyRotation(files, host)
        rotation.open = { _, _, _, _ -> throw OutOfMemoryError("a busy heap at unlock") }
        rotation.prepare(m1, e2)
        assertFailsWith<OutOfMemoryError> { rotation.finish(m1) }
        assertTrue(rotation.pending(), "stopped, to be tried again")
        // the next unlock has the memory it needs: the voice note is carried to the new key, not deleted
        val next = KeyRotation(files, host)
        val m2 = next.finish(deviceMaster())
        assertWhole(m2, e2) // the waiting envelope opens with the new key
        assertEquals(1, next.takeDropped(), "only the set-aside one")
    }

    @Test fun anEnvelopeThatAlwaysFailsIsDroppedAfterSoManyTriesAndTheMemoryOpens() {
        for (fail in listOf<() -> Nothing>({ throw java.io.IOException("a bad sector") }, { throw OutOfMemoryError("too large for this phone") })) {
            tmp.listFiles()!!.forEach { it.deleteRecursively() }
            files.mkdirs(); vault.mkdirs(); inbox.mkdirs()
            val (m1, _) = vault()
            val e2 = Recovery.newEntropy()
            KeyRotation(files, host).prepare(m1, e2)
            var unlocks = 0
            var m2: ByteArray? = null
            while (m2 == null) {
                unlocks++
                assertTrue(unlocks <= KeyRotation.MAX_ITEM_TRIES + 1, "never locked out for good")
                val r = KeyRotation(files, host).apply { open = { _, _, _, _ -> fail() } }
                m2 = runCatching { r.finish(deviceMaster()) }.getOrNull()
            }
            assertEquals(KeyRotation.MAX_ITEM_TRIES + 1, unlocks, "dropped only after ${KeyRotation.MAX_ITEM_TRIES} changes stopped on it")
            assertWhole(m2, e2, envelopes = 0)
            // the note for the activity log survived the instances (as it would a crash before the memory opens)
            assertEquals(2, KeyRotation(files, host).takeDropped(), "the envelope and the set-aside one")
            assertEquals(0, KeyRotation(files, host).takeDropped(), "noted once")
        }
    }

    @Test fun aReadErrorStopsTheChangeAndTheNextUnlockFinishesIt() {
        val (m1, _) = vault()
        val e2 = Recovery.newEntropy()
        val rotation = KeyRotation(files, host)
        rotation.open = { _, _, _, _ -> throw java.io.IOException("read error") }
        rotation.prepare(m1, e2)
        assertFailsWith<java.io.IOException> { rotation.finish(m1) }
        assertTrue(rotation.pending())
        assertWhole(KeyRotation(files, host).finish(deviceMaster()), e2)
    }

    @Test fun otherFilesSealedToTheInboxKeyAreSealedAgain() {
        val (m1, _) = vault()
        host.others.mkdirs()
        val fix = File(host.others, "a.fix").apply { writeBytes(SealedBox.seal(File(vault, "inbox.pub").readBytes(), "12.97,77.59".toByteArray())) }
        val bad = File(host.others, "b.fix").apply { writeBytes(Random(5).nextBytes(200)) }
        val e2 = Recovery.newEntropy()
        val rotation = KeyRotation(files, host)
        rotation.prepare(m1, e2)
        val k2 = VaultKeys(rotation.finish(m1))
        val priv = Aead.open(k2.inbox, File(vault, "inbox.key").readBytes(), inboxAad)
        assertEquals("12.97,77.59", String(SealedBox.open(priv, File(vault, "inbox.pub").readBytes(), fix.readBytes())))
        assertFalse(bad.exists(), "one that never opened is not kept")
    }

    @Test fun fiveEnvelopesThatAlwaysFailStillOpenTheMemoryByTheFourthUnlock() {
        val (m1, _) = vault()
        val pub = File(vault, "inbox.pub").readBytes()
        for (c in "CDEF") envelope(pub, "waiting $c", "01KBX00000000000000000000$c.env")
        val e2 = Recovery.newEntropy()
        KeyRotation(files, host).prepare(m1, e2)
        var unlocks = 0
        var m2: ByteArray? = null
        while (m2 == null) {
            unlocks++
            assertTrue(unlocks <= KeyRotation.MAX_ITEM_TRIES + 1, "the bound does not grow with the number of items")
            val r = KeyRotation(files, host).apply { open = { _, _, _, _ -> throw OutOfMemoryError("too large for this phone") } }
            m2 = runCatching { r.finish(deviceMaster()) }.getOrNull()
        }
        assertEquals(KeyRotation.MAX_ITEM_TRIES + 1, unlocks)
        assertWhole(m2, e2, envelopes = 0)
        assertEquals(6, KeyRotation(files, host).takeDropped(), "the five that failed and the set-aside one")
    }

    @Test fun theRetryRightAfterAFailedChangeDoesNotUseUpATry() {
        val (m1, _) = vault()
        val e2 = Recovery.newEntropy()
        val oom: (ByteArray, ByteArray, InputStream, Long) -> io.github.namanwtf.engram.core.model.NewCapture = { _, _, _, _ -> throw OutOfMemoryError("a busy heap") }
        KeyRotation(files, host).prepare(m1, e2)
        // the foreground change fails, and the vault retries at once only to reopen the memory: one try used, not two
        assertFailsWith<OutOfMemoryError> { KeyRotation(files, host).apply { open = oom }.finish(m1) }
        assertFailsWith<OutOfMemoryError> { KeyRotation(files, host).apply { open = oom }.finish(m1, countTries = false) }
        // two more unlocks that fail: still not the last chance, so the capture is not deleted
        repeat(2) { assertFailsWith<OutOfMemoryError> { KeyRotation(files, host).apply { open = oom }.finish(deviceMaster()) } }
        assertTrue(File(inbox, "01KBX00000000000000000000A.env").exists())
        // and once there is memory again, it is carried to the new key
        assertWhole(KeyRotation(files, host).finish(deviceMaster()), e2)
    }

    @Test fun aResumedChangeWithAFullDiskStopsAndKeepsEveryCapture() {
        val (m1, _) = vault()
        val e2 = Recovery.newEntropy()
        val first = KeyRotation(files, host)
        first.beforeStep = { if (it == "rekeyed") throw IllegalStateException("killed") }
        first.prepare(m1, e2)
        assertFailsWith<IllegalStateException> { first.finish(m1) }
        // the next unlock is past the re-key, and the storage is full now
        var free = 0L
        val err = assertFailsWith<NotEnoughSpaceException> { KeyRotation(files, host) { free }.finish(deviceMaster()) }
        assertTrue(err.needed >= KeyRotation.INBOX_MARGIN)
        assertEquals(2, SealedInbox.envelopes(inbox, withFailed = true).size, "nothing deleted for want of space")
        free = Long.MAX_VALUE
        assertWhole(KeyRotation(files, host) { free }.finish(deviceMaster()), e2)
    }

    @Test fun aDiskThatFillsDuringTheLastChanceStopsTheChangeAndKeepsTheCapture() {
        val (m1, _) = vault()
        val e2 = Recovery.newEntropy()
        KeyRotation(files, host).prepare(m1, e2)
        val ioErr: (ByteArray, ByteArray, InputStream, Long) -> io.github.namanwtf.engram.core.model.NewCapture = { _, _, _, _ -> throw java.io.IOException("a bad sector") }
        // three changes stop on it, so the next pass is its last chance
        repeat(KeyRotation.MAX_ITEM_TRIES) { assertFailsWith<java.io.IOException> { KeyRotation(files, host).apply { open = ioErr }.finish(deviceMaster()) } }
        // room at the check, then the storage fills during the pass: the write error is for want of space, not a reason to delete
        var free = Long.MAX_VALUE
        val full = KeyRotation(files, host) { free }.apply { open = { _, _, _, _ -> free = 0L; throw java.io.IOException("no space left on device") } }
        val err = assertFailsWith<NotEnoughSpaceException> { full.finish(deviceMaster()) }
        assertTrue(err.cause is java.io.IOException)
        assertTrue(File(inbox, "01KBX00000000000000000000A.env").exists(), "the capture is kept")
        // as often as it happens: a full storage never adds up to a deletion untried
        repeat(3) {
            free = Long.MAX_VALUE
            assertFailsWith<NotEnoughSpaceException> { KeyRotation(files, host) { free }.apply { open = { _, _, _, _ -> free = 0L; throw java.io.IOException("full") } }.finish(deviceMaster()) }
        }
        assertTrue(File(inbox, "01KBX00000000000000000000A.env").exists(), "still kept")
        free = Long.MAX_VALUE
        assertWhole(KeyRotation(files, host) { free }.finish(deviceMaster()), e2)
    }

    @Test fun theSpaceCheckNeedsTheLargestItemNotTheWholeInbox() {
        val (m1, _) = vault()
        // a 20 MB set-aside envelope: deleted by the change, never sealed again, so it needs no room
        java.io.RandomAccessFile(File(inbox, "01KBX00000000000000000000C.env.failed"), "rw").use { it.setLength(20L * 1024 * 1024) }
        val e2 = Recovery.newEntropy()
        val first = KeyRotation(files, host)
        first.beforeStep = { if (it == "rekeyed") throw IllegalStateException("killed") }
        first.prepare(m1, e2)
        assertFailsWith<IllegalStateException> { first.finish(m1) }
        // resumed past the re-key with 15 MB free: enough for the one waiting envelope and the margin
        val m2 = KeyRotation(files, host) { 15L * 1024 * 1024 }.finish(deviceMaster())
        assertWhole(m2, e2)
        assertFalse(File(inbox, "01KBX00000000000000000000C.env.failed").exists())
    }

    @Test fun anItemThatKillsTheProcessOnItsLastChanceIsTriedOnceMoreThenDeleted() {
        for (kills in 1..2) {
            tmp.listFiles()!!.forEach { it.deleteRecursively() }
            files.mkdirs(); vault.mkdirs(); inbox.mkdirs()
            val (m1, _) = vault()
            val e2 = Recovery.newEntropy()
            KeyRotation(files, host).prepare(m1, e2)
            val oom: (ByteArray, ByteArray, InputStream, Long) -> io.github.namanwtf.engram.core.model.NewCapture = { _, _, _, _ -> throw OutOfMemoryError("a busy heap") }
            repeat(KeyRotation.MAX_ITEM_TRIES) { assertFailsWith<OutOfMemoryError> { KeyRotation(files, host).apply { open = oom }.finish(deviceMaster()) } }
            // what last-chance passes killed on the envelope leave behind (the process died after the note, before anything else)
            repeat(kills) { File(vault, KeyRotation.TRIES).appendText("last=inbox/01KBX00000000000000000000A.env\n") }
            val r = KeyRotation(files, host)
            val m2 = r.finish(deviceMaster())
            if (kills == 1) {
                // one kill could be a passing one (swiped away): tried again, and here it opens, so it is carried along
                assertWhole(m2, e2)
                assertEquals(1, r.takeDropped(), "only the set-aside one")
            } else {
                // killed on two last chances: deleted untried, so it cannot keep the memory closed
                assertWhole(m2, e2, envelopes = 0)
                assertEquals(2, r.takeDropped())
            }
        }
    }

    @Test fun aDiskThatFillsDuringAnEarlyPassSaysNoSpaceAndUsesNoTry() {
        val (m1, _) = vault()
        val e2 = Recovery.newEntropy()
        KeyRotation(files, host).prepare(m1, e2)
        // room at the check, then the storage fills while the envelope is sealed again, as often as it happens
        var free = Long.MAX_VALUE
        repeat(KeyRotation.MAX_ITEM_TRIES + 2) {
            free = Long.MAX_VALUE
            val r = KeyRotation(files, host) { free }.apply { open = { _, _, _, _ -> free = 0L; throw java.io.IOException("no space left on device") } }
            val err = assertFailsWith<NotEnoughSpaceException> { r.finish(deviceMaster()) }
            assertTrue(err.cause is java.io.IOException, "the write error is kept as the cause")
        }
        assertTrue(File(inbox, "01KBX00000000000000000000A.env").exists(), "the capture is kept")
        // none of those stops counted: three passes that fail otherwise are still needed before the last chance
        val oom: (ByteArray, ByteArray, InputStream, Long) -> io.github.namanwtf.engram.core.model.NewCapture = { _, _, _, _ -> throw OutOfMemoryError("a busy heap") }
        repeat(KeyRotation.MAX_ITEM_TRIES) { assertFailsWith<OutOfMemoryError> { KeyRotation(files, host).apply { open = oom }.finish(deviceMaster()) } }
        assertTrue(File(inbox, "01KBX00000000000000000000A.env").exists(), "not deleted before its last chance")
        assertWhole(KeyRotation(files, host).finish(deviceMaster()), e2)
    }
}
