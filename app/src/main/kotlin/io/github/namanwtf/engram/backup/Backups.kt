package io.github.namanwtf.engram.backup

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import io.github.namanwtf.engram.core.backup.AutoBackup
import io.github.namanwtf.engram.core.backup.BackupFolder
import io.github.namanwtf.engram.core.backup.BackupHealth
import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** A backup being written right now: writing ([checking] false) or reading it back from the folder. */
data class BackupRunning(val fraction: Float, val checking: Boolean, val manual: Boolean)

/**
 * Automatic backup on the app's side (D130 to D136): the folder, the job, and one run at a time. The work itself is
 * [io.github.namanwtf.engram.core.backup.AutoBackup] in `:core`. A run needs the open memory (the backup words and the database both
 * need the master key), so it runs only while Engram is unlocked: the daily job is armed at unlock and cancelled at lock, and a lock
 * stops a run at its next record (option (a) of the threat model, "Automatic backup"). The export root lives only for one run.
 */
class Backups(
    private val context: Context,
    private val vault: Vault,
    private val folderOf: (Uri) -> BackupFolder = { SafBackupFolder(context, it) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val prefs = BackupPrefs(context)

    private val busy = AtomicBoolean(false)
    @Volatile private var stopAsked = false

    private val _running = MutableStateFlow<BackupRunning?>(null)
    /** The run in progress, if any; Settings shows its progress and a Cancel. */
    val running: StateFlow<BackupRunning?> = _running

    private val _changed = MutableStateFlow(0L)
    /** Goes up when a run ends or a setting changes, so Settings reads the preferences again. */
    val changed: StateFlow<Long> = _changed

    sealed interface Outcome {
        data class Done(val name: String, val bytes: Long) : Outcome
        data class Failed(val why: BackupFailure) : Outcome
        /** Nothing to do: no folder chosen, not due today, or another run is going. */
        data object Skipped : Outcome
    }

    /** What part 1's health checks and Settings read: no folder, needs words, never, current or late, and the age in days. */
    fun health(now: Long = clock()): Pair<BackupHealth.Status, Int?> {
        val last = prefs.lastGoodAt
        return BackupHealth.status(prefs.folder != null, vault.keepsBackupWords(), last, now) to BackupHealth.lastBackupAgeDays(last, now)
    }

    /** Whole days since the last good backup (0 today), null when there has been none. Part 1's health hook. */
    fun lastBackupAgeDays(now: Long = clock()): Int? = BackupHealth.lastBackupAgeDays(prefs.lastGoodAt, now)

    /**
     * Writes one backup now, on the calling thread (never the main thread). [manual]: "Back up now" (runs whatever the day's count and
     * the charger say); otherwise only when one is due today. [stop] is asked between records, with the person's Cancel and the lock.
     */
    fun run(manual: Boolean, stop: () -> Boolean = { false }): Outcome {
        val uri = prefs.folder?.toUri() ?: return Outcome.Skipped
        if (!manual && !BackupHealth.isDue(prefs.lastGoodAt, clock())) return Outcome.Skipped
        if (!busy.compareAndSet(false, true)) return Outcome.Skipped
        stopAsked = false
        try {
            val s = vault.session ?: return fail(BackupFailure.LOCKED)
            val root = vault.storedExportRoot() ?: return fail(if (vault.session == null) BackupFailure.LOCKED else BackupFailure.NO_WORDS)
            val started = clock()
            _running.value = BackupRunning(0f, false, manual)
            try {
                var shown = -1
                val r = AutoBackup(s.store, folderOf(uri), prefs).run(
                    root, prefs.setId, prefs.keep,
                    progress = { p ->
                        val pct = (p.fraction * 100).toInt() + if (p.checking) 1000 else 0
                        if (pct != shown) { shown = pct; _running.value = BackupRunning((pct % 1000) / 100f, p.checking, manual) }
                    },
                    cancelled = { stopAsked || stop() || vault.session !== s },
                )
                prefs.recordGood(r.name, r.at, r.bytes, clock() - started)
                return Outcome.Done(r.name, r.bytes)
            } catch (e: ExportException) {
                return fail(
                    when (e.reason) {
                        ExportException.Reason.CANCELLED -> if (vault.session !== s) BackupFailure.LOCKED else BackupFailure.STOPPED
                        ExportException.Reason.STORED_DAMAGED -> BackupFailure.STORED_DAMAGED
                        else -> BackupFailure.FAILED
                    },
                )
            } catch (e: AutoBackup.ReadBackFailed) {
                return fail(BackupFailure.CHECK_FAILED)
            } catch (e: SecurityException) {
                return fail(BackupFailure.NO_ACCESS)
            } catch (e: IOException) {
                // a folder that can still be listed took the failure while writing (most often: no room); one that cannot is gone
                return fail(if (runCatching { folderOf(uri).list() }.isSuccess) BackupFailure.WRITE_FAILED else BackupFailure.NO_ACCESS)
            } catch (e: Exception) {
                return fail(if (vault.session !== s) BackupFailure.LOCKED else BackupFailure.FAILED)
            } finally {
                root.fill(0)
            }
        } finally {
            _running.value = null
            busy.set(false)
            _changed.value++
        }
    }

    private fun fail(why: BackupFailure): Outcome { prefs.recordFailure(why, clock()); return Outcome.Failed(why) }

    /** "Cancel" on the progress: the run stops at its next record and its file is deleted. */
    fun cancel() { stopAsked = true }

    /**
     * The person picked [tree] in the folder picker: the grant is kept (and that of the folder used before is given back), and the next
     * backup goes there (due at once). Backups already in the old folder stay where they are. False when Android would not keep the grant.
     */
    fun chooseFolder(tree: Uri): Boolean {
        val old = prefs.folder?.toUri()
        try { context.contentResolver.takePersistableUriPermission(tree, SafBackupFolder.GRANT) } catch (e: SecurityException) { return false }
        val name = runCatching { SafBackupFolder(context, tree).name() }.getOrNull()
        prefs.folder = tree.toString()
        prefs.folderName = name
        prefs.writing = null // a half file named for the old folder cannot be reached from here; the old folder's .partial stays its own
        if (old != tree) prefs.forgetLast() // the new folder holds no backup yet: one is due at once
        if (old != null && old != tree) releaseGrant(old)
        _changed.value++
        armIfDue()
        return true
    }

    /** "Stop backing up to this folder": the grant goes back to Android; the backups in it stay. */
    fun stop() {
        prefs.folder?.let { releaseGrant(it.toUri()) }
        prefs.folder = null; prefs.folderName = null; prefs.writing = null; prefs.forgotEverythingAt = 0L
        BackupJobService.cancelAll(context)
        _changed.value++
    }

    fun setKeep(n: Int) { prefs.keep = n; _changed.value++ }

    /** "Forget everything" ran: Settings offers to delete the backups made before it (they still hold what was forgotten). */
    fun forgotEverything() { if (prefs.folder != null) { prefs.forgotEverythingAt = clock(); _changed.value++ } }

    /** "Keep them" on that offer. */
    fun keepOldBackups() { prefs.forgotEverythingAt = 0L; _changed.value++ }

    /**
     * "Delete old backups now": every backup of this memory's set made before the last "forget everything" (or before now, when there
     * was none) is deleted from the folder; backups of other sets are left alone. Returns how many, or null when the folder could not
     * be read. Runs on the calling thread (not the main thread). Needs no key.
     */
    fun deleteOld(): Int? {
        val uri = prefs.folder?.toUri() ?: return null
        val before = prefs.forgotEverythingAt.takeIf { it > 0L } ?: clock()
        if (!busy.compareAndSet(false, true)) return null // not while a run writes (it could be the newest)
        return try {
            AutoBackup.deleteBefore(folderOf(uri), prefs.setId, before).also { prefs.forgotEverythingAt = 0L }
        } catch (e: Exception) { null } finally { busy.set(false); _changed.value++ }
    }

    /** The memory opened (or a folder was chosen): the daily job is armed when a backup is due today. Cheap; called often. */
    fun armIfDue() {
        if (prefs.folder == null || vault.session == null || !BackupHealth.isDue(prefs.lastGoodAt, clock())) return
        runCatching { BackupJobService.scheduleDaily(context) }
    }

    /** "Back up now": a job that runs at once (no constraint), or this thread's own run when Android will not take the job. */
    fun requestNow() {
        if (prefs.folder == null) return
        if (runCatching { BackupJobService.scheduleNow(context) }.getOrDefault(false)) return
        Thread({ run(manual = true) }, "engram-backup").apply { isDaemon = true }.start()
    }

    /** The vault is being deleted: the folder's grant goes back to Android, the jobs and this file go. The backups stay in the folder. */
    fun forgetSetup() {
        prefs.folder?.let { releaseGrant(it.toUri()) }
        BackupJobService.cancelAll(context)
        prefs.clear()
        _changed.value++
    }

    private fun releaseGrant(uri: Uri) { runCatching { context.contentResolver.releasePersistableUriPermission(uri, SafBackupFolder.GRANT) } }
}
