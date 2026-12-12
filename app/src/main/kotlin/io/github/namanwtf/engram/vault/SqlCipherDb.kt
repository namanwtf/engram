package io.github.namanwtf.engram.vault

import android.database.Cursor
import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.SqlDb
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/** [SqlDb] over SQLCipher: the whole file is ciphertext, keyed with a raw 256-bit key (no passphrase derivation, the key is already random). */
class SqlCipherDb private constructor(private val db: SQLiteDatabase) : SqlDb {
    private var depth = 0
    private var lastId = 0L

    override fun execute(sql: String, args: List<Any?>): Int {
        val head = sql.trimStart().take(6).uppercase()
        if (head.startsWith("PRAGMA") || head == "VACUUM") { // statements that may return rows or cannot run in a transaction
            db.rawQuery(sql, emptyArray<Any?>()).use { it.moveToFirst() }
            return 0
        }
        db.execSQL(sql, args.map(::bindable).toTypedArray())
        db.rawQuery("SELECT changes(), last_insert_rowid()", emptyArray<Any?>()).use { c ->
            c.moveToFirst(); lastId = c.getLong(1); return c.getInt(0)
        }
    }

    override fun <T> query(sql: String, args: List<Any?>, map: (Row) -> T): List<T> {
        db.rawQuery(sql, args.map(::bindable).toTypedArray()).use { c ->
            val row = CursorRow(c)
            val out = ArrayList<T>(c.count)
            while (c.moveToNext()) out.add(map(row))
            return out
        }
    }

    override fun executeScript(sql: String) {
        // statements end with ";" at the end of a line; a trigger body ends with "END;"
        val sb = StringBuilder(); var inTrigger = false
        for (line in sql.lines()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("--")) continue
            if (t.uppercase().startsWith("CREATE TRIGGER")) inTrigger = true
            sb.append(line).append('\n')
            if (if (inTrigger) t.uppercase().endsWith("END;") else t.endsWith(";")) {
                db.execSQL(sb.toString()); sb.setLength(0); inTrigger = false
            }
        }
        if (sb.isNotBlank()) db.execSQL(sb.toString())
    }

    override fun <T> transaction(block: () -> T): T {
        if (depth > 0) return block()
        depth++
        db.beginTransaction()
        try {
            val r = block()
            db.setTransactionSuccessful()
            return r
        } finally {
            db.endTransaction()
            depth--
        }
    }

    override fun lastInsertRowId(): Long = lastId
    override fun close() = db.close()

    private fun bindable(a: Any?): Any? = when (a) { is Boolean -> if (a) 1L else 0L; is Int -> a.toLong(); is Float -> a.toDouble(); else -> a }

    private class CursorRow(private val c: Cursor) : Row {
        override fun isNull(i: Int) = c.isNull(i)
        override fun getString(i: Int): String = c.getString(i)
        override fun getLong(i: Int): Long = c.getLong(i)
        override fun getDouble(i: Int): Double = c.getDouble(i)
        override fun getBlob(i: Int): ByteArray = c.getBlob(i)
    }

    companion object {
        private var loaded = false

        fun open(file: File, key: ByteArray): SqlCipherDb {
            if (!loaded) { System.loadLibrary("sqlcipher"); loaded = true }
            // the SQLCipher "raw key" syntax: x'<64 hex digits>' is used as the key itself
            val hex = key.joinToString("") { "%02x".format(it) }
            val pass = "x'$hex'".toByteArray(Charsets.US_ASCII)
            val db = SQLiteDatabase.openOrCreateDatabase(file, pass, null, null, null)
            pass.fill(0)
            val wrapped = SqlCipherDb(db)
            wrapped.execute("PRAGMA secure_delete = ON")
            wrapped.execute("PRAGMA foreign_keys = OFF")
            return wrapped
        }
    }
}
