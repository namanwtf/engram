package io.github.namanwtf.engram

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.SearchFilter
import io.github.namanwtf.engram.vault.SqlCipherDb
import io.github.namanwtf.engram.vault.Vault
import io.github.namanwtf.engram.vault.VaultState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    @Test fun vaultLifecycleWithInboxAndRecovery() {
        val v = Vault(ctx)
        assertEquals(VaultState.UNINITIALIZED, v.state.value)
        val phrase = v.create()
        assertEquals(17, phrase.trim().split(Regex("\\s+")).size)
        assertEquals(VaultState.UNLOCKED, v.state.value)

        v.lock()
        assertEquals(VaultState.LOCKED, v.state.value)
        assertEquals(null, v.session)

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
}
