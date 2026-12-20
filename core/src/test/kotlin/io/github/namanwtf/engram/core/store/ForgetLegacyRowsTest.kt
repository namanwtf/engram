package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What older versions kept for What matters and the open loops (D170 to D174, D186) is wiped by every forget, though no engine reads it
 * any more (D421): the feedback taps on an item, its own work or personal mark and the marks on its loops go with the item; a person's
 * place on the important list, their labels, every tap about them and the marks on their promises go with the person; the labels of
 * apps nothing is kept from go with a source; and all of it goes with everything. What belongs to something else stays.
 */
class ForgetLegacyRowsTest {
    private fun StoreFixture.message(text: String, from: String, app: String? = null) =
        note(text, kind = ItemKind.MESSAGE, direction = Direction.INCOMING, sender = from, thread = "chat-$from", app = app,
            source = if (app == null) CaptureSource.MANUAL else CaptureSource.NOTIFICATION)

    private fun StoreFixture.person(name: String) = store.graph.find("person", name, firstName = false)!!

    private fun StoreFixture.matters(): Set<String> = db.query("SELECT kind || '|' || target FROM matters") { it.getString(0) }.toSet()
    private fun StoreFixture.taps(): Set<String> = db.query("SELECT id FROM feedback") { it.getString(0) }.toSet()
    private fun StoreFixture.loopMarks(): Set<String> = db.query("SELECT key FROM meta WHERE key LIKE 'loop:%'") { it.getString(0) }.toSet()

    /** The id of a promise's loop is the one the removed open loops gave it: old marks are found by it, so it must not change. */
    @Test fun aPromiseMarkIsKeyedAsTheOpenLoopsKeyedIt() {
        // the first 8 bytes of the SHA-256 of "<direction>\n<words>", in hex, as OpenLoop.promiseId made them before D421
        assertEquals("theirs:01ITEM:8fd68041d96f4212", Forgetter.promiseMarkId("01ITEM", "theirs", "send the deck"))
        assertEquals("mine:01ITEM:39e4a0dd683da547", Forgetter.promiseMarkId("01ITEM", "mine", "I will pay the bill"))
    }

    @Test fun forgettingItemsWipesTheirTapsMarksAndLoopMarksAndNothingElse() {
        val f = StoreFixture()
        val gone = f.note("Pay the electricity bill")
        val kept = f.note("Book the train to Pune")
        val rows = LegacyRows(f)
        val goneTap = rows.tap(gone, signal = "less")
        val keptTap = rows.tap(kept, signal = "more")
        rows.itemLabel(gone, "work")
        rows.itemLabel(kept, "personal")
        rows.loopMark("reply:$gone")
        rows.loopMark("asked:$gone:0a1b2c3d")
        rows.loopMark("reply:$kept")
        val goal = rows.goal("Visa application")
        f.db.execute("INSERT INTO meta(key, value) VALUES('not_a_loop', ?)", listOf(gone))

        f.store.forgetter.forgetItem(gone)

        assertEquals(setOf(keptTap), f.taps())
        assertTrue(goneTap !in f.taps())
        assertEquals(setOf("label|item:$kept", "goal|$goal"), f.matters())
        assertEquals(setOf("loop:reply:$kept"), f.loopMarks())
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM meta WHERE key = 'not_a_loop'"), "only the marks of loops")
    }

    @Test fun forgettingAPersonWipesTheirPlaceLabelsTapsAndPromiseMarks() {
        for (withItems in listOf(false, true)) {
            val f = StoreFixture()
            val promise = f.message("I will send the invoice tomorrow.", from = "Asha Sharma")
            val other = f.message("Can you call me back?", from = "Ravi Kumar")
            val asha = f.person("Asha Sharma")
            val ravi = f.person("Ravi Kumar")
            val (direction, what) = f.db.query("SELECT direction, what FROM commitments WHERE item_id = ? AND entity_id = ?", listOf(promise, asha)) { it.getString(0) to it.getString(1) }.single()
            val rows = LegacyRows(f)
            rows.person("Asha Sharma", asha)
            rows.person("Asha") // a typed name of hers, an alias
            f.db.execute("INSERT OR IGNORE INTO entity_aliases(entity_id, alias_norm) VALUES(?, 'asha')", listOf(asha))
            rows.personLabel("Asha Sharma", "work", asha)
            rows.person("Ravi Kumar", ravi)
            rows.personLabel("Ravi Kumar", "personal", ravi)
            val ashaTap = rows.tap(promise, person = "asha sharma")
            val ravisTap = rows.tap(other, person = "ravi kumar")
            rows.promiseMark(promise, direction, what)
            rows.loopMark("reply:$other")
            assertEquals(2, f.loopMarks().size)

            f.store.forgetter.forgetEntity(asha, withItems = withItems)

            assertEquals(setOf("person|ravi kumar", "label|person:ravi kumar"), f.matters(), "withItems = $withItems")
            assertEquals(setOf(ravisTap), f.taps(), "withItems = $withItems")
            assertTrue(ashaTap !in f.taps())
            assertEquals(setOf("loop:reply:$other"), f.loopMarks(), "withItems = $withItems")
            assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE entity_id = ?", listOf(asha)))
        }
    }

    @Test fun forgettingASourceWipesTheLabelsOfAppsNothingIsKeptFrom() {
        val f = StoreFixture()
        f.store.consents.set(CaptureSource.NOTIFICATION.wire, true)
        for (app in listOf("com.slack", "com.whatsapp")) f.store.consents.set("notification:$app", true)
        f.message("The launch review moved to Thursday", from = "Priya", app = "com.slack")
        f.message("Dinner at 8?", from = "Didi", app = "com.whatsapp")
        // an app still kept from by another source keeps its label
        f.note("A link to the release notes", source = CaptureSource.SHARE, app = "com.keep")
        val rows = LegacyRows(f)
        rows.appLabel("com.slack", "work")
        rows.appLabel("com.whatsapp", "personal")
        rows.appLabel("com.keep", "work")
        val goal = rows.goal("Q1 launch")

        f.store.forgetter.forgetSource(CaptureSource.NOTIFICATION)

        assertEquals(setOf("label|app:com.keep", "goal|$goal"), f.matters())
    }

    @Test fun forgettingEverythingWipesAllOfIt() {
        val f = StoreFixture()
        val item = f.note("Pay the electricity bill")
        val rows = LegacyRows(f)
        rows.person("Asha Sharma")
        rows.goal("Visa application")
        rows.appLabel("com.slack", "work")
        rows.personLabel("Asha Sharma", "personal")
        rows.itemLabel(item, "work")
        rows.tap(item)
        rows.loopMark("reply:$item")
        rows.loopMark("mine:01OLD:39e4a0dd683da547") // a mark whose memory is already gone
        f.db.execute("INSERT INTO meta(key, value) VALUES('not_a_loop', '1')")

        f.store.forgetter.forgetAll()

        assertEquals(emptySet(), f.matters())
        assertEquals(emptySet(), f.taps())
        assertEquals(emptySet(), f.loopMarks())
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM meta WHERE key = 'not_a_loop'"))
    }
}
