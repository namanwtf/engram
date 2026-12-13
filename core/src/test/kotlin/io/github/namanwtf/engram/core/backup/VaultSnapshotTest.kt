package io.github.namanwtf.engram.core.backup

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.crypto.Aead
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.core.export.Phrase
import io.github.namanwtf.engram.core.export.Restorer
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.inbox.Filed
import io.github.namanwtf.engram.core.inbox.SealedInbox
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.BlobStore
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Snapshot format 1 (D131): the locked vault's own files, copied with no key, restored with the words alone. On the JVM the database
 * is plain SQLite (the phone's is SQLCipher, tested in the app's instrumented tests); the key files, the attachment files and the
 * envelopes are the real ones, made with the same code as on the phone.
 */
class VaultSnapshotTest {
    private val tmp: File = Files.createTempDirectory("engram-snapshot").toFile()
    private val files = File(tmp, "files").apply { mkdirs() }
    private val folderDir = File(tmp, "folder").apply { mkdirs() }
    private val staging = File(tmp, "staging")
    private val set = "0a1b2c3d"
    private val photo = Random(3).nextBytes(150_000)
    private val inboxAad = "engram/inbox-key/v1".toByteArray()

    private class Ledger : BackupLedger { override var writing: String? = null }

    /** The attachment files on disk, as on the phone (one file per blob under `blobs/`). */
    private class DirBlobs(private val dir: File) : BlobStore {
        init { dir.mkdirs() }
        override fun write(name: String, input: InputStream) { File(dir, name).outputStream().use { input.copyTo(it) } }
        override fun read(name: String): InputStream = File(dir, name).inputStream()
        override fun delete(name: String) { File(dir, name).delete() }
        override fun names(): List<String> = dir.list().orEmpty().toList()
    }

    /** A vault laid out as [io.github.namanwtf.engram.vault.Vault] lays it out, closed ("locked") once made. */
    private inner class FakeVault(val phrase: Phrase = Phrase()) {
        val master = VaultKeys.newMasterKey()
        val vaultDir = File(files, "vault").apply { mkdirs() }
        val inbox = File(files, "inbox").apply { mkdirs() }
        val pub: ByteArray
        var clock = 1_765_000_000_000L
        private var db: JdbcSqlDb? = null
        var store: MemoryStore? = null

        init {
            File(vaultDir, "mk.rec").writeBytes(VaultKeys.wrapForRecovery(master, phrase.entropy.copyOf()))
            File(vaultDir, "mk.ks").writeBytes(Random.nextBytes(60)) // the Keystore wrap: never copied
            val pair = SealedBox.generateKeyPair()
            pub = pair.public.encoded
            File(vaultDir, "inbox.pub").writeBytes(pub)
            File(vaultDir, "inbox.key").writeBytes(Aead.seal(VaultKeys(master.copyOf()).inbox, pair.private.encoded, inboxAad))
            File(vaultDir, "words.sealed").writeBytes(Random.nextBytes(80))
            File(vaultDir, "vault.ok").writeText("1")
            unlock()
        }

        fun unlock(): MemoryStore {
            val d = JdbcSqlDb.migrated(File(files, "engram.db"))
            db = d
            return MemoryStore(d, VaultKeys(master.copyOf()), DirBlobs(File(files, "blobs")), now = { clock }).also { it.open(); store = it }
        }

        fun lock() { store?.close(); db?.close(); store = null; db = null }

        fun note(text: String, attachments: List<NewAttachment> = emptyList(), kind: ItemKind = ItemKind.NOTE): String =
            (store!!.capture(NewCapture(CaptureSource.MANUAL, kind, text, "", clock, attachments = attachments)) as CaptureResult.Stored).itemId

        fun enqueue(text: String, name: String) {
            File(inbox, name).outputStream().use { Envelope.sealTo(pub, NewCapture(CaptureSource.SHARE, ItemKind.NOTE, text, "", clock), it) }
        }
    }

    @AfterTest fun clean() { tmp.deleteRecursively() }

    private fun snapshotBytes(v: FakeVault, stillLocked: () -> Boolean = { true }): Pair<ByteArray, SnapshotSummary> {
        val out = ByteArrayOutputStream()
        val s = VaultSnapshot(files).write(out, Schema.VERSION, set, v.clock, stillLocked)
        return out.toByteArray() to s
    }

