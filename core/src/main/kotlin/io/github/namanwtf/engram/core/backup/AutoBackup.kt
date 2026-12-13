package io.github.namanwtf.engram.core.backup

import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.core.export.Exporter
import io.github.namanwtf.engram.core.store.MemoryStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * What the app keeps about a backup being written, outside the memory (plain preferences): the name of the one file that may be half
 * written. It is set before a byte is written and cleared once the file is whole and checked under its final name, or deleted; a
 * process killed in between leaves it set, and the next run deletes that file first.
 */
interface BackupLedger {
    var writing: String?
}

/** Where a run is: writing the export ([checking] false), or reading it back from the folder ([checking] true). */
data class BackupProgress(val fraction: Float, val checking: Boolean)

data class BackupResult(
    /** The final name of the new backup in the folder. */
    val name: String,
    val bytes: Long,
    val items: Long,
    val files: Long,
    val exportId: String,
    /** The time the backup was started (its name and its header say the same, to the second). */
    val at: Long,
    /** Older backups of this set deleted by the rotation, oldest last. */
    val deleted: List<String>,
)

/**
 * Writes one automatic backup of [store] into [folder] and rotates the old ones (D130 to D134). The file is an export (D90): the
 * existing [Exporter] writes it under the export root of the backup words, so it opens on a new phone with the 17 words alone, through
 * the existing restore. Correctness first:
 *
 * 1. Clean up: the file the [ledger] names (a run that was killed) and every `.partial` of this set are deleted.
 * 2. Write `<name>.partial` (the ledger names it first), close it.
 * 3. Read it back from the folder and authenticate all of it ([Exporter.verify]).
 * 4. Rename it to `<name>.engram`. A folder that cannot rename gets a copy under the final name (the ledger names the copy), which is
 *    read back and checked again before the `.partial` is deleted.
 * 5. Only then delete the backups of this set beyond the newest [keep] (the new one always stays, even when the clock was moved
 *    back and an older backup carries a later time).
 *
 * Any failure or a cancel before step 4 deletes what this run wrote and leaves every older backup as it was, so the folder never
 * holds a half file under a backup's name and the last good copy is never deleted for a new one that is not good. Backups of other
 * sets and files that are not backups are never touched.
 */
class AutoBackup(private val store: MemoryStore, private val folder: BackupFolder, private val ledger: BackupLedger) {

    /**
     * [exportRoot] is the export root of the memory's backup words (the caller zeroes it). [setId] names this memory's backups.
     * [cancelled] is asked between records while writing and reading back (a lock must answer true); once the file is checked, the
     * rename and the rotation need no key and are finished even if it answers true by then.
     */
    fun run(
        exportRoot: ByteArray,
        setId: String,
        keep: Int,
        progress: (BackupProgress) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): BackupResult {
        require(BackupNames.isSetId(setId)) { "not a set id" }
        val kept = keep.coerceIn(MIN_KEEP, MAX_KEEP)
        cleanUp(setId)
        val at = store.now()
        val existing = folder.list().map { it.name }.toSet()
        val base = generateSequence(1) { it + 1 }.map { BackupNames.base(setId, at, it) }
            .first { it + BackupNames.FINAL !in existing && it + BackupNames.PARTIAL !in existing }
        val wanted = base + BackupNames.FINAL

        ledger.writing = base + BackupNames.PARTIAL
        var partial: String? = null
        var copy: String? = null
        try {
            val p = folder.create(base + BackupNames.PARTIAL).also { partial = it; ledger.writing = it }
            // 1. write and close: only a closed file has reached the folder
            val counted = Counting(folder.openWrite(p))
            val summary = BufferedOutputStream(counted, BUFFER).use { out ->
                Exporter(store).export(exportRoot, out, progress = { done, total -> progress(BackupProgress(fraction(done, total), false)) }, cancelled = cancelled)
            }
            val bytes = counted.count
            // 2. read it back from the folder: what the folder app kept must be the whole export, every chunk and record
            readBack(p, exportRoot, summary.exportId, bytes, progress, cancelled)
            // 3. under its final name; from here on no key is used, so a lock no longer stops it
            val finalName = folder.rename(p, wanted) ?: run {
                // a folder app that cannot rename: a copy under the final name, checked again, then the .partial goes
                ledger.writing = wanted
                val c = folder.create(wanted).also { copy = it; ledger.writing = it }
                folder.openRead(p).use { input -> folder.openWrite(c).use { input.copyTo(it, BUFFER) } }
                readBack(c, exportRoot, summary.exportId, bytes, progress) { false }
                c
            }
            ledger.writing = null
            if (copy != null) runCatching { folder.delete(p) } // left behind, it is a .partial: the next run deletes it
            runCatching {
                synchronized(store.lock) {
                    if (!cancelled()) store.audit.log("engram", AUDIT_ACTION, "all", "backup written (file id ${summary.exportId.take(8)})", summary.items.toInt())
                }
            }
            // 4. the new one is whole and named: now, and only now, the oldest go. A failure here costs space, not the backup.
            val deleted = runCatching { rotate(setId, finalName, kept) }.getOrDefault(emptyList())
            return BackupResult(finalName, bytes, summary.items, summary.files, summary.exportId, at, deleted)
        } catch (e: Throwable) {
            // nothing this run wrote stays under any name; older backups are as they were
            if (ledger.writing != null) {
                val gone = listOfNotNull(partial, copy).all { runCatching { folder.delete(it) }.getOrDefault(false) }
                if (gone) ledger.writing = null // otherwise the next run deletes what is left
            }
            throw e
        }
    }

