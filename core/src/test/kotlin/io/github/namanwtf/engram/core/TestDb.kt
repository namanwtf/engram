package io.github.namanwtf.engram.core

import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.SqlDb
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/** Plain SQLite (sqlite-jdbc, FTS5 included) behind [SqlDb], for tests. The phone uses SQLCipher behind the same interface. */
class JdbcSqlDb(file: File? = null) : SqlDb {
    private val conn: Connection = DriverManager.getConnection(if (file == null) "jdbc:sqlite::memory:" else "jdbc:sqlite:${file.absolutePath}")
    private var depth = 0
    private var lastRowId = 0L

    init {
        conn.autoCommit = true
        conn.createStatement().use { it.execute("PRAGMA secure_delete = ON") }
    }

    override fun execute(sql: String, args: List<Any?>): Int = conn.prepareStatement(sql).use { st ->
        bind(st, args)
        val r = st.executeUpdate()
        conn.createStatement().use { s -> s.executeQuery("SELECT last_insert_rowid()").use { rs -> if (rs.next()) lastRowId = rs.getLong(1) } }
        r
    }

    override fun <T> query(sql: String, args: List<Any?>, map: (Row) -> T): List<T> = conn.prepareStatement(sql).use { st ->
        bind(st, args)
        st.executeQuery().use { rs ->
            val out = ArrayList<T>()
            val row = JdbcRow(rs)
            while (rs.next()) out.add(map(row))
            out
        }
    }

    override fun executeScript(sql: String) {
        // naive split is fine for our schema except inside CREATE TRIGGER ... END; blocks, so split on "END;" aware boundaries
        val statements = ArrayList<String>(); val sb = StringBuilder(); var inTrigger = false
        for (line in sql.lines()) {
            val t = line.trim()
            if (t.startsWith("--") || t.isEmpty()) continue
            if (t.uppercase().startsWith("CREATE TRIGGER")) inTrigger = true
            sb.append(line).append('\n')
            val endsStatement = if (inTrigger) t.uppercase().endsWith("END;") else t.endsWith(";")
            if (endsStatement) { statements.add(sb.toString()); sb.setLength(0); inTrigger = false }
        }
        if (sb.isNotBlank()) statements.add(sb.toString())
        conn.createStatement().use { st -> statements.forEach { st.execute(it) } }
    }

    override fun <T> transaction(block: () -> T): T {
        if (depth > 0) return block()
        depth++
        conn.autoCommit = false
        try {
            val r = block()
            conn.commit()
            return r
        } catch (t: Throwable) {
            conn.rollback()
            throw t
        } finally {
            conn.autoCommit = true
            depth--
        }
    }

    override fun lastInsertRowId(): Long = lastRowId
    override fun close() = conn.close()

    private fun bind(st: java.sql.PreparedStatement, args: List<Any?>) {
        args.forEachIndexed { i, a ->
            when (a) {
                null -> st.setObject(i + 1, null)
                is Int -> st.setLong(i + 1, a.toLong())
                is Long -> st.setLong(i + 1, a)
                is Double -> st.setDouble(i + 1, a)
                is Float -> st.setDouble(i + 1, a.toDouble())
                is String -> st.setString(i + 1, a)
                is ByteArray -> st.setBytes(i + 1, a)
                is Boolean -> st.setLong(i + 1, if (a) 1 else 0)
                else -> error("unsupported argument ${a::class}")
            }
        }
    }

    private class JdbcRow(private val rs: ResultSet) : Row {
        override fun isNull(i: Int): Boolean { rs.getObject(i + 1); return rs.wasNull() }
        override fun getString(i: Int): String = rs.getString(i + 1)
        override fun getLong(i: Int): Long = rs.getLong(i + 1)
        override fun getDouble(i: Int): Double = rs.getDouble(i + 1)
        override fun getBlob(i: Int): ByteArray = rs.getBytes(i + 1)
    }