    private fun restore(bytes: ByteArray, p: Phrase, maxSchema: Int = Schema.VERSION): RestoredSnapshot =
        VaultSnapshot.restore(ByteArrayInputStream(bytes), Recovery.fromPhrase(p.words)!!, staging, maxSchema) // the typed words, nothing else

    private fun reason(block: () -> Unit): ExportException.Reason = assertFailsWith<ExportException> { block() }.reason

    private fun locked(): FakeVault = FakeVault().apply {
        note("Asha Sharma lives in Mumbai")
        note("कल सुबह दस बजे डॉक्टर से मिलना है")
        note("", attachments = listOf(NewAttachment("image", "image/jpeg", photo)), kind = ItemKind.PHOTO)
        lock()
        enqueue("kal Ravi ko call karna hai yaar", "01KBX00000000000000000000A.env")
    }

    @Test fun aSnapshotRestoresWithTheWordsAlone() {
        val v = locked()
        val (bytes, summary) = snapshotBytes(v)
        VaultSnapshot.verify(ByteArrayInputStream(bytes), summary)
        assertEquals(summary.bytes, bytes.size.toLong())

        // a new phone: nothing but the snapshot and the 17 words
        val r = restore(bytes, v.phrase)
        assertContentEquals(v.master, r.master)
        assertEquals(Schema.VERSION, r.header.schema)
        assertEquals(set, r.header.setId)
        assertEquals(listOf("vault/mk.rec", "vault/inbox.pub", "vault/inbox.key", "engram.db"), r.paths.take(4))
        // the database opens with the master key the words gave (on the phone: SQLCipher under its key), the files decrypt
        val db = JdbcSqlDb(File(staging, "engram.db")).also { Schema.migrate(it) }
        val store = MemoryStore(db, VaultKeys(r.master.copyOf()), DirBlobs(File(staging, "blobs"))).also { it.open() }
        val texts = store.db.query("SELECT text FROM items") { it.getString(0) }
        assertTrue("Asha Sharma lives in Mumbai" in texts)
        assertTrue("कल सुबह दस बजे डॉक्टर से मिलना है" in texts)
        val att = store.db.query("SELECT id FROM attachments") { it.getString(0) }.single()
        assertContentEquals(photo, ByteArrayOutputStream().also { store.openAttachment(att)!!.copyTo(it) }.toByteArray())
        // the inbox key the words reach opens envelopes sealed to the restored inbox.pub; the envelope that waited is not in it (D131)
        val priv = Aead.open(VaultKeys(r.master.copyOf()).inbox, File(staging, "vault/inbox.key").readBytes(), inboxAad)
        assertTrue(InboxKeyCheck.matches(File(staging, "vault/inbox.pub").readBytes(), priv))
        assertFalse(File(staging, "inbox").exists())
        assertTrue(r.paths.none { it.startsWith("inbox/") })
        db.close()
    }

    @Test fun onlyTheAllowlistIsCopied() {
        val v = locked()
        // what must never leave the phone in a snapshot, or is not whole
        File(files, "shared_prefs").mkdirs(); File(files, "shared_prefs/engram.xml").writeText("<map/>")
        File(files, "models").mkdirs(); File(files, "models/ocr.bin").writeBytes(ByteArray(10))
        File(files, "blobs/Abc123.tmp").writeBytes(ByteArray(10))
        File(files, "inbox/01KBX00000000000000000000A.env.try").writeText("1")
        File(files, "inbox/01KBX00000000000000000000B.env.failed").writeBytes(ByteArray(10))
        File(files, "inbox/01KBX00000000000000000000C.env.tmp").writeBytes(ByteArray(10))
        File(files, "engram.db-shm").writeBytes(ByteArray(0))
        File(files, "engram.db-journal").writeBytes(ByteArray(0)) // empty: a closed database in rollback mode may leave one
        v.enqueue("a notification", "01KBX00000000000000000000D.n.env")
        val (_, summary) = snapshotBytes(v)
        val paths = summary.entries.map { it.path }
        val blob = File(files, "blobs").list()!!.single { !it.endsWith(".tmp") }
        assertEquals(listOf("vault/mk.rec", "vault/inbox.pub", "vault/inbox.key", "engram.db", "blobs/$blob"), paths)
        for (p in paths) assertTrue(SnapshotFormat.allowed(p), p)
        for (p in listOf("vault/mk.ks", "vault/words.sealed", "vault/vault.ok", "engram.db-journal", "engram.db-wal", "engram.db-shm",
            "blobs/x.tmp", "inbox/X.env.try", "inbox/X.env.failed", "inbox/X.env.tmp", "shared_prefs/engram_backup.xml", "../engram.db",
            "blobs/../vault/mk.ks", "/engram.db", "inbox/a/b.env", "models/x", "engram.db/", "inbox/01KBX00000000000000000000A.env",
            "inbox/X.n.env", "vault/rotate.ks", "vault/rotate.ok", "vault/rotate.rec")) assertFalse(SnapshotFormat.allowed(p), p)
    }

