package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionContext
import io.github.namanwtf.engram.core.extract.Extractor
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.UserState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D453: the person links one note to another. A deliberate `item --links_to--> item` edge in the generic links table; the other note
 * shows this one as a backlink with nothing to do on its side. Directional, deduped, removable, and cleaned both ways on forget.
 */
class NoteLinksTest {
    /** Finds nothing, so the only links are the ones a test makes by hand. */
    private object Nothing : Extractor {
        override val id = "none"
        override val version = 1
        override fun extract(text: String, ctx: ExtractionContext): List<Extraction> = emptyList()
    }

    private val f = StoreFixture(extractor = Nothing)
    private val g = f.store.graph
    private var n = 0
    private fun note() = f.note("note ${n++}", createdAt = f.clock + (n * 1000L))

    @Test fun aLinkShowsOnOneNoteAsOutAndTheOtherAsBacklink() {
        val a = note(); val b = note()
        assertTrue(g.linkNotes(a, b))
        assertEquals(listOf(b), g.outLinks(a))
        assertEquals(listOf(a), g.backlinks(b))
        // directional: nothing the other way
        assertEquals(emptyList(), g.backlinks(a))
        assertEquals(emptyList(), g.outLinks(b))
    }

    @Test fun linkingTwiceIsOneRow() {
        val a = note(); val b = note()
        assertTrue(g.linkNotes(a, b))
        assertTrue(g.linkNotes(a, b))
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM links WHERE rel = 'links_to'"))
        assertEquals(listOf(b), g.outLinks(a))
    }

    @Test fun unlinkRemovesItAndItCanBeLinkedAgain() {
        val a = note(); val b = note()
        g.linkNotes(a, b)
        g.unlinkNotes(a, b)
        assertEquals(emptyList(), g.outLinks(a))
        assertEquals(emptyList(), g.backlinks(b))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM links WHERE rel = 'links_to'"))
        // and the person can link them again afterwards
        assertTrue(g.linkNotes(a, b))
        assertEquals(listOf(b), g.outLinks(a))
    }

    @Test fun relinkingRestoresALinkThatWasRejected() {
        val a = note(); val b = note()
        g.linkNotes(a, b)
        val id = f.db.queryOne("SELECT id FROM links WHERE rel = 'links_to'", emptyList()) { it.getString(0) }!!
        g.setLinkState(id, UserState.REJECTED)
        assertEquals(emptyList(), g.outLinks(a)) // a rejected link is not shown
        assertTrue(g.linkNotes(a, b)) // linking again brings it back, no second row
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM links WHERE rel = 'links_to'"))
        assertEquals(listOf(b), g.outLinks(a))
    }

    @Test fun aNoteCannotLinkToItself() {
        val a = note()
        assertFalse(g.linkNotes(a, a))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM links WHERE rel = 'links_to'"))
    }

    @Test fun aMissingNoteCannotBeLinked() {
        val a = note()
        assertFalse(g.linkNotes(a, "nope"))
        assertFalse(g.linkNotes("nope", a))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM links WHERE rel = 'links_to'"))
    }

