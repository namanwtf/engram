package io.github.namanwtf.engram

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.SearchFilter
import io.github.namanwtf.engram.vault.SqlCipherDb
import io.github.namanwtf.engram.vault.Vault
import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The parts that cannot be tested on a plain JVM: SQLCipher, FTS5 under it, the Android Keystore and the sealed inbox on a real device. */
@RunWith(AndroidJUnit4::class)
class VaultInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dir: File

    @Before fun setUp() {
        dir = File(ctx.cacheDir, "sqlcipher-test").apply { deleteRecursively(); mkdirs() }
        Vault(ctx).destroy()
    }

    @After fun tearDown() { dir.deleteRecursively(); Vault(ctx).destroy() }

    private fun key(b: Int) = ByteArray(32) { b.toByte() }

    @Test fun databaseFileIsCiphertextAndNeedsTheKey() {
        val f = File(dir, "a.db")
        SqlCipherDb.open(f, key(1)).use { db ->
            db.execute("CREATE TABLE t(x TEXT)")
            db.execute("INSERT INTO t(x) VALUES('needle-in-a-haystack')")
        }
        val raw = f.readBytes()
        assertFalse("header must not be plain SQLite", String(raw.copyOf(15), Charsets.ISO_8859_1) == "SQLite format 3")
        assertFalse("text must not be visible", String(raw, Charsets.ISO_8859_1).contains("needle-in-a-haystack"))
        try {
            SqlCipherDb.open(f, key(2)).use { it.query("SELECT x FROM t", emptyList()) { r -> r.getString(0) } }
            fail("a wrong key must not open the database")
        } catch (_: Exception) { }
        SqlCipherDb.open(f, key(1)).use { db -> assertEquals(listOf("needle-in-a-haystack"), db.query("SELECT x FROM t", emptyList()) { it.getString(0) }) }
    }

    @Test fun schemaFullTextAndStoreWorkUnderSqlCipher() {
        val f = File(dir, "b.db")
        SqlCipherDb.open(f, key(3)).use { db ->
            Schema.migrate(db)
            db.execute("INSERT INTO items_fts(rowid, title, text, extra) VALUES(1, 'Dr. Mehta', 'क्लिनिक में मिलना है कल', '')")
            val hits = db.query("SELECT rowid FROM items_fts WHERE items_fts MATCH ?", listOf("क्लिनिक")) { it.getLong(0) }
            assertEquals(listOf(1L), hits)
        }
    }

    @Test fun aSecondVaultWaitsForTheFirstOnesCloseBeforeItTouchesTheFiles() {
        // the lock's close (the compaction check) reads the database on the first vault's thread; a second vault
        // deleting and making the files meanwhile would have its journal rolled back and deleted under it (disk I/O error, code 5898)
        repeat(3) {
            val a = Vault(ctx)
            a.create()
            a.session!!.store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "the gate code is 2290", createdAt = 1_000L))
            a.lock()
            val b = Vault(ctx)
            b.destroy()
            b.create()
            b.session!!.store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "a new memory", createdAt = 2_000L))
            assertEquals(VaultState.UNLOCKED, b.state.value)
            b.destroy()
        }
    }

    @Test fun aVaultLeftOpenNeverTouchesTheFilesOfANewerOne() {
        val a = Vault(ctx)
        a.create()
        a.session!!.store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "the gate code is 2290", createdAt = 1_000L))
        val stale = a.session!!.db // a's connection, as a's own thread would use it
        // a is left open, as a test that ends without locking leaves it; b deletes the files and makes new ones
        val b = Vault(ctx)
        b.destroy()
        b.create()
        // b's making of the files closed a first: no session, and its queued work finds nothing to do
        assertNull(a.session)
        assertEquals(VaultState.LOCKED, a.state.value)
        a.drainAsync()
        // the moment that broke b before, made deterministic: a read through a's old connection while b holds a write journal. With
        // a's connection still open on the deleted file, that read took b's journal for a hot journal of its own, rolled it back and
        // deleted it, and b's commit failed (disk I/O error, code 5898). Now the read is refused and b commits.
        val bStore = b.session!!.store
        val readByA = synchronized(bStore.lock) { // the store's lock first, then the database's, as the store takes them
            b.session!!.db.transaction {
                bStore.consents.set("probe", true) // b writes: its journal exists now
                runCatching { stale.query("SELECT count(*) FROM items") { it.getLong(0) } }
            }
        }
        assertTrue("a's old connection is closed: $readByA", readByA.isFailure)
        assertTrue(synchronized(bStore.lock) { bStore.consents.isEnabled("probe") })
        bStore.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "a new memory", createdAt = 2_000L))
        assertEquals(1L, synchronized(bStore.lock) { bStore.db.query("SELECT count(*) FROM items") { it.getLong(0) }.single() })
        b.destroy()
    }

    @Test fun vaultLifecycleWithInboxAndRecovery() {
        val v = Vault(ctx)
        assertEquals(VaultState.UNINITIALIZED, v.state.value)
        v.create()
        val phrase = v.backupWords()!! // kept sealed in the vault since D100
        assertEquals(17, phrase.trim().split(Regex("\\s+")).size)
        assertEquals(VaultState.UNLOCKED, v.state.value)

        v.lock()
        assertEquals(VaultState.LOCKED, v.state.value)
        assertEquals(null, v.session)
        // the backup words cannot be read while the memory is locked
        assertTrue(runCatching { v.backupWords() }.exceptionOrNull() is IllegalStateException)

        // capture while locked: sealed into the inbox, readable only after unlock
        v.enqueue(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "Call Asha about the invoice on Friday", createdAt = System.currentTimeMillis()))
        assertEquals(1, v.pendingInbox.value)
        val envelopes = File(ctx.filesDir, "inbox").listFiles { x -> x.name.endsWith(".env") }!!
        assertFalse(String(envelopes[0].readBytes(), Charsets.ISO_8859_1).contains("Asha"))

        v.unlock()
        v.drain() // unlock already starts a drain in the background; this one waits for the same work
        assertEquals(0, v.pendingInbox.value)
        val store = v.session!!.store
        val hit = store.search.search("invoice Asha", 5, 0, SearchFilter())
        assertTrue(hit.isNotEmpty())

        // a new device key: recover with the phrase, the memory is still there
        v.lock()
        assertFalse(v.recover("not a valid phrase at all"))
        assertTrue(v.recover(phrase))
        assertEquals(VaultState.UNLOCKED, v.state.value)
        assertNotNull(v.session!!.store.search.search("invoice", 5, 0, SearchFilter()).firstOrNull())

        // the database file is not readable text
        val raw = File(ctx.filesDir, "engram.db").readBytes()
        assertFalse(String(raw, Charsets.ISO_8859_1).contains("invoice"))

        v.destroy()
        assertEquals(VaultState.UNINITIALIZED, v.state.value)
        assertFalse(File(ctx.filesDir, "engram.db").exists())
    }

    @Test fun lockReturnsAtOnceAndUnlockWaitsForTheClose() {
        val v = Vault(ctx)
        v.create()
        v.session!!.store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "Renew the passport before March", createdAt = System.currentTimeMillis()))
        // lock and unlock again and again without waiting: the file is never open twice, never used after it was closed
        repeat(8) {
            v.lock()
            assertEquals(VaultState.LOCKED, v.state.value)
            assertNull(v.session)
            v.unlock()
            assertEquals(VaultState.UNLOCKED, v.state.value)
            assertNotNull(v.session)
        }
        assertEquals(1L, v.session!!.store.itemCount())
        // several lock calls from several threads at once leave it locked, and it opens again afterwards
        val threads = List(4) { Thread { repeat(5) { v.lock() } } }
        threads.forEach { it.start() }; threads.forEach { it.join() }
        assertEquals(VaultState.LOCKED, v.state.value)
        v.unlock()
        assertEquals(1L, v.session!!.store.itemCount())
        v.destroy()
    }

    @Test fun destroyGoesStraightToUninitialized() {
        val v = Vault(ctx)
        v.create()
        val seen = java.util.Collections.synchronizedList(ArrayList<VaultState>())
        kotlinx.coroutines.runBlocking {
            // an unconfined collector sees every value as it is set (no conflation)
            val job = launch(kotlinx.coroutines.Dispatchers.Unconfined) { v.state.collect { seen.add(it) } }
            v.destroy()
            job.cancel()
        }
        assertEquals(listOf(VaultState.UNLOCKED, VaultState.UNINITIALIZED), seen.toList())
    }

    @Test fun destroyPutsHideInScreenshotsBackToItsDefaultWithoutWritingIt() {
        val app = ctx.applicationContext as EngramApp
        val v = Vault(ctx)
        v.create()
        app.setHideInScreenshots(true)
        v.destroy()
        assertFalse("nothing written", ctx.getSharedPreferences("engram_prefs", android.content.Context.MODE_PRIVATE).contains("hide_in_screenshots"))
        assertEquals(AppPrefs.HIDE_DEFAULT, app.hideInScreenshots.value)
        assertFalse("screenshots of Engram are allowed again", app.hideInScreenshots.value)
        assertFalse(AppPrefs(ctx).hideInScreenshots)
    }

    /**
     * "Ask to unlock Engram" off (the default, D436) changes nothing on disk: the master key is still wrapped by the Keystore and by the
     * backup words, the words are sealed, the database is ciphertext, and locking still takes the keys out of memory.
     */
    @Test fun withAskToUnlockOffTheMemoryIsEncryptedAndStillLocks() {
        assertFalse(AppPrefs(ctx).askToUnlock)
        val v = Vault(ctx)
        v.create()
        v.lock()
        assertEquals(VaultState.LOCKED, v.state.value)
        assertNull("the keys left memory", v.session)
        val root = File(ctx.filesDir, "vault")
        for (name in listOf("mk.ks", "mk.rec", "words.sealed")) assertTrue(name, File(root, name).isFile)
        val raw = File(ctx.filesDir, "engram.db").readBytes()
        assertFalse("header must not be plain SQLite", String(raw.copyOf(15), Charsets.ISO_8859_1) == "SQLite format 3")
        v.unlock() // through the Keystore, as the lock screen does with no prompt
        assertEquals(VaultState.UNLOCKED, v.state.value)
    }

    @Test fun purgeInboxRemovesWaitingEnvelopesBySource() {
        val v = Vault(ctx)
        v.create()
        val pub = File(ctx.filesDir, "vault/inbox.pub").readBytes()
        val inbox = File(ctx.filesDir, "inbox")
        v.drain() // the drain that create() queued has run: nothing will pick up the files below
        fun put(name: String, source: CaptureSource) {
            // written straight to the directory so nothing drains it: the same file a locked capture would have left
            File(inbox, name).writeBytes(Envelope.seal(pub, NewCapture(source, ItemKind.NOTE, "waiting", createdAt = System.currentTimeMillis())))
        }
        put("a.env", CaptureSource.SCREENSHOT)
        put("b.env", CaptureSource.MANUAL)
        put("c.env", CaptureSource.SCREENSHOT)
        assertEquals(2, v.purgeInbox(CaptureSource.SCREENSHOT))
        assertEquals(listOf("b.env"), inbox.listFiles { f -> f.name.endsWith(".env") }!!.map { it.name })
        assertEquals(1, v.pendingInbox.value)
        // while locked there is no key: a source-wise purge refuses, a purge of everything works
        v.lock()
        try { v.purgeInbox(CaptureSource.MANUAL); fail("needs the unlocked vault") } catch (_: Exception) { }
        assertEquals(1, v.purgeInbox(null))
        assertEquals(0, v.pendingInbox.value)
        v.destroy()
    }
}
