package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.GistRules
import io.github.namanwtf.engram.core.model.ItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A question or a promise holding a code: no title, line, stored to-do, card, draft or loop shows the code (D411). */
class SecretTodosTest {
    private val day = 86_400_000L

    private fun StoreFixture.shown(itemId: String): List<String> {
        val item = store.getItem(itemId)!!
        val cards = store.cards.list()
        return listOf(item.autoTitle, item.autoSummary) +
            db.query("SELECT what FROM commitments WHERE item_id = ?", listOf(itemId)) { it.getString(0) } +
            cards.flatMap { listOf(it.title, it.reason) } + cards.mapNotNull { store.cards.draft(it.id) } +
            store.loops.list().loops.map { it.what }
    }

    @Test fun aQuestionHoldingAPinShowsItNowhere() {
        val f = StoreFixture()
        val id = f.note("Is the PIN 4821?", direction = Direction.INCOMING, sender = "Riya", kind = ItemKind.MESSAGE)
        f.clock += 2 * day
        val shown = f.shown(id)
        assertTrue(shown.none { "4821" in it }, shown.toString())
        assertEquals(GistRules.SECRET_TITLE, f.store.getItem(id)!!.autoTitle)
        assertTrue(f.store.cards.list().any { it.reason.startsWith("Riya asked \"Is the PIN?\"") }, "the question stays, without the PIN")
    }

    @Test fun aPromiseToSendAPasswordShowsItNowhere() {
        val f = StoreFixture()
        val id = f.note("I'll send you the password Hunter22 tonight", direction = Direction.OUTGOING, sender = "Riya", kind = ItemKind.MESSAGE)
        f.clock += 3 * day
        val shown = f.shown(id)
        assertTrue(shown.none { "Hunter22" in it }, shown.toString())
        val what = f.db.query("SELECT what FROM commitments WHERE item_id = ?", listOf(id)) { it.getString(0) }
        assertEquals(listOf("send you the password"), what, "the verb stays")
        assertTrue(f.store.cards.list().any { it.reason.startsWith("You said you would send you the password") }, f.store.cards.list().toString())
        val item = f.store.getItem(id)!!
        assertEquals("send you the password", f.store.graph.storedPromiseWords(item, "send you the password Hunter22"), "how a rejected promise finds its to-do")
    }

    @Test fun aToDoStoredWithACodeByOlderRulesLosesItWhenTheGistIsMadeAgain() {
        val f = StoreFixture()
        val id = f.note("Will share the OTP 482913 with you in 5 min", direction = Direction.OUTGOING, sender = "Riya", kind = ItemKind.MESSAGE)
        f.db.execute("UPDATE commitments SET what = 'share the OTP 482913 with you' WHERE item_id = ?", listOf(id))
        f.db.execute("UPDATE items SET gist_v = 2 WHERE id = ?", listOf(id))
        f.clock += 3 * day
        assertTrue(f.store.cards.list().none { "482913" in it.title || "482913" in it.reason }, "a card never shows it, even before")
        f.store.backfillGists()
        val what = f.db.query("SELECT what FROM commitments WHERE item_id = ?", listOf(id)) { it.getString(0) }
        assertEquals(listOf("share the OTP with you"), what)
        assertFalse(f.shown(id).any { "482913" in it })
    }
}
