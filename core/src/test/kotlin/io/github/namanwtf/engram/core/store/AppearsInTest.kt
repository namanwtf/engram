package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Extractor
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionContext
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.UserState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D430: where a note appears, read from the graph without writing to it. How many notes each entity is in (the ones the person can
 * open, sensitive ones counted), and the newest notes that share an entity with a note (never a sensitive note, never through a cut
 * link or a rejected entity, never the note itself, never a call or a stay).
 */
class AppearsInTest {
    /** Finds nothing, so every link is the one a test makes. */
    private object Nothing : Extractor {
        override val id = "none"
        override val version = 1
        override fun extract(text: String, ctx: ExtractionContext): List<Extraction> = emptyList()
    }

    private val f = StoreFixture(extractor = Nothing)
    private val g = f.store.graph
    private val min = 60_000L

    private var n = 0
    private fun note(vararg mentions: Pair<String, String>, at: Long = f.clock + (n++) * min): String {
        val id = f.note("note $n", createdAt = at)
        for ((type, name) in mentions) g.mention(id, type, name, 0.9f, null, "test")
        return id
    }

    private fun entity(type: String, name: String) = g.resolve(type, name)!!
    private fun link(item: String, entity: String) = f.db.queryOne(
        "SELECT id FROM links WHERE src_id = ? AND dst_id = ?", listOf(item, entity),
    ) { it.getString(0) }!!
    private fun related(id: String, limit: Int = 5) = g.relatedNotes(id, limit)

    /** A link row as it may be in a store kept before the rules that stop it (a restore, an older build): written as SQL. */
    private fun rawLink(item: String, entity: String, rel: String = "mentions") = f.db.execute(
        "INSERT INTO links(id, src_type, src_id, rel, dst_type, dst_id, confidence, item_id, extraction_id, how, created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
        listOf("raw-$item-$entity-${n++}", "item", item, rel, "entity", entity, 0.9, item, null, "test", f.clock),
    )

    @Test fun eachEntityCountsTheNotesItIsIn() {
        val a = note("person" to "Riya", "place" to "Indiranagar")
        note("person" to "Riya")
        note("person" to "Riya", "org" to "Toit")
        val riya = entity("person", "Riya"); val place = entity("place", "Indiranagar"); val toit = entity("org", "Toit")
        assertEquals(mapOf(riya to 3, place to 1, toit to 1), g.noteCounts(listOf(riya, place, toit, riya)))
        assertEquals(emptyMap(), g.noteCounts(emptyList()))
        // a note mentioning the same name twice is one note
        g.mention(a, "person", "riya", 0.95f, null, "test")
        assertEquals(3, g.noteCounts(listOf(riya))[riya])
    }

    @Test fun aCutLinkOrARejectedEntityIsNotCounted() {
        val a = note("person" to "Riya", "org" to "Toit")
        note("person" to "Riya", "org" to "Toit")
        val riya = entity("person", "Riya"); val toit = entity("org", "Toit")
        g.setLinkState(link(a, riya), UserState.REJECTED)
        g.rejectEntity(toit)
        assertEquals(mapOf(riya to 1), g.noteCounts(listOf(riya, toit)))
    }

    @Test fun aSensitiveNoteCountsButIsNeverRelated() {
        val open = note("org" to "HDFC Bank")
        val code = note("org" to "HDFC Bank")
        f.store.updateItem(code, sensitivity = Sensitivity.SENSITIVE)
        val bank = entity("org", "HDFC Bank")
        // the number says nothing of what is in it, and a search for the name finds it too
        assertEquals(2, g.noteCounts(listOf(bank))[bank])
        // never offered beside another note
        assertEquals(emptyList(), related(open))
        // its own page may show the notes it shares something with: nothing of it is shown elsewhere by that
        assertEquals(listOf(RelatedNote(open, listOf(bank))), related(code))
    }

    @Test fun relatedNotesAreTheNewestThatShareSomethingWithWhatTheyShare() {
        val me = note("person" to "Riya", "place" to "Indiranagar", "project" to "Flat move")
        val old = note("person" to "Riya")
        val both = note("person" to "Riya", "place" to "Indiranagar")
        note("person" to "Asha") // shares nothing
        val project = note("project" to "Flat move")
        val riya = entity("person", "Riya"); val place = entity("place", "Indiranagar"); val flat = entity("project", "Flat move")
        assertEquals(
            listOf(RelatedNote(project, listOf(flat)), RelatedNote(both, listOf(riya, place).sorted()), RelatedNote(old, listOf(riya))),
            related(me),
        )
        assertEquals(listOf(project, both), related(me, limit = 2).map { it.itemId })
        assertEquals(emptyList(), related(me, limit = 0))
    }