    companion object {
        fun migrated(file: File? = null) = JdbcSqlDb(file).also { Schema.migrate(it) }

        /** Takes a database of the current schema back to schema 10: without the pin of a note (D419). */
        fun JdbcSqlDb.dropSchemaEleven() {
            dropSchemaThirteen()
            execute("ALTER TABLE items DROP COLUMN pinned")
        }

        /** Takes a database of the current schema back to schema 16: without the reminders Engram worked out (D458). Only table dropped. */
        fun JdbcSqlDb.dropSchemaSeventeen() {
            execute("DROP TABLE nudges") // its indexes go with it
        }

        /** Takes a database of the current schema back to schema 15: without the to-dos of other apps (D441), nor schema 17's. */
        fun JdbcSqlDb.dropSchemaSixteen() {
            dropSchemaSeventeen()
            for (t in listOf("commitments_done_at_set", "commitments_done_at_clear", "commitments_updated_at", "commitments_origin_insert", "commitments_origin_update")) {
                execute("DROP TRIGGER $t")
            }
            execute("DROP INDEX commitments_author")
            for (c in listOf("author", "label", "remind_at", "done_at", "updated_at")) execute("ALTER TABLE commitments DROP COLUMN $c")
            // schema 10's triggers, as they were before schema 16
            executeScript(
                """
                CREATE TRIGGER commitments_origin_insert BEFORE INSERT ON commitments
                    WHEN NEW.origin NOT IN ('rules', 'atom', 'person') OR (NEW.user_state = 'kept' AND NEW.origin != 'person')
                    BEGIN SELECT RAISE(ABORT, 'a commitment of no known origin, or a hand-written one that is not the person''s'); END;
                CREATE TRIGGER commitments_origin_update BEFORE UPDATE OF origin, user_state ON commitments
                    WHEN NEW.origin NOT IN ('rules', 'atom', 'person') OR (NEW.user_state = 'kept' AND NEW.origin != 'person')
                    BEGIN SELECT RAISE(ABORT, 'a commitment of no known origin, or a hand-written one that is not the person''s'); END;
                """.trimIndent(),
            )
        }

        /** Takes a database of the current schema back to schema 14: without what Engram knows about the person (D439), nor schema 16's. */
        fun JdbcSqlDb.dropSchemaFifteen() {
            dropSchemaSixteen()
            for (t in listOf("facts", "fact_rejections")) execute("DROP TABLE $t")
        }

        /** Takes a database of the current schema back to schema 13: without where notes came from (D426), nor schema 15's. */
        fun JdbcSqlDb.dropSchemaFourteen() {
            dropSchemaFifteen()
            execute("DROP TABLE origins")
        }

        /** Takes a database of the current schema back to schema 12: without the notes' types (D425). Schema 12 changed no table. */
        fun JdbcSqlDb.dropSchemaThirteen() {
            dropSchemaFourteen()
            for (t in listOf("items_type_insert", "items_type_update")) execute("DROP TRIGGER $t")
            execute("ALTER TABLE items DROP COLUMN type_by")
            execute("ALTER TABLE items DROP COLUMN type")
        }

        /** Takes a database of the current schema back to schema 9: without the digests and the origin of commitments, nor schema 11's. */
        fun JdbcSqlDb.dropSchemaTen() {
            dropSchemaEleven()
            for (t in listOf("commitments_origin_insert", "commitments_origin_update")) execute("DROP TRIGGER $t")
            execute("DROP TABLE digests")
            execute("ALTER TABLE commitments DROP COLUMN origin")
        }

        /** Takes a database of the current schema back to schema 7: without the screenshot image states and their indexes, nor schema 10's. */
        fun JdbcSqlDb.dropSchemaEight() {
            dropSchemaTen()
            execute("DROP TABLE image_expiry")
            for (i in listOf("jobs_kind_state", "items_source_created")) execute("DROP INDEX $i")
            execute("CREATE INDEX items_source ON items(source)")
        }

        /** Takes a database of the current schema back to schema 6: without the tables of what matters to the person, nor schema 8's. */
        fun JdbcSqlDb.dropSchemaSeven() {
            dropSchemaEight()
            for (t in listOf("matters", "feedback")) execute("DROP TABLE $t")
        }

        /** Takes a database of the current schema back to schema 5: without the tables of calls and places, nor what came after. */
        fun JdbcSqlDb.dropSchemaSix() {
            dropSchemaSeven()
            for (t in listOf("calls", "stays", "places")) execute("DROP TABLE $t")
        }

        /** Takes schema 5's columns off again (titles and summaries), so a test can make what an earlier build left. */
        fun JdbcSqlDb.dropSchemaFive() {
            dropSchemaSix()
            for (c in listOf("auto_title", "auto_summary", "gist_v", "summary")) execute("ALTER TABLE items DROP COLUMN $c")
        }
    }
}
