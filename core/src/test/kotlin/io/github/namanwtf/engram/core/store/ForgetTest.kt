package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Forget must leave nothing of the item anywhere: tables, indexes, files, the in-memory vector index, and the database file itself. */
class ForgetTest {
    private val secret = "zebracrossing-9137-quokka"
    private val tables = listOf("events", "items", "attachments", "extractions", "links", "commitments", "embeddings", "jobs", "cards", "pending_confirmations")

    private val stub = StubExtractor { text, ctx ->
        buildList {
            if ("Quentin" in text) add(Extraction(ExtractionKind.PERSON, "Quentin", text.indexOf("Quentin"), text.indexOf("Quentin") + 7, 0.9f, "stub"))
            if ("?" in text) add(Extraction(ExtractionKind.QUESTION, text.substringBefore("?").takeLast(40) + "?", 0, text.length, 0.9f, "stub", attrs = mapOf(QuestionAttrs.ASKED_OF to "me")))
        }
    }

    private fun dbFileBytes(f: File): ByteArray = f.readBytes() + (File(f.path + "-journal").takeIf { it.exists() }?.readBytes() ?: ByteArray(0)) + (File(f.path + "-wal").takeIf { it.exists() }?.readBytes() ?: ByteArray(0))

    @Test fun everyForgetTellsTheAppWhichItemsWent() {
        // the app drops what it keeps outside the memory about them (a reminder, D104), whoever asked for the forget
        val f = StoreFixture(extractor = stub)
        val told = ArrayList<List<String>>()
        f.store.forgetter.onForgotten = { told.add(it) }
        val a = f.note("first note")
        val b = f.note("second note")
        f.store.forgetter.forgetItem(a)
        assertEquals(listOf(listOf(a)), told)
        f.store.forgetter.forgetItems(listOf(b), "link", actor = "link:app")
        assertEquals(listOf(b), told.last(), "a forget asked for by a linked app")
        val c = f.note("third note")
        f.store.forgetter.forgetAll()
        assertEquals(listOf(c), told.last(), "forget everything")
        f.store.forgetter.onForgotten = { error("a broken listener does not undo the forget") }
        val d = f.note("fourth note")
        f.store.forgetter.forgetItem(d)
        assertNull(f.store.getItem(d))
    }

    @Test fun forgetItemLeavesNoTraceInTablesIndexesFilesOrDbFile() {
        val file = Files.createTempFile("engram-test", ".db").toFile()
        try {
            val f = StoreFixture(file, stub)
            val keep = f.note("keep this note about gardening and Quentin")
            val target = f.note("$secret Quentin asked: can you send the deck?", title = "TopSecretTitle-5521", direction = Direction.INCOMING, sender = "Quentin",
                kind = ItemKind.MESSAGE, attachments = listOf(NewAttachment("image", "image/png", ByteArray(5000) { 7 })))
            f.store.cards.refresh()
            // sanity: the text really is in the file and everywhere before the forget, so the test proves something
            assertTrue(String(dbFileBytes(file), Charsets.ISO_8859_1).contains(secret))
            assertEquals(1, f.store.search.search(secret).size)
            assertEquals(1, f.blobs.blobs.size)
            assertTrue(f.store.cards.list().isNotEmpty())

            val report = f.store.forgetter.forgetItem(target)
            assertEquals(1, report.items); assertEquals(1, report.files)

            assertNull(f.store.getItem(target))
            for (t in tables) assertEquals(0, f.db.count("SELECT COUNT(*) FROM $t WHERE ${if (t == "events") "item_id" else if (t == "pending_confirmations") "payload" else if (t == "embeddings" || t == "jobs" || t == "cards" || t == "attachments" || t == "extractions" || t == "commitments") "item_id" else "id"} = ?", listOf(target)), t)
            assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("\"$secret\"")))
            assertTrue(f.store.search.search(secret).isEmpty())
            assertTrue(f.store.search.search("TopSecretTitle").isEmpty())
            assertTrue(f.blobs.blobs.isEmpty(), "attachment file must be deleted")
            assertTrue(!f.store.vectors.contains(target))
            assertTrue(f.store.cards.list().isEmpty(), "its card must be gone")
            assertNotNull(f.store.getItem(keep), "other items stay")
            assertEquals(1, f.store.search.search("gardening").size)
            // the database file itself no longer contains the text (secure_delete + FTS optimize + VACUUM)
            val raw = String(dbFileBytes(file), Charsets.ISO_8859_1)
            assertTrue(!raw.contains(secret), "forgotten text found in the database file")
            assertTrue(!raw.contains("TopSecretTitle-5521"), "forgotten title found in the database file")
            // the audit log says that something was forgotten, not what
            val a = f.store.audit.list().first { it.action == "forget" }
            assertTrue(!a.detail.contains("zebra"))
            // Quentin only existed because of the forgotten item... and the kept note: still there
            assertTrue(f.store.graph.entities().any { it.name == "Quentin" })
        } finally { file.delete() }
    }

    @Test fun forgettingTheLastMentionRemovesTheAutoEntity() {
        val f = StoreFixture(extractor = stub)
        val id = f.note("Quentin is coming")
        assertTrue(f.store.graph.entities().any { it.name == "Quentin" })
        f.store.forgetter.forgetItem(id)
        assertTrue(f.store.graph.entities().isEmpty())
    }

    @Test fun forgetEntityWithItems() {
        val f = StoreFixture(extractor = stub)
        val a = f.note("Quentin one"); val b = f.note("Quentin two"); val c = f.note("unrelated")
        val q = f.store.graph.entities().single { it.name == "Quentin" }
        f.store.forgetter.forgetEntity(q.id, withItems = true)
        assertNull(f.store.getItem(a)); assertNull(f.store.getItem(b)); assertNotNull(f.store.getItem(c))
        assertTrue(f.store.graph.entities().isEmpty())
    }

    @Test fun forgetEntityKeepsItemsButDropsTheLinks() {
        val f = StoreFixture(extractor = stub)
        val a = f.note("Quentin one")
        val q = f.store.graph.entities().single()
        f.store.forgetter.forgetEntity(q.id)
        assertNotNull(f.store.getItem(a))
        assertTrue(f.store.graph.peopleOf(a).isEmpty())
    }

    @Test fun forgetSourceAndAll() {
        val f = StoreFixture()
        f.store.consents.set("screenshot", true)
        f.note("shot one", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT)
        f.note("shot two", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT)
        val keep = f.note("typed")
        assertEquals(2, f.store.forgetter.forgetSource(CaptureSource.SCREENSHOT).items)
        assertEquals(1, f.store.itemCount().toInt())
        f.note("another", attachments = listOf(NewAttachment("image", "image/png", ByteArray(10))))
        f.store.forgetter.forgetAll()
        assertEquals(0, f.store.itemCount().toInt())
        assertTrue(f.blobs.blobs.isEmpty())
        assertEquals(0, f.store.vectors.size)
        assertNull(f.store.getItem(keep))
        for (t in tables + listOf("entities", "entity_aliases")) assertEquals(0, f.db.count("SELECT COUNT(*) FROM $t"), t)
    }
}