    @Test fun neverItselfNorThroughACutLinkOnEitherSideNorARejectedEntity() {
        val me = note("person" to "Riya", "org" to "Toit", "place" to "Indiranagar")
        val other = note("person" to "Riya")
        val viaToit = note("org" to "Toit")
        val viaPlace = note("place" to "Indiranagar")
        val riya = entity("person", "Riya"); val toit = entity("org", "Toit"); val place = entity("place", "Indiranagar")
        assertEquals(setOf(other, viaToit, viaPlace), related(me).map { it.itemId }.toSet())
        assertTrue(related(me).none { it.itemId == me })
        g.setLinkState(link(me, riya), UserState.REJECTED) // cut on this note
        g.setLinkState(link(viaToit, toit), UserState.REJECTED) // cut on the other
        g.rejectEntity(place)
        assertEquals(emptyList(), related(me))
    }

    @Test fun anotherNoteMentioningTheSameThingTwiceIsOneRelatedNote() {
        val me = note("person" to "Riya")
        val other = note("person" to "Riya")
        g.mention(other, "person", "riya", 0.95f, null, "test")
        assertEquals(listOf(RelatedNote(other, listOf(entity("person", "Riya")))), related(me))
    }

    @Test fun aCallOrAStayIsNeverRelatedOrCounted() {
        f.store.consents.set(CallRules.CONSENT, true)
        val call = (f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Riya", CallRules.TYPE_INCOMING, f.clock - 3_600_000, 300))!!) as CaptureResult.Stored).itemId
        val me = note("person" to "Riya")
        // a call is never linked (D142), even when asked
        g.mention(call, "person", "Riya", 0.9f, null, "test")
        val riya = entity("person", "Riya")
        assertEquals(1, g.noteCounts(listOf(riya))[riya])
        assertEquals(emptyList(), related(me))
    }

    /** Even a link to a call or a stay left from before D142 is not read: neither related nor counted. */
    @Test fun aCallLinkedInAnOlderStoreIsNeitherRelatedNorCounted() {
        f.store.consents.set(CallRules.CONSENT, true)
        val call = (f.store.capture(CallRules.capture(CallLogRow(2, "+91 98765 43211", "Riya", CallRules.TYPE_INCOMING, f.clock - 3_600_000, 60))!!) as CaptureResult.Stored).itemId
        val me = note("person" to "Riya")
        val riya = entity("person", "Riya")
        rawLink(call, riya)
        assertEquals(1, g.noteCounts(listOf(riya))[riya])
        assertEquals(emptyList(), related(me))
    }

    /** An archived note (a restore may bring one; Memory, search and Link hide it) is neither counted nor offered. */
    @Test fun anArchivedNoteIsNeitherCountedNorRelated() {
        val me = note("person" to "Riya")
        val old = note("person" to "Riya")
        val riya = entity("person", "Riya")
        assertEquals(2, g.noteCounts(listOf(riya))[riya])
        assertEquals(listOf(old), related(me).map { it.itemId })
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(old))
        assertEquals(1, g.noteCounts(listOf(riya))[riya])
        assertEquals(emptyList(), related(me))
    }

    /** Notes kept at the same moment come newest kept first: the later row first, whatever their ids. */
    @Test fun notesOfTheSameMomentComeInTheOrderTheyWereKeptNewestFirst() {
        val me = note("person" to "Riya", at = f.clock - 60 * min)
        val same = (1..3).map { note("person" to "Riya", at = f.clock) }
        // rows in an order that is neither their ids' order nor its reverse: the order of the rows is what is read
        val (x, y, z) = same.sorted()
        for ((id, rid) in listOf(y to 903, x to 902, z to 901)) f.db.execute("UPDATE items SET rid = ? WHERE id = ?", listOf(rid, id))
        assertEquals(listOf(y, x, z), related(me).map { it.itemId })
    }

    /** A link that is not a mention (a restore does not check what a link says) neither counts nor relates notes, on either side. */
    @Test fun onlyMentionsCountOrRelate() {
        val me = note("person" to "Riya")
        val riya = entity("person", "Riya")
        val toit = entity("org", "Toit").also { note("org" to "Toit") }
        val viaOther = note()
        rawLink(viaOther, riya, rel = "about") // the other note's side
        rawLink(me, toit, rel = "about") // this note's side
        assertEquals(1, g.noteCounts(listOf(riya))[riya])
        assertEquals(1, g.noteCounts(listOf(toit))[toit])
        assertEquals(emptyList(), related(me))
    }

    @Test fun readingWritesNothing() {
        val me = note("person" to "Riya", "org" to "Toit")
        note("person" to "Riya")
        val tables = listOf("items", "links", "entities", "entity_aliases", "extractions", "commitments", "meta")
        fun snapshot() = tables.associateWith { t -> f.db.count("SELECT COUNT(*) FROM $t") }
        val before = snapshot()
        val changesBefore = f.db.count("SELECT total_changes()")
        g.noteCounts(listOf(entity("person", "Riya"), entity("org", "Toit")))
        related(me)
        assertEquals(before, snapshot())
        assertEquals(changesBefore, f.db.count("SELECT total_changes()"))
    }
}
