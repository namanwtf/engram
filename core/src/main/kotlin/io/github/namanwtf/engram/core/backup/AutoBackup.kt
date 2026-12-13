package io.github.namanwtf.engram.core.backup

import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.core.export.Exporter
import io.github.namanwtf.engram.core.store.MemoryStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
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
    /** Items in an export; null for a vault snapshot (it is not opened, so nothing is counted). */
    val items: Long?,
    /** Attachment files in it. */
    val files: Long,
    /** The export's file id, or the first 16 hex digits of a snapshot's SHA-256. */
    val id: String,
    val kind: Kind,
    /** The time the backup was started (its name and its header say the same, to the second). */
    val at: Long,
    /** Older backups of this set deleted by the rotation, oldest last. */
    val deleted: List<String>,
) {
    enum class Kind { EXPORT, SNAPSHOT }
}

/**
 * Writes one automatic backup into [folder] and rotates the old ones (D130 to D134). Two kinds share the names, the checks and the
 * rotation, and a set's files may be of either kind (the restore tells them apart by their first bytes):
 *
 * - [snapshot]: the daily backup, written while Engram is locked: a copy of the vault's own ciphertext in snapshot format 1
 *   ([VaultSnapshot]). It reads files only and uses no key.
 * - [export]: "Back up now" while Engram is open: an export (D90) under the export root of the backup words.
 *
 * Both open on a new phone with the 17 words alone. Correctness first:
 *
 * 1. Clean up: the file the [ledger] names (a run that was killed) and every `.partial` of this set are deleted.
 * 2. Write `<name>.partial` (the ledger names it first), close it.
 * 3. Read it back from the folder and check all of it: an export is authenticated ([Exporter.verify]); a snapshot is compared, entry
 *    by entry and as a whole, with the SHA-256 of what was copied ([VaultSnapshot.verify]).
 * 4. Rename it to `<name>.engram`. A folder that cannot rename gets a copy under the final name (the ledger names the copy), which is
 *    read back and checked again before the `.partial` is deleted.
 * 5. Only then delete the backups of this set beyond the newest [keep] (the new one always stays, even when the clock was moved
 *    back and an older backup carries a later time).
 *
 * Any failure or a stop before step 4 deletes what this run wrote and leaves every older backup as it was, so the folder never
 * holds a half file under a backup's name and the last good copy is never deleted for a new one that is not good. Backups of other
 * sets and files that are not backups are never touched.
 */
class AutoBackup(private val folder: BackupFolder, private val ledger: BackupLedger) {

    /**
     * An export of [store]. [exportRoot] is the export root of the memory's backup words (the caller zeroes it). [setId] names this
     * memory's backups. [cancelled] is asked between records while writing and reading back (a lock must answer true); once the file
     * is checked, the rename and the rotation need no key and are finished even if it answers true by then.
     */
    fun export(
        store: MemoryStore,
        exportRoot: ByteArray,
        setId: String,
        keep: Int,
        progress: (BackupProgress) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): BackupResult {
        val at = store.now()
        return write(setId, keep, at, BackupResult.Kind.EXPORT,
            write = { out -> Exporter(store).export(exportRoot, out, progress = { d, t -> progress(BackupProgress(fraction(d, t), false)) }, cancelled = cancelled) },
            check = { name, summary, bytes, stop ->
                readBack(name) { input ->
                    Exporter.verify(input, exportRoot, summary.exportId, progress = { n -> progress(BackupProgress(fraction(n, bytes), true)) }, cancelled = stop)
                }
            },
            cancelled = cancelled,
            done = { summary, name ->
                runCatching {
                    synchronized(store.lock) {
                        if (!cancelled()) store.audit.log("engram", AUDIT_ACTION, "all", "backup written (file id ${summary.exportId.take(8)})", summary.items.toInt())
                    }
                }
                Triple(summary.items, summary.files, summary.exportId)
            },
        )
    }

    /**
     * A snapshot of the locked vault under [snapshot]'s root. [schema] is the database's schema version (as it was last opened),
     * [at] the time. [stillLocked] must stay true from the first read to the last: an unlock (or a recover, a restore, a delete) makes
     * it false, and the copy stops at once and is deleted ([SnapshotException.Reason.UNLOCKED]); it is tried again at the next lock.
     * Writes no audit row (the memory is closed); the app keeps the time of the last good backup outside it.
     */
    fun snapshot(
        snapshot: VaultSnapshot,
        schema: Int,
        setId: String,
        keep: Int,
        at: Long,
        stillLocked: () -> Boolean,
        progress: (BackupProgress) -> Unit = {},
    ): BackupResult =
        write(setId, keep, at, BackupResult.Kind.SNAPSHOT,
            write = { out -> snapshot.write(out, schema, setId, at, stillLocked) { d, t -> progress(BackupProgress(fraction(d, t), false)) } },
            check = { name, summary, bytes, _ ->
                // no key is needed here; the files read back must be the files copied, and the vault must still be the one copied
                readBack(name) { input -> VaultSnapshot.verify(input, summary) { n -> progress(BackupProgress(fraction(n, bytes), true)) } }
            },
            cancelled = { !stillLocked() },
            done = { summary, _ -> Triple(null, summary.files.toLong(), summary.whole.joinToString("") { "%02x".format(it) }.take(16)) },
        )

