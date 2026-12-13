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

    // one lock for the handle: the depth counter and "changes()" after a statement are only right when no other thread is in between
    private val lock = Any()

    override fun execute(sql: String, args: List<Any?>): Int = synchronized(lock) {
        val head = sql.trimStart().take(6).uppercase()
        if (head.startsWith("PRAGMA") || head == "VACUUM") { // statements that may return rows or cannot run in a transaction
            rawQuery(sql, emptyList()).use { it.moveToFirst() }
            return 0
        }
        db.execSQL(sql, args.map(::bindable).toTypedArray())
        rawQuery("SELECT changes(), last_insert_rowid()", emptyList()).use { c ->
            c.moveToFirst(); lastId = c.getLong(1); return c.getInt(0)
        }
    }

    override fun <T> query(sql: String, args: List<Any?>, map: (Row) -> T): List<T> = synchronized(lock) {
        rawQuery(sql, args).use { c ->
            val row = CursorRow(c)
            val out = ArrayList<T>(c.count)
            while (c.moveToNext()) out.add(map(row))
            return out
        }
    }

    override fun executeScript(sql: String): Unit = synchronized(lock) {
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

    override fun <T> transaction(block: () -> T): T = synchronized(lock) {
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

    override fun lastInsertRowId(): Long = synchronized(lock) { lastId }
    override fun close() = synchronized(lock) { db.close() }

    /** Changes the key of the whole file in place (SQLCipher's rekey: every page written again in one transaction, D139). */
    fun rekey(key: ByteArray) = synchronized(lock) {
        val pass = rawKey(key)
        try { db.changePassword(pass) } finally { pass.fill(0) }
    }

    // rawQuery(String, Object...) is a varargs method: the array must be spread, or it is bound as one argument ("[value]"); no arguments takes the String[] overload
    private fun rawQuery(sql: String, args: List<Any?>): Cursor =
        if (args.isEmpty()) db.rawQuery(sql, null as Array<String>?)
        else db.rawQuery(sql, *args.map(::bindable).toTypedArray())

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

        /** The SQLCipher "raw key" syntax: x'<64 hex digits>' is used as the key itself. The caller zeroes the result. */
        private fun rawKey(key: ByteArray): ByteArray {
            val digits = "0123456789abcdef".toByteArray(Charsets.US_ASCII)
            val pass = ByteArray(key.size * 2 + 3)
            pass[0] = 'x'.code.toByte(); pass[1] = '\''.code.toByte(); pass[pass.size - 1] = '\''.code.toByte()
            for (i in key.indices) { pass[2 + 2 * i] = digits[(key[i].toInt() shr 4) and 15]; pass[3 + 2 * i] = digits[key[i].toInt() and 15] }
            return pass
        }

        /** Opens [file] when [key] is its key; null when it is not (the first page does not decrypt). Never creates the file. */
        fun openOrNull(file: File, key: ByteArray): SqlCipherDb? {
            if (!file.exists()) return null
            val db = try { open(file, key) } catch (_: Exception) { return null }
            return try { db.query("SELECT count(*) FROM sqlite_master") { it.getLong(0) }; db } catch (_: Exception) { runCatching { db.close() }; null }
        }

        fun open(file: File, key: ByteArray): SqlCipherDb {
            if (!loaded) { System.loadLibrary("sqlcipher"); loaded = true }
            val pass = rawKey(key)
            val db = try { SQLiteDatabase.openOrCreateDatabase(file, pass, null, null, null) } finally { pass.fill(0) }
            val wrapped = SqlCipherDb(db)
            try {
                wrapped.execute("PRAGMA secure_delete = ON")
                wrapped.execute("PRAGMA foreign_keys = OFF")
                wrapped.execute("PRAGMA temp_store = MEMORY") // sorting and temporary tables never touch the disk
            } catch (e: Exception) { runCatching { db.close() }; throw e }
            return wrapped
        }
    }
}
