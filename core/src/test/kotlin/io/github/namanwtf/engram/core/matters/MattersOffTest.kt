package io.github.namanwtf.engram.core.matters

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "What matters to me" as an extra that is off (D301): no effect on the ranking, the AI's work rule or the taps; nothing is deleted. */
class MattersOffTest {
    @Test fun whileOffNothingOfItCountsAndNothingIsDeleted() {
        val f = StoreFixture()
        val m = f.store.matters
        m.addPerson("Riya")
        m.addGoal("Finish the Q1 launch")
        m.setAppLabel("com.slack", Label.WORK)
        f.store.consents.set("notification", true); f.store.consents.set("notification:com.slack", true)
        val id = f.note("Q1 launch plan from Riya", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack")
        val item = f.store.getItem(id)!!
        val cand = Candidates.ofItem(item, people = listOf("Riya"))
        assertNotNull(m.record(cand, Signal.MORE))
        val on = m.context()
        assertTrue(on.people.isNotEmpty() && on.goals.isNotEmpty())
        assertTrue(m.workLabels().isWork(item))

        m.enabled = false
        val off = m.context()
        assertTrue(off.people.isEmpty() && off.goals.isEmpty() && off.similarity == null)
        assertEquals(Learned.NONE, off.learned)
        assertFalse(m.workLabels().isWork(item), "nothing is work while it is off")
        assertNull(m.record(cand, Signal.LESS), "no tap is kept while it is off")
        assertEquals(1, m.events().size)
        // what was set is still there, and counts again once it is back on
        assertEquals(1, m.importantPeople().size)
        assertEquals(1, m.goals().size)
        m.enabled = true
        assertTrue(m.context().people.isNotEmpty())
        assertTrue(m.workLabels().isWork(item))
    }
}
