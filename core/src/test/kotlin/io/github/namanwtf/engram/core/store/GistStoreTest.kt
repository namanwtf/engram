package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.GistRules
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.UserState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The title and summary each capture gets on the phone (D418): its plain first line until Atom writes one, and no summary but the
 * person's own or Atom's; stored at analysis, found by search, never written over the person's own.
 */
class GistStoreTest {
    @Test fun aCaptureGetsItsPlainFirstLineAndNoSummaryWhenItIsAnalysed() {
        val f = StoreFixture()
        val id = f.note("Buy milk and eggs\nalso call the plumber")
        val item = f.store.getItem(id)!!
        assertEquals("Buy milk and eggs", item.autoTitle)
        assertEquals("", item.autoSummary, "no rule writes a summary: Atom does")
        assertEquals(GistRules.VERSION, f.db.queryOne("SELECT gist_v FROM items WHERE id = ?", listOf(id)) { it.getLong(0).toInt() })
    }

    @Test fun aPromiseIsTitledByItsOwnFirstLineNotReworded() {
        val f = StoreFixture()
        val id = f.note("I'll send the deck to Riya tomorrow")
        assertEquals("I'll send the deck to Riya tomorrow", f.store.getItem(id)!!.autoTitle)
    }

    @Test fun theirOwnTitleAndSummaryAreNeverWrittenOver() {
        val f = StoreFixture()
        val id = f.note("Buy milk and eggs")
        f.store.updateItem(id, title = "Groceries", summary = "for the weekend")
        f.store.updateItem(id, text = "Buy milk, eggs and bread")
        f.store.backfillGists()
        val item = f.store.getItem(id)!!
        assertEquals("Groceries", item.title)
        assertEquals("for the weekend", item.summary)
        assertEquals("", item.autoTitle, "their own title wins: no plain title beside it")
        f.store.updateItem(id, title = " ")
        assertEquals("Buy milk, eggs and bread", f.store.getItem(id)!!.autoTitle, "without theirs, the plain first line, as the text says now")
        f.store.updateItem(id, summary = " ")
        assertNull(f.store.getItem(id)!!.summary, "a blank summary goes back to none until Atom writes one")
        assertEquals("", f.store.getItem(id)!!.autoSummary)
    }

    @Test fun searchFindsTheTitlesAndSummaries() {
        val f = StoreFixture()
        val id = f.note("dentist")
        f.store.updateItem(id, summary = "molar checkup with Dr Rao")
        assertTrue(f.store.search.search("molar").any { it.item.id == id }, "the person's summary is searched")
        val other = f.note("Buy milk and eggs")
        f.store.updateItem(other, title = "Weekend shopping")
        assertTrue(f.store.search.search("weekend").any { it.item.id == other }, "the person's title is searched")
    }

    @Test fun olderItemsGetATitleInTheBackgroundAfterTheMemoryOpens() {
        val f = StoreFixture()
        val id = f.note("Pick up the parcel")
        val other = f.note("Call the plumber")
        f.db.execute("UPDATE items SET auto_title = '', auto_summary = '', gist_v = 0", emptyList())
        f.store.open()
        assertEquals("", f.store.getItem(id)!!.autoTitle, "opening the memory does not wait for it")
        assertEquals(1, f.store.backfillGists(limit = 1), "a batch at a time")
        assertEquals(1, f.store.backfillGists())
        assertEquals("Pick up the parcel", f.store.getItem(id)!!.autoTitle)
        assertEquals("Call the plumber", f.store.getItem(other)!!.autoTitle)
        assertEquals(0, f.store.backfillGists(), "done once")
    }

    @Test fun rejectingTheFactBehindATitleTakesTheTitleWithIt() {
        val f = StoreFixture()
        val id = f.note("I'll send the deck to Riya tomorrow")
        val promise = f.store.graph.extractionsOf(id).first { it.kind == "promise" }
        f.store.graph.setExtractionState(promise.id, UserState.REJECTED)
        f.store.refreshGist(id)
        assertTrue(!f.store.getItem(id)!!.autoTitle.startsWith("You said"), f.store.getItem(id)!!.autoTitle)
    }

    @Test fun forgettingTheItemTakesItsTitleOutOfTheIndex() {
        val f = StoreFixture()
        val id = f.note("Zanzibar trip ideas", source = CaptureSource.MANUAL)
        assertTrue(f.store.search.search("Zanzibar").isNotEmpty())
        f.store.forgetter.forgetItem(id)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items WHERE auto_title LIKE '%Zanzibar%'"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH 'Zanzibar'"))
        assertTrue(f.store.search.search("Zanzibar").isEmpty())
    }
}
