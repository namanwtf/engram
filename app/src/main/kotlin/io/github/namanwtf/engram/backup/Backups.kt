package io.github.namanwtf.engram.backup

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import io.github.namanwtf.engram.core.backup.AutoBackup
import io.github.namanwtf.engram.core.backup.BackupFolder
import io.github.namanwtf.engram.core.backup.BackupHealth
import io.github.namanwtf.engram.core.backup.SnapshotException
import io.github.namanwtf.engram.core.backup.VaultSnapshot
import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/** A backup being written right now: writing ([checking] false) or reading it back from the folder. */
data class BackupRunning(val fraction: Float, val checking: Boolean, val manual: Boolean)

/**
 * Automatic backup on the app's side (D130 to D139): the folder, the jobs, and one run at a time. The work itself is
 * [io.github.namanwtf.engram.core.backup.AutoBackup] in `:core`. Two kinds of run (threat model, "Automatic backup"):
 *
 * - [runSnapshot], the daily one: while Engram is **locked** (overnight on the charger), a copy of the vault's own ciphertext. It
 *   reads files only and needs no key; an unlock during the copy drops it, and it is made again at the next lock.
 * - [run], "Back up now": while Engram is open, an export under the backup words' export root, which lives only for that run.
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
        // a snapshot needs no kept words (it carries the recovery wrap of the vault itself), so the daily backup never waits for them
        return BackupHealth.status(prefs.folder != null, true, last, now) to BackupHealth.lastBackupAgeDays(last, now)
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
                val r = AutoBackup(folderOf(uri), prefs).export(
                    s.store, root, prefs.setId, prefs.keep,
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

    /**
     * The daily backup, on the calling thread (the job's): a vault snapshot, only while Engram is locked and its database closed, and
     * only when none was made today. An unlock (or a recover, a restore, a delete) at any point of the copy drops it: the `.partial`
     * is deleted and [Outcome.Failed] with [BackupFailure.UNLOCKED] is returned (not shown as a failure: the job is armed again and
     * the copy is made at the next lock). [stop] is the job's stop (charging ended) and is asked after every read.
     */
    fun runSnapshot(stop: () -> Boolean = { false }): Outcome {
        val uri = prefs.folder?.toUri() ?: return Outcome.Skipped
        if (!BackupHealth.isDue(prefs.lastGoodAt, clock())) return Outcome.Skipped
        if (!busy.compareAndSet(false, true)) return Outcome.Skipped
        stopAsked = false
        try {
            val gen = vault.lockedGeneration() ?: return Outcome.Failed(BackupFailure.UNLOCKED) // open: the copy waits for the next lock
            val started = clock()
            _running.value = BackupRunning(0f, false, false)
            try {
                var shown = -1
                val r = AutoBackup(folderOf(uri), prefs).snapshot(
                    VaultSnapshot(context.filesDir), prefs.dbSchema, prefs.setId, prefs.keep, started,
                    stillLocked = { !stopAsked && !stop() && vault.stillLocked(gen) },
                    progress = { p ->
                        val pct = (p.fraction * 100).toInt() + if (p.checking) 1000 else 0
                        if (pct != shown) { shown = pct; _running.value = BackupRunning((pct % 1000) / 100f, p.checking, false) }
                    },
                )
                prefs.recordGood(r.name, r.at, r.bytes, clock() - started)
                return Outcome.Done(r.name, r.bytes)
            } catch (e: SnapshotException) {
                return when (e.reason) {
                    SnapshotException.Reason.UNLOCKED ->
                        if (vault.stillLocked(gen)) fail(BackupFailure.STOPPED) else Outcome.Failed(BackupFailure.UNLOCKED)
                    SnapshotException.Reason.NOT_CLOSED -> fail(BackupFailure.NOT_CLOSED)
                    SnapshotException.Reason.NOT_A_VAULT, SnapshotException.Reason.CHANGED ->
                        if (vault.stillLocked(gen)) fail(BackupFailure.FAILED) else Outcome.Failed(BackupFailure.UNLOCKED)
                }
            } catch (e: AutoBackup.ReadBackFailed) {
                return fail(BackupFailure.CHECK_FAILED)
            } catch (e: SecurityException) {
                return fail(BackupFailure.NO_ACCESS)
            } catch (e: IOException) {
                return fail(if (runCatching { folderOf(uri).list() }.isSuccess) BackupFailure.WRITE_FAILED else BackupFailure.NO_ACCESS)
            } catch (e: Exception) {
                return fail(BackupFailure.FAILED)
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
        armDaily()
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

    /**
     * Arms the daily job (D133): at app start, at every lock, when a folder is chosen and after each run. It waits for the charger and
     * a battery that is not low; when a backup was already made today it also waits until local midnight, so there is at most one a
     * calendar day. Persisted, so it survives a restart of the phone. Cheap; called often; never replaces a job already waiting
     * ([replace] after a run, when the job that ran is finished).
     */
    fun armDaily(replace: Boolean = false, now: Long = clock()) {
        if (prefs.folder == null) { BackupJobService.cancelAll(context); return }
        val wait = if (BackupHealth.isDue(prefs.lastGoodAt, now)) 0L else untilMidnight(now)
        runCatching { BackupJobService.scheduleDaily(context, wait, replace) }
    }

    /** Milliseconds from [now] to the next local midnight (a minute after it, so the day has changed when the job runs). */
    private fun untilMidnight(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val next = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return (next - now + 60_000L).coerceAtLeast(60_000L)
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
