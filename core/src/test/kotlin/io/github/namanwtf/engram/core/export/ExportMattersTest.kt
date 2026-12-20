package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.store.LegacyRows
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * What matters to the person (tables 16 and 17) is in the encrypted export, comes back as it was, and a crafted row of it is damage. Its
 * engine is gone (D421); the Restorer checks the rows against the values the versions before it wrote.
 */
class ExportMattersTest {
    private val p = Phrase()

    /** Every column of every row of the two tables, as text (null stays null). */
    private fun rows(db: io.github.namanwtf.engram.core.db.SqlDb, table: String): List<List<String?>> {
        val columns = if (table == "matters") listOf("id", "kind", "target", "name", "value", "entity_id", "ends_at", "created_at", "updated_at")
            else listOf("id", "ts", "signal", "item_id", "shown", "person", "app", "goal_id", "off")
        return db.query("SELECT ${columns.joinToString { "CAST($it AS TEXT)" }} FROM $table ORDER BY id") { r -> columns.indices.map { r.getStringOrNull(it) } }
    }

    @Test fun peopleGoalsLabelsAndTapsComeBackAsTheyWere() {
        // as a version before D421 kept them: no engine reads them now, and a backup still carries them whole
        val f = fixture()
        val msg = f.note("Are you free on Friday?", sender = "Asha Sharma")
        val offer = f.note("Flat 30% off pizza", app = "com.example.food")
        val asha = f.store.graph.entities(EntityType.PERSON).first { it.name == "Asha Sharma" }.id
        val legacy = LegacyRows(f)
        legacy.person("Asha Sharma", asha)
        legacy.person("Dr. Rao")
        val goal = legacy.goal("Visa application", endsAt = f.at(2027, 2, 1))
        legacy.appLabel("com.example.food", "personal")
        legacy.personLabel("Asha Sharma", "work", asha)
        legacy.itemLabel(msg, "work")
        legacy.tap(msg, signal = "more", person = "asha sharma")
        legacy.tap(offer, signal = "less", app = "com.example.food", goalId = goal, off = "app")
        assertEquals(6L, f.db.count("SELECT COUNT(*) FROM matters"))
        assertEquals(2L, f.db.count("SELECT COUNT(*) FROM feedback"))

        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(exportOf(f, p)), p.words)
        assertEquals(rows(f.db, "matters"), rows(b.db, "matters"))
        assertEquals(rows(f.db, "feedback"), rows(b.db, "feedback"))
        // the undone feature stays undone, and the owner's own word on the item is there
        assertEquals(listOf("app"), b.db.query("SELECT off FROM feedback WHERE item_id = ?", listOf(offer)) { it.getString(0) })
        assertEquals(listOf("work"), b.db.query("SELECT value FROM matters WHERE kind = 'label' AND target = ?", listOf("item:$msg")) { it.getString(0) })
    }

    @Test fun anExportOfSchemaSixIsReadAndHasNoneOfIt() {
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(craftOld(schema = 6)), p.words)
        assertEquals(1L, b.db.count("SELECT COUNT(*) FROM items"))
        assertEquals(0L, b.db.count("SELECT COUNT(*) FROM matters"))
        assertEquals(0L, b.db.count("SELECT COUNT(*) FROM feedback"))
    }

    @Test fun anExportOfSchemaFiveIsReadAndHasNoneOfIt() {
        val f = fixture()
        f.note("an old note")
        val old = craftOld()
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(old), p.words)
        assertEquals(1L, b.db.count("SELECT COUNT(*) FROM items"))
        assertEquals(0L, b.db.count("SELECT COUNT(*) FROM matters"))
        assertEquals(0L, b.db.count("SELECT COUNT(*) FROM feedback"))
    }

    /** A file of schema 5, written by hand: one item and, when asked, a row of a table schema 5 does not have. */
    private fun craftOld(withMatters: Boolean = false, withTaps: Boolean = false, schema: Int = ExportFormat.FORMAT1_MIN_SCHEMA): ByteArray = craft(p, schema = schema) { w ->
        w.row(Table.ITEMS, item)
        if (withMatters) w.row(Table.MATTERS, goal)
        if (withTaps) w.row(Table.FEEDBACK, tap)
        w.end()
    }

    private val item = listOf("A1", "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null)
    private val goal = listOf<Any?>("G1", "goal", "G1", "Health", "", null, null, 1L, 1L)
    private val person = listOf<Any?>("P1", "person", "asha", "Asha", "", null, null, 1L, 1L)
    private val label = listOf<Any?>("L1", "label", "app:com.slack", "com.slack", "work", null, null, 1L, 1L)
    private val tap = listOf<Any?>("F1", 1L, "less", "A1", "item", null, "com.slack", null, "")
    private val mark = listOf<Any?>("M1", "label", "item:A1", "", "personal", null, null, 1L, 1L)

    /** An old backup of format 1 (schema 7, the first with what matters) still brings tables 16 and 17 back, row for row. */
    @Test fun anExportOfSchemaSevenBringsWhatMattersBack() {
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(craft(p, schema = 7) { w ->
            w.row(Table.ITEMS, item); w.row(Table.MATTERS, goal); w.row(Table.MATTERS, person); w.row(Table.MATTERS, label); w.row(Table.MATTERS, mark)
            w.row(Table.FEEDBACK, tap.with(7, "G1").with(8, "app,person"))
            w.end()
        }), p.words)
        assertEquals(listOf(goal, person, label, mark).map { r -> r.map { it?.toString() } }.sortedBy { it[0] }, rows(b.db, "matters"))
        assertEquals(listOf(tap.with(7, "G1").with(8, "app,person").map { it?.toString() }), rows(b.db, "feedback"))
    }

    private fun <T> List<T>.with(i: Int, v: Any?) = toMutableList<Any?>().also { it[i] = v }

    @Test fun aCraftedRowOfWhatMattersIsDamage() {
        val cases = listOf(
            "a table schema 5 does not have" to craftOld(withMatters = true),
            "a table schema 6 does not have" to craftOld(withMatters = true, schema = 6),
            "taps in a file of schema 6" to craftOld(withTaps = true, schema = 6),
            "a mark on one item with a name" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, mark.with(3, "Didi")); w.end() },
            "a mark on an item not in the file" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, mark.with(2, "item:A2")); w.end() },
            "a nameless label on an app" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.MATTERS, label.with(3, "")); w.end() },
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
            w.row(Table.ITEMS, item); w.row(Table.MATTERS, goal); w.row(Table.MATTERS, person); w.row(Table.MATTERS, label); w.row(Table.MATTERS, mark)
            w.row(Table.FEEDBACK, tap.with(7, "G1").with(8, "app"))
            w.end()
        }), p.words)
        assertEquals(4L, b.db.count("SELECT COUNT(*) FROM matters"))
        assertEquals(listOf("personal"), b.db.query("SELECT value FROM matters WHERE kind = 'label' AND target = 'item:A1'") { it.getString(0) })
        assertEquals(listOf("G1" to "app"), b.db.query("SELECT goal_id, off FROM feedback") { it.getString(0) to it.getString(1) })
    }
}
