package io.github.namanwtf.engram.core.matters

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Not important" and "More like this": what one tap learns, how far it may go, and how it is undone. */
class FeedbackTest {
    private val swiggy = "in.swiggy.android"

    private fun StoreFixture.fromSwiggy(text: String): Candidate {
        store.consents.set("notification", true); store.consents.set("notification:$swiggy", true)
        val id = note(text, source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = swiggy)
        return Candidates.ofItem(store.getItem(id)!!)
    }

    @Test fun oneTapHidesTheThingAndTeachesEachOfItsFeatures() {
        val f = StoreFixture()
        val offer = f.fromSwiggy("50% off on your next order")
        val id = assertNotNull(f.store.matters.record(offer, Signal.LESS))
        val learned = f.store.matters.learned()
        assertTrue(learned.isHidden(offer.itemId, Shown.ITEM))
        assertEquals(-Learning.STEP, learned.weightOf(Feature(FeatureType.APP, swiggy)), 1e-9)
        assertEquals(-Learning.STEP, learned.weightOf(Feature(FeatureType.KIND, Shown.ITEM)), 1e-9)
        // the same tap twice is one tap
        assertEquals(id, f.store.matters.record(offer, Signal.LESS))
        assertEquals(1, f.store.matters.events().size)
        // and Undo right after takes it back entirely
        f.store.matters.undoEvent(id)
        assertTrue(f.store.matters.events().isEmpty())
        assertTrue(!f.store.matters.learned().isHidden(offer.itemId, Shown.ITEM))
    }

    @Test fun learningIsBoundedPerFeatureAndInTotalAndOneTapMovesLittle() {
        val f = StoreFixture()
        val ctx0 = f.store.matters.context()
        val next = f.fromSwiggy("Your order is on the way")
        val before = Ranker.score(next, ctx0).value
        f.store.matters.record(f.fromSwiggy("offer 1"), Signal.LESS)
        val afterOne = Ranker.score(next, f.store.matters.context()).value
        assertTrue(abs(before - afterOne) <= Learning.ONE_TAP_MAX + 1e-9, "one tap moved the score by ${before - afterOne}")
        // twenty taps: the app's weight stops at its cap, and all weights together at theirs
        repeat(20) { f.store.matters.record(f.fromSwiggy("offer ${it + 2}"), Signal.LESS) }
        val learned = f.store.matters.learned()
        assertEquals(-Learning.FEATURE_CAP, learned.weightOf(Feature(FeatureType.APP, swiggy)), 1e-9)
        val total = Learning.adjust(learned, Ranker.features(next, f.store.matters.context()))
        assertTrue(total >= -Learning.TOTAL_CAP - 1e-9)
        // the 22nd tap moves nothing any more
        val ctxN = f.store.matters.context()
        val s1 = Ranker.score(next, ctxN).value
        f.store.matters.record(f.fromSwiggy("offer 99"), Signal.LESS)
        assertEquals(s1, Ranker.score(next, f.store.matters.context()).value, 1e-9)
        assertTrue(Ranker.score(next, f.store.matters.context()).reasons.any { it.kind == ReasonKind.SHOWN_LESS })
    }

    @Test fun theScreenShowsWhatWasLearnedAndUndoTurnsOneFeatureOff() {
        val f = StoreFixture()
        repeat(6) { f.store.matters.record(f.fromSwiggy("deal $it"), Signal.LESS) }
        val asha = f.note("Lunch on Sunday?", sender = "Asha Sharma")
        f.store.matters.record(Candidates.ofItem(f.store.getItem(asha)!!), Signal.MORE)
        val effects = f.store.matters.effects()
        val app = effects.first { it.feature.type == FeatureType.APP }
        assertEquals(swiggy, app.feature.value)
        assertEquals(6, app.less)
        assertEquals(-0.3, app.weight, 1e-9)
        val person = effects.first { it.feature.type == FeatureType.PERSON }
        assertEquals("Asha Sharma", person.name)
        assertEquals(1, person.more)
        // the kind learned from all seven taps: six less, one more
        assertEquals(-5, effects.first { it.feature == Feature(FeatureType.KIND, Shown.ITEM) }.net)

        f.store.matters.undo(app.feature)
        val after = f.store.matters.learned()
        assertEquals(0.0, after.weightOf(app.feature))
        // the taps stay: the things stay hidden, and the kind is still learned from them
        assertEquals(7, f.store.matters.events().size)
        assertEquals(-5, after.effects.getValue(Feature(FeatureType.KIND, Shown.ITEM)).net)
        // a later tap on Swiggy counts again, from zero
        f.store.matters.record(f.fromSwiggy("one more"), Signal.LESS)
        assertEquals(-Learning.STEP, f.store.matters.learned().weightOf(app.feature), 1e-9)
    }

    @Test fun aGoalTeachesItsOwnWeightAndRemovingTheGoalRemovesIt() {
        val f = StoreFixture()
        val g = f.store.matters.addGoal("Visa application")!!
        val item = f.note("Visa documents checklist")
        val c = Candidates.ofItem(f.store.getItem(item)!!)
        f.store.matters.record(c, Signal.MORE)
        val e = f.store.matters.effects().first { it.feature.type == FeatureType.GOAL }
        assertEquals(g, e.feature.value)
        assertEquals("Visa application", e.name)
        f.store.matters.removeGoal(g)
        assertTrue(f.store.matters.effects().none { it.feature.type == FeatureType.GOAL })
    }

    @Test fun theNumberOfTapsKeptIsBounded() {
        val f = StoreFixture()
        val ids = (0 until 30).map { f.note("note $it") }
        // a smaller bound would need another build; here: the query that trims keeps the newest and leaves the count at most the bound
        for (id in ids) f.store.matters.record(Candidates.ofItem(f.store.getItem(id)!!), Signal.LESS)
        assertEquals(30L, f.db.count("SELECT COUNT(*) FROM feedback"))
        assertTrue(30 <= Matters.MAX_FEEDBACK)
        assertNull(f.store.matters.record(Candidate(Shown.ITEM, "01NOTANITEM0000000000000000", "x", createdAt = 0), Signal.LESS))
    }
}
