package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.matters.Candidates
import io.github.namanwtf.engram.core.matters.FeatureType
import io.github.namanwtf.engram.core.matters.Label
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.core.model.EntityType
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** What matters to the person is in the encrypted export, comes back as it was, and a crafted row of it is damage. */
class ExportMattersTest {
    private val p = Phrase()

    @Test fun peopleGoalsLabelsAndTapsComeBackAsTheyWere() {
        val f = fixture()
        val msg = f.note("Are you free on Friday?", sender = "Asha Sharma")
        val offer = f.note("Flat 30% off pizza", app = "com.example.food")
        val asha = f.store.graph.entities(EntityType.PERSON).first { it.name == "Asha Sharma" }.id
        f.store.matters.addPerson("", asha)
        f.store.matters.addPerson("Dr. Rao")
        val goal = f.store.matters.addGoal("Visa application", endsAt = f.at(2027, 2, 1))!!
        f.store.matters.setAppLabel("com.example.food", Label.PERSONAL)
        f.store.matters.setPersonLabel("", asha, Label.WORK)
        f.store.matters.record(Candidates.ofItem(f.store.getItem(msg)!!), Signal.MORE)
        repeat(1) { f.store.matters.record(Candidates.ofItem(f.store.getItem(offer)!!), Signal.LESS) }
        f.store.matters.undo(f.store.matters.effects().first { it.feature.type == FeatureType.APP && it.feature.value == "com.example.food" }.feature)

        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(exportOf(f, p)), p.words)
        val m = b.store.matters
        assertEquals(f.store.matters.importantPeople(), m.importantPeople())
        assertEquals(f.store.matters.goals(), m.goals())
        assertEquals(goal, m.goals().first().id)
        assertEquals(f.store.matters.labels(), m.labels())
        assertEquals(f.store.matters.workLabels(), m.workLabels())
        assertEquals(f.store.matters.events(), m.events())
        assertEquals(f.store.matters.effects(), m.effects())
        // the undone feature stays undone
        assertTrue(m.effects().none { it.feature.type == FeatureType.APP && it.feature.value == "com.example.food" })
        assertTrue(m.learned().isHidden(offer, "item"))
    }

    @Test fun anExportOfSchemaFiveIsReadAndHasNoneOfIt() {
        val f = fixture()
        f.note("an old note")
        val old = craftOld()
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(old), p.words)
        assertEquals(1L, b.db.count("SELECT COUNT(*) FROM items"))
        assertTrue(b.store.matters.isEmpty())
    }

    /** A file of schema 5, written by hand: one item and, when asked, a row of a table schema 5 does not have. */
    private fun craftOld(withMatters: Boolean = false): ByteArray = craft(p, schema = ExportFormat.FORMAT1_MIN_SCHEMA) { w ->
        w.row(Table.ITEMS, item)
        if (withMatters) w.row(Table.MATTERS, goal)
        w.end()
    }

    private val item = listOf("A1", "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null)
    private val goal = listOf<Any?>("G1", "goal", "G1", "Health", "", null, null, 1L, 1L)
    private val person = listOf<Any?>("P1", "person", "asha", "Asha", "", null, null, 1L, 1L)
    private val label = listOf<Any?>("L1", "label", "app:com.slack", "com.slack", "work", null, null, 1L, 1L)
    private val tap = listOf<Any?>("F1", 1L, "less", "A1", "item", null, "com.slack", null, "")

    @Test fun aCraftedRowOfWhatMattersIsDamage() {
        fun <T> List<T>.with(i: Int, v: Any?) = toMutableList<Any?>().also { it[i] = v }
        val cases = listOf(
            "a table schema 5 does not have" to craftOld(withMatters = true),
            "unknown kind" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, goal.with(1, "wish")); w.end() },
            "a goal keyed by another id" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, goal.with(2, "X1")); w.end() },
            "a blank name" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, goal.with(3, "  ")); w.end() },
            "a person not in normal form" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, person.with(2, "Asha!")); w.end() },
            "an unknown label" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, label.with(4, "secret")); w.end() },
            "a label of nothing" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, label.with(2, "app:")); w.end() },
            "the same thing twice" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, label); w.row(Table.MATTERS, label.with(0, "L2")); w.end() },
            "a tap on an item not in the file" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.FEEDBACK, tap.with(3, "A2")); w.end() },
            "an unknown signal" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.FEEDBACK, tap.with(2, "hate")); w.end() },
            "an unknown kind shown" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.FEEDBACK, tap.with(4, "ad")); w.end() },
            "a tap about a goal not in the file" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.FEEDBACK, tap.with(7, "G9")); w.end() },
            "an unknown feature undone" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.FEEDBACK, tap.with(8, "app,mood")); w.end() },
            "a tap before the goals" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.FEEDBACK, tap); w.row(Table.MATTERS, goal); w.end() },
        )
        for ((why, bytes) in cases) {
            val b = fixture()
            val e = assertFailsWith<ExportException>(why) { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
            assertEquals(ExportException.Reason.DAMAGED, e.reason, "$why: ${e.message}")
            assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"), why)
            assertEquals(0, b.db.count("SELECT COUNT(*) FROM matters"), why)
            assertEquals(0, b.db.count("SELECT COUNT(*) FROM feedback"), why)
        }
        // what Engram writes itself is taken
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(craft(p) { w ->
            w.row(Table.ITEMS, item); w.row(Table.MATTERS, goal); w.row(Table.MATTERS, person); w.row(Table.MATTERS, label)
            w.row(Table.FEEDBACK, tap.with(7, "G1").with(8, "app"))
            w.end()
        }), p.words)
        assertEquals(3L, b.db.count("SELECT COUNT(*) FROM matters"))
        assertEquals(1, b.store.matters.events().size)
    }
}