    @Test fun aSnapshotHoldsNoKeyAndNoText() {
        val v = locked()
        val (bytes, _) = snapshotBytes(v)
        val mkKs = File(files, "vault/mk.ks").readBytes()
        assertFalse(contains(bytes, mkKs), "the Keystore wrap is not in it")
        assertFalse(contains(bytes, File(files, "vault/words.sealed").readBytes()))
        assertFalse(contains(bytes, v.master), "no key in the clear")
        assertFalse(contains(bytes, "Ravi".toByteArray()), "the envelope is sealed")
        assertFalse(contains(bytes, photo.copyOf(64)), "the attachment file is encrypted")
    }

    @Test fun theWrongWordsOpenNothingAndStageNothing() {
        val v = locked()
        val (bytes, _) = snapshotBytes(v)
        assertEquals(ExportException.Reason.WRONG_PHRASE, reason { restore(bytes, Phrase()) })
        assertFalse(staging.exists())
    }

    @Test fun damageAnywhereIsFound() {
        val v = locked()
        val (bytes, summary) = snapshotBytes(v)
        val p = v.phrase
        for (at in listOf(bytes.size / 2, bytes.size - 40, bytes.size - 5, 200)) {
            val bad = bytes.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            val why = reason { VaultSnapshot.verify(ByteArrayInputStream(bad), summary) }
            assertEquals(ExportException.Reason.DAMAGED, why, "verify at $at")
            assertTrue(reason { restore(bad, p) } in setOf(ExportException.Reason.DAMAGED, ExportException.Reason.WRONG_PHRASE), "restore at $at")
            assertFalse(staging.exists())
        }
        for (cut in listOf(10, bytes.size / 3, bytes.size - 1)) {
            assertTrue(reason { restore(bytes.copyOf(cut), p) } in setOf(ExportException.Reason.DAMAGED, ExportException.Reason.NOT_AN_EXPORT), "cut at $cut")
            assertFalse(staging.exists())
        }
        assertEquals(ExportException.Reason.DAMAGED, reason { restore(bytes + byteArrayOf(0), p) })
        assertEquals(ExportException.Reason.DAMAGED, reason { VaultSnapshot.verify(ByteArrayInputStream(bytes + byteArrayOf(0)), summary) })
        assertEquals(ExportException.Reason.NOT_AN_EXPORT, reason { restore("ENGX....".toByteArray() + bytes, p) })
    }

    @Test fun aNewerSchemaIsRefused() {
        val v = locked()
        val (bytes, _) = snapshotBytes(v)
        assertEquals(ExportException.Reason.UNSUPPORTED_VERSION, reason { restore(bytes, v.phrase, maxSchema = Schema.VERSION - 1) })
        assertFalse(staging.exists())
    }

    /** A container made by hand with the right trailer: what a crafted file can try. */
    private fun craft(entries: List<Pair<String, ByteArray>>): ByteArray {
        val body = ByteArrayOutputStream()
        val d = DataOutputStream(body)
        d.write(SnapshotFormat.headerBytes(SnapshotFormat.Header(Schema.VERSION, 1L, set)))
        for ((p, b) in entries) { val n = p.toByteArray(); d.writeByte(1); d.writeShort(n.size); d.write(n); d.writeLong(b.size.toLong()); d.write(b) }
        d.writeByte(127); d.writeInt(entries.size)
        for ((_, b) in entries) d.write(MessageDigest.getInstance("SHA-256").digest(b))
        d.flush()
        val all = body.toByteArray()
        return all + MessageDigest.getInstance("SHA-256").digest(all)
    }