    private fun <T> write(
        setId: String,
        keep: Int,
        at: Long,
        kind: BackupResult.Kind,
        write: (OutputStream) -> T,
        check: (name: String, summary: T, bytes: Long, cancelled: () -> Boolean) -> Unit,
        cancelled: () -> Boolean,
        done: (T, String) -> Triple<Long?, Long, String>,
    ): BackupResult {
        require(BackupNames.isSetId(setId)) { "not a set id" }
        val kept = keep.coerceIn(MIN_KEEP, MAX_KEEP)
        cleanUp(setId)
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
            val summary = BufferedOutputStream(counted, BUFFER).use { out -> write(out) }
            val bytes = counted.count
            // 2. read it back from the folder: what the folder app kept must be the whole file that was written
            check(p, summary, bytes, cancelled)
            // 3. under its final name; from here on no key is used, so a lock no longer stops it
            val finalName = folder.rename(p, wanted) ?: run {
                // a folder app that cannot rename: a copy under the final name, checked again, then the .partial goes
                ledger.writing = wanted
                val c = folder.create(wanted).also { copy = it; ledger.writing = it }
                folder.openRead(p).use { input -> folder.openWrite(c).use { input.copyTo(it, BUFFER) } }
                check(c, summary, bytes) { false }
                c
            }
            // a folder app that names the file otherwise (one that adds " (1)") would leave a file no rotation finds: not a backup
            val named = BackupNames.parse(finalName)
            if (named == null || named.partial || named.set != setId) {
                ledger.writing = finalName
                throw IOException("the folder named the backup $finalName")
            }
            ledger.writing = null
            if (copy != null) runCatching { folder.delete(p) } // left behind, it is a .partial: the next run deletes it
            val (items, files, id) = done(summary, finalName)
            // 4. the new one is whole and named: now, and only now, the oldest go. A failure here costs space, not the backup.
            val deleted = runCatching { rotate(setId, finalName, kept, at) }.getOrDefault(emptyList())
            return BackupResult(finalName, bytes, items, files, id, kind, at, deleted)
        } catch (e: Throwable) {
            // nothing this run wrote stays under any name; older backups are as they were
            val w = ledger.writing
            if (w != null) {
                val present = runCatching { folder.list().map { it.name }.toSet() }.getOrNull()
                val gone = (listOfNotNull(partial, copy) + w).distinct()
                    .all { n -> (present != null && n !in present) || runCatching { folder.delete(n) }.getOrDefault(false) }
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

    private fun readBack(name: String, check: (InputStream) -> Unit) {
        try {
            BufferedInputStream(folder.openRead(name), BUFFER).use(check)
        } catch (e: ExportException) {
            throw if (e.reason == ExportException.Reason.CANCELLED) e else ReadBackFailed(e)
        } catch (e: IOException) {
            throw ReadBackFailed(e)
        }
    }

    /**
     * Keeps [newest] and the newest `keep - 1` other backups of [setId]; deletes the rest. Returns the names deleted. A backup named
     * for more than a day after [now] (made while the clock was wrong) counts as the oldest, so it cannot hold a place for ever.
     */
    private fun rotate(setId: String, newest: String, keep: Int, now: Long): List<String> {
        val others = list(folder, setId, now).filter { it.name != newest }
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

        /** Further ahead of now than this, a backup's name is not believed (D134). */
        const val FUTURE_SLACK_MS = 24L * 60 * 60 * 1000

        /**
         * The good backups of [setId] in [folder], newest first. Those named for more than a day after [now] go after all the others
         * (a clock that was wrong), newest first among themselves, so the rotation deletes the earliest of them first. The order never
         * depends on the order the folder lists its files in: the name breaks any tie.
         */
        fun list(folder: BackupFolder, setId: String, now: Long = Long.MAX_VALUE - FUTURE_SLACK_MS): List<BackupFolder.Entry> =
            folder.list().mapNotNull { e -> BackupNames.parse(e.name)?.takeIf { !it.partial && it.set == setId }?.let { e to it } }
                .sortedWith(
                    compareBy<Pair<BackupFolder.Entry, BackupNames.Parsed>> { it.second.at > now + FUTURE_SLACK_MS } // believed first
                        .thenByDescending { it.second.at }
                        .thenByDescending { it.second.n }
                        .thenByDescending { it.first.name },
                )
                .map { it.first }

        /**
         * The backups of [setId] in [folder] now (good ones and any `.partial`), by their names without the extension: what "forget
         * everything" notes, so "Delete old backups now" later deletes exactly these and nothing made since (D134).
         */
        fun bases(folder: BackupFolder, setId: String): Set<String> =
            folder.list().mapNotNull { e -> BackupNames.parse(e.name)?.takeIf { it.set == setId }?.let { e.name.substringBeforeLast('.') } }.toSet()

        /**
         * "Delete old backups now" (after "forget everything", D134): deletes the backups of [setId] whose names were noted
         * ([bases]), under either extension; nothing else. Returns how many were deleted.
         */
        fun deleteNamed(folder: BackupFolder, setId: String, bases: Set<String>): Int {
            var n = 0
            for (e in folder.list()) {
                val p = BackupNames.parse(e.name) ?: continue
                if (p.set == setId && e.name.substringBeforeLast('.') in bases && folder.delete(e.name)) n++
            }
            return n
        }
    }
}