    /** Deletes what a run that did not finish left behind: the file the ledger names and every `.partial` of [setId]. */
    fun cleanUp(setId: String) {
        ledger.writing?.let { name -> if (folder.delete(name)) ledger.writing = null }
        for (e in folder.list()) {
            val p = BackupNames.parse(e.name) ?: continue
            if (p.partial && p.set == setId) folder.delete(e.name)
        }
    }

    private fun readBack(name: String, root: ByteArray, exportId: String, bytes: Long, progress: (BackupProgress) -> Unit, cancelled: () -> Boolean) {
        try {
            BufferedInputStream(folder.openRead(name), BUFFER).use { input ->
                Exporter.verify(input, root, exportId, progress = { n -> progress(BackupProgress(fraction(n, bytes), true)) }, cancelled = cancelled)
            }
        } catch (e: ExportException) {
            throw if (e.reason == ExportException.Reason.CANCELLED) e else ReadBackFailed(e)
        } catch (e: IOException) {
            throw ReadBackFailed(e)
        }
    }

    /** Keeps [newest] and the newest `keep - 1` other backups of [setId]; deletes the rest. Returns the names deleted. */
    private fun rotate(setId: String, newest: String, keep: Int): List<String> {
        val others = list(folder, setId).filter { it.name != newest }
        val old = others.drop(keep - 1)
        return old.mapNotNull { e -> e.name.takeIf { runCatching { folder.delete(it) }.getOrDefault(false) } }
    }

    /** The file did not read back from the folder as the whole export that was written. */
    class ReadBackFailed(cause: Throwable) : IOException("the backup did not read back", cause)

    private class Counting(out: OutputStream) : FilterOutputStream(out) {
        var count = 0L
            private set
        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
    }

    companion object {
        const val DEFAULT_KEEP = 3
        const val MIN_KEEP = 1
        const val MAX_KEEP = 10
        const val AUDIT_ACTION = "backup"
        private const val BUFFER = 1 shl 16

        private fun fraction(done: Long, total: Long): Float = if (total <= 0) 1f else (done.toFloat() / total).coerceIn(0f, 1f)

        /** The good backups of [setId] in [folder], newest first. */
        fun list(folder: BackupFolder, setId: String): List<BackupFolder.Entry> =
            folder.list().mapNotNull { e -> BackupNames.parse(e.name)?.takeIf { !it.partial && it.set == setId }?.let { e to it } }
                .sortedWith(compareByDescending<Pair<BackupFolder.Entry, BackupNames.Parsed>> { it.second.at }.thenByDescending { it.second.n })
                .map { it.first }

        /**
         * "Delete old backups now" (after "forget everything", D134): deletes every backup of [setId] made before [before]
         * (milliseconds; the time in its name, to the second), and any `.partial` of the set. Backups made since are kept. Returns how
         * many were deleted.
         */
        fun deleteBefore(folder: BackupFolder, setId: String, before: Long): Int {
            var n = 0
            for (e in folder.list()) {
                val p = BackupNames.parse(e.name) ?: continue
                if (p.set != setId) continue
                if (p.partial || p.at <= before) { if (folder.delete(e.name)) n++ } // to the second: one made in the same second goes too
            }
            return n
        }
    }
}