    @Test fun aCraftedContainerCannotPlaceAnythingElse() {
        val v = locked()
        val p = v.phrase
        val good = SnapshotFormat.REQUIRED.map { it to File(files, it).readBytes() }
        // the hand-made one with the same parts restores, so the refusals below are about what was changed
        restore(craft(good), p).master.fill(0)
        staging.deleteRecursively()
        val cases = mapOf(
            "a key file" to good + ("vault/mk.ks" to ByteArray(4)),
            "out of the folder" to good + ("../evil" to ByteArray(4)),
            "mk.rec not first" to listOf(good[1], good[0]) + good.drop(2),
            "twice" to good + good[3],
            "a required part missing" to good.take(3),
            "attachments out of order" to good + ("blobs/b" to ByteArray(4)) + ("blobs/a" to ByteArray(4)),
            "an envelope (anyone with inbox.pub can make one)" to good + ("inbox/A.env" to ByteArray(4)),
        )
        for ((what, entries) in cases) {
            assertEquals(ExportException.Reason.DAMAGED, reason { restore(craft(entries), p) }, what)
            assertFalse(staging.exists(), what)
        }
    }

    @Test fun aDatabaseNotClosedCleanlyIsNotCopied() {
        val v = locked()
        File(files, "engram.db-journal").writeBytes(ByteArray(512))
        assertEquals(SnapshotException.Reason.NOT_CLOSED, assertFailsWith<SnapshotException> { snapshotBytes(v) }.reason)
        File(files, "engram.db-journal").delete()
        File(files, "engram.db-wal").writeBytes(ByteArray(512))
        assertEquals(SnapshotException.Reason.NOT_CLOSED, assertFailsWith<SnapshotException> { snapshotBytes(v) }.reason)
    }

    @Test fun anUnlockDuringTheCopyDropsIt() {
        val v = locked()
        val folder = DirBackupFolder(folderDir)
        val ledger = Ledger()
        // a good snapshot first: an aborted run must leave it alone
        val first = AutoBackup(folder, ledger).snapshot(VaultSnapshot(files), Schema.VERSION, set, 3, v.clock, { true })
        for (after in listOf(1, 3, 6)) {
            var asked = 0
            val e = assertFailsWith<SnapshotException> {
                AutoBackup(folder, ledger).snapshot(VaultSnapshot(files), Schema.VERSION, set, 3, v.clock + 1000L * after, { ++asked < after })
            }
            assertEquals(SnapshotException.Reason.UNLOCKED, e.reason)
            assertEquals(listOf(first.name), folderDir.list()!!.toList(), "nothing of the stopped copy stays")
            assertNull(ledger.writing)
        }
    }

    @Test fun aKeyChangeThatIsNotFinishedIsNotCopied() {
        val v = locked()
        File(files, SnapshotFormat.ROTATION_MARKER).writeText("1")
        assertEquals(SnapshotException.Reason.NOT_CLOSED, assertFailsWith<SnapshotException> { snapshotBytes(v) }.reason)
        // being prepared (no marker yet): refused too, not copied half way
        File(files, SnapshotFormat.ROTATION_MARKER).delete()
        File(files, "vault/rotate.back").writeBytes(ByteArray(4))
        assertEquals(SnapshotException.Reason.NOT_CLOSED, assertFailsWith<SnapshotException> { snapshotBytes(v) }.reason)
        File(files, "vault/rotate.back").delete()
        snapshotBytes(v) // and copied once none is left
    }

    @Test fun aSwappedInboxKeyIsFound() {
        val v = locked()
        val priv = Aead.open(VaultKeys(v.master.copyOf()).inbox, File(files, "vault/inbox.key").readBytes(), inboxAad)
        assertTrue(InboxKeyCheck.matches(v.pub, priv))
        assertFalse(InboxKeyCheck.matches(SealedBox.generateKeyPair().public.encoded, priv), "an inbox.pub someone else holds the key of")
    }

    @Test fun forgottenTextIsNotInALaterSnapshot() {
        val v = FakeVault()
        val secret = "zebra-passport-7731"
        val id = v.note("my $secret is in the drawer")
        v.note("gardening on sunday")
        v.lock()
        val (before, _) = snapshotBytes(v)
        assertTrue(contains(before, secret.toByteArray()), "control: the plain test database holds the text before the forget")
        v.unlock()
        v.store!!.forgetter.forgetItem(id)
        v.lock()
        val (after, _) = snapshotBytes(v)
        assertFalse(contains(after, secret.toByteArray()), "forgotten text found in the snapshot")
        assertTrue(contains(after, "gardening".toByteArray()))
    }

