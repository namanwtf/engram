package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Format 1 holds schemas 5 to 9 (schemas 6 and 7 only added tables, D145 and D170; schema 8 a table and a file kind, D193; schema 9 a user state, D285),
 * format 2 schema 10 (a commitment's origin, and the digests left out, D352). This walks every table and column of a migrated store and checks that each one is either in the
 * export or left out on purpose, so a migration that adds a table or a column cannot quietly drop data from exports: it fails here
 * until the column is exported (a new format) or put on the list below with the reason.
 */
class ExportSchemaGuardTest {
    /** Tables that are not in an export at all, and why. */
    private val tablesLeftOut = mapOf(
        "meta" to "the schema version of this database, compaction flags, the health report's times per source (D122), the snooze and still-open marks of open loops (D186) and the image expiry setting (D190), which belong to this phone",
        "embeddings" to "vectors, made again by analysis",
        "jobs" to "work queued on this phone; a restore queues what is still needed",
        "audit" to "the activity log of the old phone",
        "link_consents" to "approvals of other apps on the old phone",
        "pending_confirmations" to "requests of other apps waiting on the old phone",
        "metrics" to "counters of the old phone",
        "forget_lock" to "a lock row, no data",
        "digests" to "Atom's titles and summaries, made again from the text after a restore (D350, D352)",
    )

    /** The full-text table and the tables SQLite keeps for it: made again by analysis. */
    private fun isFullText(table: String) = table == "items_fts" || table.startsWith("items_fts_")

    /** Columns of exported tables that are not in an export, and why. */
    private val columnsLeftOut = mapOf(
        // the row id of this database (the full-text rows follow it), and the title and summary the rules make: made again by analysis
        "items" to setOf("rid", "auto_title", "auto_summary", "gist_v"),
        "attachments" to setOf("blob_name", "wrapped_key"), // where and under which key the file is stored on this phone; the bytes are exported
        // a card itself is made again from the facts; only what the person did with it is exported, with an anchor that finds it again
        "cards" to setOf("id", "dedupe_key", "title", "subtitle", "reason", "priority", "sensitivity", "expires_at", "actions"),
    )

    /** Fields written in a table's records that are not columns of it: worked out when the export is written. */
    private val computed = mapOf("cards" to setOf("anchor"))

    @Test fun everyTableAndColumnIsExportedOrLeftOutOnPurpose() {
        assertEquals(
            ExportFormat.SCHEMA, Schema.VERSION,
            "the schema moved on: decide what the export does with it (a new format, or new columns in this test's lists), then update ExportFormat.SCHEMA",
        )
        val db = StoreFixture().db
        val exported: Map<String, List<Col>> = Table.entries.associate { it.sqlName to it.cols } + ("attachments" to FILE_COLS)
        val tables = db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name") { it.getString(0) }
        assertTrue(tables.containsAll(exported.keys), "the format names a table the schema does not have: ${exported.keys - tables.toSet()}")
        for (table in tables) {
            if (table in tablesLeftOut || isFullText(table)) {
                assertTrue(table !in exported, "$table is both exported and left out")
                continue
            }
            val cols = exported[table] ?: fail("table $table is neither exported nor left out on purpose")
            // name, then whether it may hold NULL (a primary key may not)
            val schemaCols = db.query("PRAGMA table_info($table)") { it.getString(1) to (it.getLong(3) == 0L && it.getLong(5) == 0L) }.toMap()
            val left = columnsLeftOut[table].orEmpty()
            for ((name, nullable) in schemaCols) {
                if (name in left) { assertTrue(cols.none { it.name == name }, "$table.$name is both exported and left out"); continue }
                val col = cols.firstOrNull { it.name == name } ?: fail("column $table.$name is neither exported nor left out on purpose")
                // a column that may be NULL must be written as one that may be, or a real export would not restore
                if (nullable) assertTrue(col.nullable, "$table.$name may be NULL, the format says it may not")
            }
            for (c in cols) assertTrue(c.name in schemaCols || c.name in computed[table].orEmpty(), "the format writes $table.${c.name}, which the schema does not have")
        }
        for (t in tablesLeftOut.keys) assertTrue(t in tables, "the list leaves out $t, which the schema does not have")
        for ((t, cs) in columnsLeftOut) for (c in cs) {
            assertTrue(db.query("PRAGMA table_info($t)") { it.getString(1) }.contains(c), "the list leaves out $t.$c, which the schema does not have")
        }
    }
}