    @Test fun aCallIsNeverLinkedOnEitherSide() {
        f.store.consents.set(CallRules.CONSENT, true)
        val call = (f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Riya", CallRules.TYPE_INCOMING, f.clock - 3_600_000, 300))!!) as CaptureResult.Stored).itemId
        val a = note()
        assertFalse(g.linkNotes(a, call)) // a call (local-only, D142) is never a link target
        assertFalse(g.linkNotes(call, a)) // nor a source
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM links WHERE rel = 'links_to'"))
    }

    @Test fun anArchivedNoteIsNotShownAsALinkOrABacklink() {
        val a = note(); val b = note(); val c = note()
        g.linkNotes(a, b) // a -> b
        g.linkNotes(c, a) // c -> a
        assertEquals(listOf(b), g.outLinks(a))
        assertEquals(listOf(c), g.backlinks(a))
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(b))
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(c))
        assertEquals(emptyList(), g.outLinks(a)) // the archived target drops out
        assertEquals(emptyList(), g.backlinks(a)) // and the archived source
    }

    @Test fun forgettingANoteCleansItsLinksAndItsBacklinksBothWays() {
        val a = note(); val b = note()
        g.linkNotes(a, b) // a -> b
        // forgetting the target leaves no dangling inbound edge on the source
        f.store.forgetter.forgetItems(listOf(b))
        assertEquals(emptyList(), g.outLinks(a))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM links WHERE rel = 'links_to'"))

        val c = note(); val d = note()
        g.linkNotes(c, d) // c -> d
        // forgetting the source leaves no backlink on the target
        f.store.forgetter.forgetItems(listOf(c))
        assertEquals(emptyList(), g.backlinks(d))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM links WHERE rel = 'links_to'"))
    }

    @Test fun outLinksAreNewestLinkedFirst() {
        val a = note(); val b = note(); val c = note()
        g.linkNotes(a, b)
        g.linkNotes(a, c)
        assertEquals(listOf(c, b), g.outLinks(a)) // most recently linked first
    }

    /** The load-bearing invariant: a link the person made is their own, so re-analysing the note's text never cuts it (D453). */
    @Test fun reanalysingASourceNoteKeepsTheLinkThePersonMade() {
        val a = note(); val b = note()
        g.linkNotes(a, b)
        f.store.analyze(a) // re-runs replaceExtractions, which deletes only the extractor's own auto rows
        f.store.analyze(b)
        assertEquals(listOf(b), g.outLinks(a))
        assertEquals(listOf(a), g.backlinks(b))
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM links WHERE rel = 'links_to'"))
    }

    /** A sensitive note can be linked, both ways: the person chose it deliberately (unlike the auto "Related notes", D453). */
    @Test fun aSensitiveNoteCanBeLinkedBothWays() {
        val a = note(); val s = note()
        f.store.updateItem(s, sensitivity = Sensitivity.SENSITIVE)
        assertTrue(g.linkNotes(a, s)) // to a sensitive note
        assertTrue(g.linkNotes(s, a)) // and from one
        assertEquals(listOf(s), g.outLinks(a))
        assertEquals(listOf(a), g.backlinks(s))
        assertEquals(listOf(a), g.outLinks(s))
        assertEquals(listOf(s), g.backlinks(a))
    }

    // ---- noteGraph(): the whole web for the graph view (#28) ------------------------------------------------------------

    @Test fun noteGraphReturnsEveryLinkAsADirectedEdgeAndOnlyLinkedNotesAsNodes() {
        val a = note(); val b = note(); val c = note()
        note() // an isolated note nobody linked: not part of the web, so not a node
        g.linkNotes(a, b)
        g.linkNotes(b, c)
        val graph = g.noteGraph()
        assertEquals(setOf(NoteEdge(a, b), NoteEdge(b, c)), graph.edges.toSet())
        assertEquals(setOf(a, b, c), graph.nodes.toSet()) // the isolated note is left out
    }

    @Test fun noteGraphKeepsDirectionAndBothDirectionsWhenLinkedEachWay() {
        val a = note(); val b = note()
        g.linkNotes(a, b)
        g.linkNotes(b, a)
        assertEquals(setOf(NoteEdge(a, b), NoteEdge(b, a)), g.noteGraph().edges.toSet())
    }

    @Test fun noteGraphDropsAnEdgeWhenEitherEndIsArchivedOrTheLinkIsCut() {
        val a = note(); val b = note(); val c = note(); val d = note()
        g.linkNotes(a, b) // b will be archived
        g.linkNotes(c, d) // this link will be cut
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(b))
        g.unlinkNotes(c, d)
        val graph = g.noteGraph()
        assertEquals(emptyList(), graph.edges) // nothing survives
        assertEquals(emptyList(), graph.nodes)
    }

    @Test fun noteGraphIsNewestLinkedFirstAndRespectsTheEdgeCap() {
        val a = note(); val b = note(); val c = note()
        g.linkNotes(a, b)
        g.linkNotes(a, c) // linked later
        val capped = g.noteGraph(limit = 1)
        assertEquals(listOf(NoteEdge(a, c)), capped.edges) // only the most recently linked edge
    }
}