    @Test fun rotationCountsExportsAndSnapshotsOfTheSetAlike() {
        val v = locked()
        val folder = DirBackupFolder(folderDir)
        val ledger = Ledger()
        // "Back up now" while open: an export
        v.unlock()
        val exp = AutoBackup(folder, ledger).export(v.store!!, v.phrase.root, set, 2)
        v.lock()
        // the nights after: snapshots
        v.clock += 86_400_000L
        val s1 = AutoBackup(folder, ledger).snapshot(VaultSnapshot(files), Schema.VERSION, set, 2, v.clock, { true })
        assertEquals(setOf(exp.name, s1.name), folderDir.list()!!.toSet())
        assertEquals(BackupResult.Kind.SNAPSHOT, s1.kind)
        v.clock += 86_400_000L
        val s2 = AutoBackup(folder, ledger).snapshot(VaultSnapshot(files), Schema.VERSION, set, 2, v.clock, { true })
        assertEquals(setOf(s1.name, s2.name), folderDir.list()!!.toSet(), "the oldest, an export, went")
        assertEquals(listOf(exp.name), s2.deleted)
        // the restore tells them apart by their first bytes
        assertTrue(SnapshotFormat.isSnapshot(File(folderDir, s2.name).readBytes().copyOf(4)))
        assertFalse(SnapshotFormat.isSnapshot("ENGX".toByteArray()))
        // and "delete old backups now" reaches both kinds
        assertEquals(2, AutoBackup.deleteNamed(folder, set, AutoBackup.bases(folder, set)))
    }

    @Test fun aSnapshotWithANoRenameFolderIsCopiedAndCheckedAgain() {
        val v = locked()
        val ledger = Ledger()
        val r = AutoBackup(DirBackupFolder(folderDir, canRename = false), ledger).snapshot(VaultSnapshot(files), Schema.VERSION, set, 3, v.clock, { true })
        assertEquals(listOf(r.name), folderDir.list()!!.toList())
        assertNull(ledger.writing)
        restore(File(folderDir, r.name).readBytes(), v.phrase).master.fill(0)
    }

    @Test fun aReadBackThatDiffersFailsAndKeepsNothing() {
        val v = locked()
        val ledger = Ledger()
        val flipping = object : BackupFolder by DirBackupFolder(folderDir) {
            override fun openRead(name: String): InputStream {
                val b = File(folderDir, name).readBytes(); b[b.size / 2] = (b[b.size / 2].toInt() xor 1).toByte()
                return ByteArrayInputStream(b)
            }
        }
        assertFailsWith<AutoBackup.ReadBackFailed> { AutoBackup(flipping, ledger).snapshot(VaultSnapshot(files), Schema.VERSION, set, 3, v.clock, { true }) }
        assertTrue(folderDir.list()!!.isEmpty())
        assertNull(ledger.writing)
    }

    @Test fun aRestoredSnapshotSwitchesEverySourceOffAndUnapprovesEveryApp() {
        val f = StoreFixture()
        f.store.consents.set("share", true, "")
        f.store.consents.set("notification:com.whatsapp", true, "")
        f.store.consents.set("calendar:3", true, "", "acct@example")
        f.db.execute("INSERT INTO link_consents(package, cert_sha256, data_class, granted_at, revoked_at) VALUES('com.other', 'ab', 'notes', 1, NULL)")
        f.db.execute("INSERT INTO pending_confirmations(id, kind, payload, caller, created_at) VALUES('p1', 'add', '{}', 'com.other', 1)")
        SnapshotSettle.settle(f.store, SnapshotFormat.Header(Schema.VERSION, 1L, set))
        for (k in listOf("share", "notification:com.whatsapp", "calendar:3") + Restorer.SOURCES_OFF) assertFalse(f.store.consents.isEnabled(k), k)
        assertEquals("acct@example", f.store.consents.identityOf("calendar:3"), "the identity stays, so the same calendar matches when switched on again")
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM link_consents WHERE revoked_at IS NULL"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM pending_confirmations"))
        assertTrue(f.store.audit.list().any { it.action == "restore" })
    }

    private fun contains(hay: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }
}
