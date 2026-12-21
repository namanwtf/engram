package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaTen
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.search.HashingEmbedder
import java.nio.file.Files
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Schema 10 (D350, D351): Atom's digests of captures, and who wrote each commitment. */
class DigestsTableTest {
    private fun digest(itemId: String, hash: String = Digests.inputHash(listOf("t", "x")), v: Int = 1) =
        StoredDigest(itemId, "Dinner with Riya", "Riya asked if Friday dinner is still on.", Digests.ENGINE_ATOM, "atom-small-1", hash, v, 1L)

    private fun origins(db: io.github.namanwtf.engram.core.db.SqlDb, itemId: String): Map<String, String> =
        db.query("SELECT what, origin FROM commitments WHERE item_id = ? ORDER BY what", listOf(itemId)) { it.getString(0) to it.getString(1) }.toMap()

    @Test fun aPopulatedVersionNineDatabaseGetsDigestsAndOrigins() {
        val file = Files.createTempFile("engram-v9", ".db").toFile()
        try {
            val keys = VaultKeys(VaultKeys.newMasterKey())
            val blobs = MemoryBlobStore()
            val zone = ZoneId.of("Asia/Kolkata")
            val t = 1_765_440_000_000L // 11 Dec 2025
            val old = JdbcSqlDb.migrated(file)
            val oldStore = MemoryStore(old, keys, blobs, HashingEmbedder(), RuleExtractor, { t }, zone).also { it.open() }
            val bill = (oldStore.capture(io.github.namanwtf.engram.core.model.NewCapture(io.github.namanwtf.engram.core.model.CaptureSource.MANUAL,
                io.github.namanwtf.engram.core.model.ItemKind.NOTE, "Pay Rs 500 by 20 Dec.", "", createdAt = t)) as CaptureResult.Stored).itemId
            assertNotNull(Todos.add(oldStore, bill, "Call the plumber"))
            // the rules' to-do as the store wrote it before D418 (no rule writes one now), tied to the bill's date
            val date = old.queryOne("SELECT id FROM extractions WHERE item_id = ? AND kind = 'date'", listOf(bill)) { it.getString(0) }
            old.execute(
                "INSERT INTO commitments(id, item_id, extraction_id, direction, entity_id, what, due_at, confidence, created_at) VALUES('rule-todo', ?, ?, 'mine', NULL, 'Pay ₹500', NULL, 0.7, ?)",
                listOf(bill, date, t),
            )
            old.dropSchemaTen()
            old.execute("PRAGMA user_version = 9")
            assertTrue(runCatching { old.count("SELECT COUNT(*) FROM digests") }.isFailure, "really schema 9")
            assertEquals(2L, old.count("SELECT COUNT(*) FROM commitments WHERE item_id = ?", listOf(bill)), "a rules' to-do and a hand-written one")
            old.close()

            val db = JdbcSqlDb(file)
            assertNull(Schema.migrate(db))
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) }, "on through the newest schema (11, D419; 12, D424)")
            assertEquals(0L, db.count("SELECT COUNT(*) FROM digests"))
            // the hand-written to-do is the person's; the rules' stays the rules'
            assertEquals(mapOf("Call the plumber" to "person", "Pay ₹500" to "rules"), origins(db, bill))
            val store = MemoryStore(db, keys, blobs, HashingEmbedder(), RuleExtractor, { t + 1000 }, zone).also { it.open() }
            val todos = store.graph.commitments(openOnly = false, itemId = bill)
            assertEquals(CommitmentOrigin.PERSON, todos.single { it.userState == UserState.KEPT }.origin)
            // a person's edit makes it theirs; the text read again leaves it so
            val rule = todos.single { it.userState == UserState.AUTO }
            assertEquals(CommitmentOrigin.RULES, rule.origin)
            assertTrue(Todos.edit(store, rule.id, "Pay the electricity bill"))
            store.analyze(bill)
            assertEquals(mapOf("Call the plumber" to "person", "Pay the electricity bill" to "person"), origins(db, bill))
            assertTrue(store.digests.put(digest(bill)))
            Schema.migrate(db) // again: nothing to do
            assertEquals(1L, db.count("SELECT COUNT(*) FROM digests"))
            db.close()
        } finally { file.delete() }
    }

    /** The same from a database built by the first nine migrations themselves, with rows written as schema 9 wrote them. */
    @Test fun aDatabaseBuiltByNineMigrationsGetsSchemaTen() {
        val db = JdbcSqlDb()
        Schema.MIGRATIONS.take(9).forEachIndexed { v, script -> db.transaction { db.executeScript(script); db.execute("PRAGMA user_version = ${v + 1}") } }
        for ((id, state) in listOf("c1" to "kept", "c2" to "auto", "c3" to "corrected", "c4" to "rejected")) {
            db.execute("INSERT INTO commitments(id, item_id, direction, what, confidence, created_at, user_state) VALUES(?, 'A1', 'mine', ?, 1.0, 1, ?)", listOf(id, "to-do $id", state))
        }
        assertNull(Schema.migrate(db))
        assertEquals(listOf("person", "rules", "rules", "rules"), db.query("SELECT origin FROM commitments ORDER BY id") { it.getString(0) })
        // the two columns cannot disagree: a hand-written to-do is always the person's, and an origin is one of three
        assertTrue(runCatching { db.execute("UPDATE commitments SET origin = 'rules' WHERE id = 'c1'") }.isFailure)
        assertTrue(runCatching { db.execute("UPDATE commitments SET user_state = 'kept' WHERE id = 'c2'") }.isFailure)
        assertTrue(runCatching { db.execute("UPDATE commitments SET origin = 'robot' WHERE id = 'c2'") }.isFailure)
        assertTrue(runCatching {
            db.execute("INSERT INTO commitments(id, item_id, direction, what, confidence, created_at, user_state) VALUES('c5', 'A1', 'mine', 'x', 1.0, 1, 'kept')")
        }.isFailure, "a hand-written to-do written without its origin")
        db.execute("UPDATE commitments SET origin = 'atom' WHERE id = 'c2'")
        db.execute("UPDATE commitments SET user_state = 'kept', origin = 'person' WHERE id = 'c3'")
        assertEquals(listOf("person", "atom", "person", "rules"), db.query("SELECT origin FROM commitments ORDER BY id") { it.getString(0) })
        db.close()
    }

    @Test fun aDigestIsReadWrittenAndReplaced() {
        val f = StoreFixture()
        val id = f.note("Riya: is Friday dinner still on?")
        assertNull(f.store.digests.get(id))
        val h = Digests.inputHash(listOf("", "Riya: is Friday dinner still on?", "", ""))
        assertTrue(f.store.digests.put(digest(id, h)))
        assertEquals(digest(id, h), f.store.digests.get(id))
        assertTrue(f.store.digests.isCurrent(id, h, 1))
        assertFalse(f.store.digests.isCurrent(id, h, 2), "a new template makes it again")
        assertFalse(f.store.digests.isCurrent(id, Digests.inputHash(listOf("", "Riya: is Saturday dinner still on?", "", "")), 1), "new text makes it again")
        assertTrue(f.store.digests.put(digest(id, h, v = 2).copy(summary = "Dinner on Friday?")))
        assertEquals("Dinner on Friday?", f.store.digests.get(id)!!.summary)
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM digests"))
        // only Atom's, only of a capture that is there, never an empty one, never a hash that is not one
        assertFalse(f.store.digests.put(digest(id).copy(engine = "rules")))
        assertFalse(f.store.digests.put(digest("nope")))
        assertFalse(f.store.digests.put(digest(id).copy(title = " ", summary = "")))
        assertFalse(f.store.digests.put(digest(id).copy(inputHash = "abc")))
        assertTrue(f.store.digests.put(digest(id).copy(summary = "x".repeat(5000))))
        assertEquals(Digests.MAX_SUMMARY_CHARS, f.store.digests.get(id)!!.summary.length)
        // moving words between the parts changes the hash
        assertFalse(Digests.inputHash(listOf("ab", "c")) == Digests.inputHash(listOf("a", "bc")))
        assertTrue(f.store.digests.delete(id))
        assertNull(f.store.digests.get(id))
    }

    @Test fun forgettingACaptureAPersonOrEverythingForgetsItsDigest() {
        val f = StoreFixture()
        val a = f.note("Lunch with Asha Sharma on Friday")
        val b = f.note("Visa papers")
        val c = f.note("Groceries")
        for (id in listOf(a, b, c)) assertTrue(f.store.digests.put(digest(id)))
        f.store.forgetter.forgetItem(b)
        assertNull(f.store.digests.get(b))
        assertEquals(2L, f.db.count("SELECT COUNT(*) FROM digests"))
        // a person forgotten without their captures: what Atom wrote of those captures may name them, so it goes
        val asha = f.store.graph.entities(EntityType.PERSON).single { it.name == "Asha Sharma" }
        f.store.forgetter.forgetEntity(asha.id)
        assertNull(f.store.digests.get(a))
        assertNotNull(f.store.digests.get(c))
        f.store.forgetter.forgetAll()
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM digests"))
    }
}
