package io.github.namanwtf.engram.core.db

/** One row of a result; columns are read by index in the order of the SELECT list. */
interface Row {
    fun isNull(i: Int): Boolean
    fun getString(i: Int): String
    fun getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)
    fun getLong(i: Int): Long
    fun getLongOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)
    fun getInt(i: Int): Int = getLong(i).toInt()
    fun getDouble(i: Int): Double
    fun getBlob(i: Int): ByteArray
}

/**
 * The small slice of SQL access the store needs. The phone implements it with SQLCipher (encrypted file), the JVM tests with plain
 * SQLite; the SQL in this module is the same for both. Arguments may be null, Long, Int, Double, String or ByteArray.
 * Not thread-safe: the store serialises access.
 */
interface SqlDb : AutoCloseable {
    fun execute(sql: String, args: List<Any?> = emptyList()): Int
    fun <T> query(sql: String, args: List<Any?> = emptyList(), map: (Row) -> T): List<T>
    /** Runs a script of several statements separated by semicolons (schema, migrations). */
    fun executeScript(sql: String)
    /** Runs [block] in a transaction: commit when it returns, roll back when it throws. Nested calls join the outer transaction. */
    fun <T> transaction(block: () -> T): T
    fun lastInsertRowId(): Long
}

fun <T> SqlDb.queryOne(sql: String, args: List<Any?> = emptyList(), map: (Row) -> T): T? = query(sql, args, map).firstOrNull()
fun SqlDb.count(sql: String, args: List<Any?> = emptyList()): Long = queryOne(sql, args) { it.getLong(0) } ?: 0L
