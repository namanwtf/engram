package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.StoreFixture
import io.github.namanwtf.engram.core.store.Todos
import java.io.ByteArrayInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExportRoundTripTest {
    private val photo = Random(1).nextBytes(300_000) // five chunks of the body, and more than one of the file
    private val voice = Random(2).nextBytes(17)

    /** A memory with something of everything: notes in three languages, messages, files, people, corrections, card decisions, consents. */
    private class Populated(val f: StoreFixture, val ids: Map<String, String>)

    private fun populated(): Populated {
        val f = fixture()
        val ids = HashMap<String, String>()
        f.store.consents.set(CaptureSource.SCREENSHOT.wire, true)
        f.store.consents.set("notification:com.example.chat", true)
        f.store.consents.set(CaptureSource.SHARE.wire, false)
        ids["en"] = f.note("Asha Sharma lives in Mumbai", title = "Asha")
        ids["hi"] = f.note("कल सुबह दस बजे डॉक्टर से मिलना है")
        ids["hinglish"] = f.note("kal Ravi ko call karna hai yaar")
        f.clock -= 3 * 86_400_000L
        ids["q"] = f.note("Can you send the deck?", direction = Direction.INCOMING, sender = "Ravi", kind = ItemKind.MESSAGE, thread = "t1")
        ids["promise"] = f.note("I will send the deck to Asha Sharma", direction = Direction.OUTGOING, kind = ItemKind.MESSAGE)
        f.clock += 3 * 86_400_000L
        ids["flight"] = f.note("Flight confirmed")
        ids["photo"] = f.note("", kind = ItemKind.PHOTO, attachments = listOf(NewAttachment("image", "image/jpeg", photo), NewAttachment("audio", "audio/ogg", voice)))
        // corrections: rename a person, reject a place, confirm a fact, mark a promise done, dismiss and act on cards
        val asha = f.store.graph.entities(EntityType.PERSON).first { it.name == "Asha Sharma" }
        f.store.graph.renameEntity(asha.id, "Asha S. Sharma")
        val place = f.store.graph.extractionsOf(ids["en"]!!).first { it.kind == "place" }
        f.store.graph.setExtractionState(place.id, UserState.REJECTED)
        f.store.analyze(ids["en"]!!)
        val ravi = f.store.graph.extractionsOf(ids["hinglish"]!!).first { it.kind == "person" }
        f.store.graph.setExtractionState(ravi.id, UserState.CONFIRMED)
        // the person's own summary is a correction and comes back; the rules' title and summary are made again, the same
        f.store.updateItem(ids["hi"]!!, summary = "डॉक्टर, कल दस बजे")
        val cards = f.store.cards.list()
        f.store.cards.act(cards.first { it.kind == CardKind.REPLY_OWED }.id, "dismiss")
        f.store.cards.act(cards.first { it.kind == CardKind.FOLLOW_UP }.id, "done")
        f.store.cards.act(cards.first { it.kind == CardKind.TRAVEL }.id, "dismiss")
        return Populated(f, ids)
    }

    @Test fun aPopulatedMemoryComesBackWholeWithFilesAndCorrections() {
        val a = populated(); val p = Phrase()
        val file = exportOf(a.f, p)
        val b = fixture()
        val summary = Restorer(b.store).restore(ByteArrayInputStream(file), p.words)
        assertEquals(a.f.store.itemCount(), summary.items)
        assertEquals(2, summary.files)

        // the event log and every item, field by field
        val cols = "id, kind, source, created_at, updated_at, title, text, due_at, sensitivity, direction, sender, app, thread, event_id, state, summary, auto_title, auto_summary"
        fun items(f: StoreFixture) = f.db.query("SELECT $cols FROM items ORDER BY id") { r -> (0 until 18).map { if (r.isNull(it)) null else r.getString(it) } }
        assertEquals(items(a.f), items(b))
        assertEquals("डॉक्टर, कल दस बजे", b.store.getItem(a.ids["hi"]!!)!!.summary)
        fun events(f: StoreFixture) = f.db.query("SELECT seq, id, ts, source, kind, sensitivity, consent, app, item_id FROM events ORDER BY seq") { r -> (0 until 9).map { if (r.isNull(it)) null else r.getString(it) } }
        assertEquals(events(a.f), events(b))

        // files: same bytes, new keys, new names
        val att = b.store.getItem(a.ids["photo"]!!)!!.attachments
        assertEquals(listOf("image", "audio"), att.map { it.kind })
        assertContentEquals(photo, b.store.readAttachment(att[0].id))
        assertContentEquals(voice, java.io.ByteArrayOutputStream().also { b.store.openAttachment(att[1].id)!!.copyTo(it) }.toByteArray())
        assertTrue(b.blobs.blobs.keys.intersect(a.f.blobs.blobs.keys).isEmpty())
        assertEquals(2, b.db.count("SELECT COUNT(*) FROM jobs WHERE state = 'pending' AND kind != 'digest'")) // OCR and transcription wait again
        // Atom's digests are not in the file (D350): every capture with words waits for one again
        assertTrue(b.db.count("SELECT COUNT(*) FROM jobs WHERE state = 'pending' AND kind = 'digest'") > 0)

        // corrections survive the re-analysis: the new name, the rejected place, the confirmed fact
        val people = b.store.graph.entities(EntityType.PERSON).map { it.name }
        assertTrue("Asha S. Sharma" in people && "Asha Sharma" !in people, people.toString())
        assertNotNull(b.store.graph.entities(EntityType.PERSON).first { it.name == "Asha S. Sharma" }.aliases.firstOrNull { it == "asha sharma" })
        val en = b.store.graph.extractionsOf(a.ids["en"]!!)
        assertEquals(listOf(UserState.REJECTED), en.filter { it.kind == "place" }.map { it.userState })
        assertTrue(b.store.graph.extractionsOf(a.ids["hinglish"]!!).any { it.kind == "person" && it.userState == UserState.CONFIRMED })

        // derived data is rebuilt, not copied: full text, vectors, cards
        assertEquals(listOf(a.ids["hinglish"]), b.store.search.search("ravi call").map { it.item.id }.take(1))
        assertTrue(b.store.search.search("डॉक्टर").any { it.item.id == a.ids["hi"] })
        assertEquals(b.store.itemCount().toInt(), b.store.vectors.size)
        assertEquals(b.store.itemCount(), b.db.count("SELECT COUNT(*) FROM items_fts"))
        // what the person did with each card holds: dismissed stays dismissed, done stays done
        assertTrue(b.store.cards.list().isEmpty(), b.store.cards.list().toString())
        // (the follow-up is not even made again: its promise is done)
        assertEquals(listOf("dismissed", "dismissed"), b.db.query("SELECT state FROM cards ORDER BY kind") { it.getString(0) })
        assertEquals(listOf("done"), b.db.query("SELECT state FROM commitments") { it.getString(0) })

        // both sides are in the audit log
        assertTrue(a.f.store.audit.list().any { it.action == "export" && it.n == a.f.store.itemCount().toInt() })
        assertTrue(b.store.audit.list().any { it.action == "restore" })
    }

    @Test fun aConfirmedPromiseKeepsItsFollowUpAfterARestore() {
        val a = fixture(); val p = Phrase()
        a.clock -= 3 * 86_400_000L
        val id = a.note("I will send the deck to Asha Sharma", direction = Direction.OUTGOING, kind = ItemKind.MESSAGE)
        a.clock += 3 * 86_400_000L
        val c = a.store.graph.commitments(itemId = id).single()
        a.db.execute("UPDATE commitments SET user_state = 'confirmed' WHERE id = ?", listOf(c.id))
        assertTrue(a.store.cards.list().any { it.kind == CardKind.FOLLOW_UP }, a.store.cards.list().toString())
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(exportOf(a, p)), p.words)
        // the facts were made again with new ids: the confirmed promise is tied to the promise found again, so it is still one
        val back = b.store.graph.commitments(itemId = id).single()
        assertEquals(c.id to UserState.CONFIRMED, back.id to back.userState)
        assertEquals("promise", b.db.queryOne("SELECT x.kind FROM commitments c JOIN extractions x ON x.id = c.extraction_id WHERE c.id = ?", listOf(c.id)) { it.getString(0) })
        assertTrue(b.store.cards.list().any { it.kind == CardKind.FOLLOW_UP }, b.store.cards.list().toString())
    }

    @Test fun aPromiseInThePersonsOwnWordsIsNotMadeTwiceAfterARestore() {
        val a = fixture(); val p = Phrase()
        val id = a.note("I will send the deck to Asha Sharma", direction = Direction.OUTGOING, kind = ItemKind.MESSAGE)
        val c = a.store.graph.commitments(itemId = id).single()
        assertTrue(Todos.edit(a.store, c.id, "Send Asha the final deck by Friday"))
        val fact = a.db.queryOne("SELECT extraction_id FROM commitments WHERE id = ?", listOf(c.id)) { it.getString(0) }
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(exportOf(a, p)), p.words)
        // the rules' fact of the reworded promise came with the file: found again, it keeps its id, so no second promise in the old words
        val back = b.store.graph.commitments(itemId = id)
        assertEquals(listOf(Triple(c.id, "Send Asha the final deck by Friday", UserState.CORRECTED)), back.map { Triple(it.id, it.what, it.userState) })
        assertEquals(fact, b.db.queryOne("SELECT extraction_id FROM commitments WHERE id = ?", listOf(c.id)) { it.getString(0) })
        assertEquals("promise", b.db.queryOne("SELECT x.kind FROM commitments c JOIN extractions x ON x.id = c.extraction_id WHERE c.id = ?", listOf(c.id)) { it.getString(0) })
        // analysed again on the new phone, still one
        b.store.analyze(id)
        assertEquals(1, b.store.graph.commitments(itemId = id).size)
        // only that fact is kept: the item's other facts were found again by the analysis, and none is planted
        assertEquals(1, b.db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ? AND kind = 'promise'", listOf(id)))
    }

    @Test fun aRestoreNeverSwitchesACaptureSourceOn() {
        val a = populated(); val p = Phrase()
        assertTrue(a.f.store.consents.isEnabled(CaptureSource.SCREENSHOT.wire))
        assertTrue(a.f.store.consents.isEnabled("notification:com.example.chat"))
        val b = fixture()
        val s = Restorer(b.store).restore(ByteArrayInputStream(exportOf(a.f, p)), p.words)
        assertFalse(b.store.consents.isEnabled(CaptureSource.SCREENSHOT.wire))
        assertFalse(b.store.consents.isEnabled("notification:com.example.chat"))
        assertTrue(b.store.consents.notificationApps().isEmpty())
        // every way of capturing is off, the ones that need a gesture (share sheet, tile) too; only a note typed in Engram is not a switch
        // (a note typed on the Day page is one, under the same switch: D152)
        val typed = setOf(CaptureSource.MANUAL, CaptureSource.DAY_PAGE)
        for (src in CaptureSource.entries) {
            if (src in typed) assertTrue(b.store.consents.isEnabled(src.wire)) else assertFalse(b.store.consents.isEnabled(src.wire), src.wire)
        }
        assertEquals(CaptureSource.entries.size - typed.size, Restorer.SOURCES_OFF.size)
        assertEquals(1, s.consentsKeptOff)
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM capture_consents WHERE enabled = 1"))
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM link_consents"))
    }

    @Test fun restoringGoesIntoAnEmptyMemoryOnly() {
        val a = populated(); val p = Phrase()
        val b = fixture()
        val mine = b.note("already here")
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(exportOf(a.f, p)), p.words) }
        assertEquals(ExportException.Reason.NOT_EMPTY, e.reason)
        assertEquals(listOf(mine), b.db.query("SELECT id FROM items") { it.getString(0) })
    }

    @Test fun anExportTakenBeforeAForgetStillHoldsTheForgottenItem() {
        val f = fixture(); val p = Phrase()
        val gone = f.note("the surprise party is on Saturday")
        val before = exportOf(f, p)
        f.store.forgetter.forgetItem(gone)
        val after = exportOf(f, p)
        val fromBefore = fixture(); Restorer(fromBefore.store).restore(ByteArrayInputStream(before), p.words)
        val fromAfter = fixture(); Restorer(fromAfter.store).restore(ByteArrayInputStream(after), p.words)
        // the honest limit (the Privacy screen and the threat model say it): Engram cannot reach a file it handed over
        assertNotNull(fromBefore.store.getItem(gone))
        assertNull(fromAfter.store.getItem(gone))
    }

    @Test fun aRestoredItemIsForgottenCompletelyFilesIncluded() {
        val a = populated(); val p = Phrase()
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(exportOf(a.f, p)), p.words)
        val id = a.ids["photo"]!!
        assertEquals(2, b.blobs.blobs.size)
        b.store.forgetter.forgetItem(id)
        assertTrue(b.blobs.blobs.isEmpty())
        assertNull(b.store.getItem(id))
        for (t in listOf("attachments", "jobs", "embeddings")) assertEquals(0, b.db.count("SELECT COUNT(*) FROM $t WHERE item_id = ?", listOf(id)), t)
        assertEquals(b.store.itemCount().toInt(), b.store.vectors.size)
    }

    @Test fun derivedRowsInAFileAreNotTrusted() {
        val p = Phrase()
        val item = "01JF0000000000000000000000"
        val file = craft(p) { w ->
            w.row(Table.ITEMS, listOf(item, "note", "manual", 1L, 1L, "", "plain words", null, "personal", "self", null, null, null, "01JF0000000000000000000001", "active", null, null, null))
            // an automatic fact and an extractor link that the real text does not support: a restore must make its own
            w.row(Table.EXTRACTIONS, listOf("01JF0000000000000000000002", item, "booking", "PLANTED", 0L, 5L, 0.99, "extractor:x@1", null, "{}", "auto", 1L))
            // an automatic promise in the file that the text does not hold: kept only until the analysis, which does not find it again
            w.row(Table.EXTRACTIONS, listOf("01JF0000000000000000000005", item, "promise", "I will pay you", 0L, 5L, 0.99, "extractor:x@1", null, "{}", "auto", 1L))
            w.row(Table.LINKS, listOf("01JF0000000000000000000003", "item", item, "mentions", "entity", "01JF0000000000000000000004", 0.99, item, null, "extractor:x@1", 1L, "auto"))
            w.end()
        }
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(file), p.words)
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM extractions WHERE value = 'PLANTED'"))
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM extractions WHERE id = '01JF0000000000000000000005'"))
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM commitments"))
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM links WHERE id = '01JF0000000000000000000003'"))
        assertTrue(b.store.cards.list().isEmpty())
        assertEquals(1, b.store.vectors.size)
    }

    @Test fun anEmptyMemoryRoundTrips() {
        val p = Phrase()
        val b = fixture()
        val s = Restorer(b.store).restore(ByteArrayInputStream(exportOf(fixture(), p)), p.words)
        assertEquals(0, s.items)
        assertEquals(0, b.store.itemCount())
    }
}
