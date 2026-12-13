package io.github.namanwtf.engram.backup

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import io.github.namanwtf.engram.core.backup.AutoBackup
import io.github.namanwtf.engram.core.backup.BackupFolder
import io.github.namanwtf.engram.core.backup.BackupHealth
import io.github.namanwtf.engram.core.backup.BackupLedger
import io.github.namanwtf.engram.core.backup.BackupSchedule
import io.github.namanwtf.engram.core.backup.SnapshotException
import io.github.namanwtf.engram.core.backup.VaultSnapshot
import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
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
 *
 * When the daily job is armed again is [BackupSchedule] (a good backup: after midnight; a failure: after a growing back-off; Engram
 * opened: at the next lock; the folder gone: once it is chosen again).
 */
class Backups(
    private val context: Context,
    private val vault: Vault,
    private val folderOf: (Uri) -> BackupFolder = { SafBackupFolder(context, it) },
    private val clock: () -> Long = System::currentTimeMillis,
    /** Whether Android still holds the grant for the folder (tests use a plain directory, which needs none). */
    private val granted: (Uri) -> Boolean = { SafBackupFolder.granted(context, it) },
) {
    val prefs = BackupPrefs(context)

    private val busy = AtomicBoolean(false)
    @Volatile private var stopAsked = false
    /** Bumped when the setup is changed or forgotten: a run that started before writes nothing back into the preferences. */
    @Volatile private var epoch = 0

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
        /** A snapshot: Engram was open, or was opened while it copied (the copy was dropped). Not a failure: the next lock arms it. */
        data object Unlocked : Outcome
        /** Another backup (or "Delete old backups now") was running. Not armed again by the run: the next lock arms it. */
        data object Busy : Outcome
    }

    /** What part 1's health checks and Settings read: no folder, needs words, never, current or late, and the age in days. */
    fun health(now: Long = clock()): Pair<BackupHealth.Status, Int?> {
        val last = prefs.lastGoodAt
        // a snapshot needs no kept words (it carries the recovery wrap of the vault itself), so the daily backup never waits for them
        return BackupHealth.status(prefs.folder != null, true, last, now) to BackupHealth.lastBackupAgeDays(last, now)
    }

    /** Whole days since the last good backup (0 today), null when there has been none. Part 1's health hook. */
    fun lastBackupAgeDays(now: Long = clock()): Int? = BackupHealth.lastBackupAgeDays(prefs.lastGoodAt, now)

    /** The ledger, for one run: once the setup changed under it, nothing is written back (the next run cleans up the folder). */
    private inner class RunLedger(private val at: Int) : BackupLedger {
        override var writing: String?
            get() = prefs.writing
            set(v) { if (epoch == at) prefs.writing = v }
    }

    private inner class Run {
        val at = epoch
        val started = clock()
        fun good(name: String, time: Long, bytes: Long) {
            if (epoch != at) return
            prefs.recordGood(name, time, bytes, clock() - started)
            prefs.schedule = BackupSchedule.afterRun(prefs.schedule, BackupSchedule.Outcome.DONE, clock())
        }
        fun fail(why: BackupFailure, snapshot: Boolean): Outcome {
            if (epoch == at) {
                prefs.recordFailure(why, clock(), clock() - started)
                if (snapshot) prefs.schedule = BackupSchedule.afterRun(prefs.schedule, scheduleOutcome(Outcome.Failed(why)), clock())
            }
            return Outcome.Failed(why)
        }
    }

    /**
     * Writes one backup now, on the calling thread (never the main thread): an export, while Engram is open. [manual]: "Back up now"
     * (runs whatever the day's count and the charger say); otherwise only when one is due today. [stop] is asked between records,
     * with the person's Cancel and the lock.
     */
    fun run(manual: Boolean, stop: () -> Boolean = { false }): Outcome {
        val uri = prefs.folder?.toUri() ?: return Outcome.Skipped
        if (!manual && !BackupHealth.isDue(prefs.lastGoodAt, clock())) return Outcome.Skipped
        if (!busy.compareAndSet(false, true)) return Outcome.Skipped
        stopAsked = false
        val run = Run()
        try {
            val s = vault.session ?: return run.fail(BackupFailure.LOCKED, false)
            val root = vault.storedExportRoot() ?: return run.fail(if (vault.session == null) BackupFailure.LOCKED else BackupFailure.NO_WORDS, false)
            _running.value = BackupRunning(0f, false, manual)
            try {
                var shown = -1
                val r = AutoBackup(folderOf(uri), RunLedger(run.at)).export(
                    s.store, root, prefs.setId, prefs.keep,
                    progress = { p ->
                        val pct = (p.fraction * 100).toInt() + if (p.checking) 1000 else 0
                        if (pct != shown) { shown = pct; _running.value = BackupRunning((pct % 1000) / 100f, p.checking, manual) }
                    },
                    cancelled = { stopAsked || stop() || vault.session !== s },
                )
                run.good(r.name, r.at, r.bytes)
                return Outcome.Done(r.name, r.bytes)
            } catch (e: ExportException) {
                return run.fail(
                    when (e.reason) {
                        ExportException.Reason.CANCELLED -> if (vault.session !== s) BackupFailure.LOCKED else BackupFailure.STOPPED
                        ExportException.Reason.STORED_DAMAGED -> BackupFailure.STORED_DAMAGED
                        else -> BackupFailure.FAILED
                    },
                    false,
                )
            } catch (e: AutoBackup.ReadBackFailed) {
                return run.fail(BackupFailure.CHECK_FAILED, false)
            } catch (e: SecurityException) {
                return run.fail(BackupFailure.NO_ACCESS, false)
            } catch (e: IOException) {
                // a folder that can still be listed took the failure while writing (most often: no room); one that cannot is gone
                return run.fail(if (runCatching { folderOf(uri).list() }.isSuccess) BackupFailure.WRITE_FAILED else BackupFailure.NO_ACCESS, false)
            } catch (e: Exception) {
                return run.fail(if (vault.session !== s) BackupFailure.LOCKED else BackupFailure.FAILED, false)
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
     * only when none was made today. An unlock (or a recover, a restore, a delete, new words) at any point of the copy drops it: the
     * `.partial` is deleted and [Outcome.Unlocked] is returned (not a failure: the next lock arms the job). [stop] is the job's stop
     * (charging ended, or Android's time limit) and is asked after every read. Every other end updates the schedule (D133).
     */
    fun runSnapshot(stop: () -> Boolean = { false }): Outcome {
        val uri = prefs.folder?.toUri() ?: return Outcome.Skipped
        if (!BackupHealth.isDue(prefs.lastGoodAt, clock())) return Outcome.Skipped
        if (!busy.compareAndSet(false, true)) return Outcome.Busy
        stopAsked = false
        val run = Run()
        try {
            if (!runCatching { granted(uri) }.getOrDefault(false)) return run.fail(BackupFailure.NO_ACCESS, true)
            val gen = vault.lockedGeneration() ?: return Outcome.Unlocked
            if (prefs.forgetPending) return run.fail(BackupFailure.FORGET_PENDING, true)
            _running.value = BackupRunning(0f, false, false)
            try {
                var shown = -1
                val r = AutoBackup(folderOf(uri), RunLedger(run.at)).snapshot(
                    VaultSnapshot(context.filesDir), prefs.dbSchema, prefs.setId, prefs.keep, run.started,
                    stillLocked = { !stopAsked && !stop() && vault.stillLocked(gen) },
                    progress = { p ->
                        val pct = (p.fraction * 100).toInt() + if (p.checking) 1000 else 0
                        if (pct != shown) { shown = pct; _running.value = BackupRunning((pct % 1000) / 100f, p.checking, false) }
                    },
                )
                run.good(r.name, r.at, r.bytes)
                return Outcome.Done(r.name, r.bytes)
            } catch (e: SnapshotException) {
                if (!vault.stillLocked(gen)) return Outcome.Unlocked
                return run.fail(
                    when (e.reason) {
                        SnapshotException.Reason.UNLOCKED -> BackupFailure.STOPPED
                        SnapshotException.Reason.NOT_CLOSED -> BackupFailure.NOT_CLOSED
                        SnapshotException.Reason.NOT_A_VAULT, SnapshotException.Reason.CHANGED -> BackupFailure.FAILED
                    },
                    true,
                )
            } catch (e: AutoBackup.ReadBackFailed) {
                return run.fail(BackupFailure.CHECK_FAILED, true)
            } catch (e: SecurityException) {
                return run.fail(BackupFailure.NO_ACCESS, true)
            } catch (e: IOException) {
                return run.fail(if (runCatching { folderOf(uri).list() }.isSuccess) BackupFailure.WRITE_FAILED else BackupFailure.NO_ACCESS, true)
            } catch (e: Exception) {
                return run.fail(BackupFailure.FAILED, true)
            }
        } finally {
            _running.value = null
            busy.set(false)
            _changed.value++
        }
    }

    /** "Cancel" on the progress: the run stops at its next record and its file is deleted. */
    fun cancel() { stopAsked = true }

    /**
     * The person picked [tree] in the folder picker: the grant is kept (and that of the folder used before is given back), and the next
     * backup goes there (due at once). Backups already in the old folder stay where they are. False when Android would not keep the grant.
     */
    fun chooseFolder(tree: Uri): Boolean {
        val old = prefs.folder?.toUri()
        try { context.contentResolver.takePersistableUriPermission(tree, SafBackupFolder.GRANT) } catch (e: SecurityException) { return false }
        epoch++
        val name = runCatching { SafBackupFolder(context, tree).name() }.getOrNull()
        prefs.folder = tree.toString()
        prefs.folderName = name
        prefs.writing = null // a half file named for the old folder cannot be reached from here; the old folder's .partial stays its own
        prefs.schedule = BackupSchedule.State(prefs.lastGoodAt) // a folder that can be reached: no back-off, nothing to choose again
        if (old != tree) { prefs.forgetLast(); prefs.oldBackups = emptySet() } // the new folder holds no backup yet: one is due at once
        if (old != null && old != tree) releaseGrant(old)
        _changed.value++
        armDaily(replace = true)
        return true
    }

    /** "Stop backing up to this folder": the grant goes back to Android; the backups in it stay. */
    fun stop() {
        epoch++; stopAsked = true
        prefs.folder?.let { releaseGrant(it.toUri()) }
        prefs.folder = null; prefs.folderName = null; prefs.writing = null; prefs.oldBackups = emptySet()
        BackupJobService.cancelAll(context)
        _changed.value++
    }

    fun setKeep(n: Int) { prefs.keep = n; _changed.value++ }

    /**
     * "Forget everything" ran: the backups of this memory now in the folder still hold what was forgotten. Their names are noted, and
     * Settings offers to delete exactly those (never by time: a clock that moved must not reach a backup made since). Runs on the
     * calling thread (it lists the folder). Nothing is noted when the folder cannot be read.
     */
    fun forgotEverything() = noteOldBackups(OldBackups.FORGOTTEN)

    /**
     * "Make new words" ran (D139): the backups of this memory now in the folder still open with the old words, and hold what was in
     * the memory then. Their names are noted, and Settings offers to delete exactly those, as after "forget everything".
     */
    fun newWordsMade() = noteOldBackups(OldBackups.OLD_WORDS)

    private fun noteOldBackups(why: OldBackups) {
        val uri = prefs.folder?.toUri() ?: return
        val names = runCatching { AutoBackup.bases(folderOf(uri), prefs.setId) }.getOrNull() ?: return
        if (names.isEmpty()) return
        val had = prefs.oldBackups
        prefs.oldBackups = had + names
        // "forget everything" says more (they hold what was forgotten) and stays the reason once given
        if (had.isEmpty() || why == OldBackups.FORGOTTEN) prefs.oldBackupsWhy = why
        _changed.value++
    }

    /** "Keep them" on that offer. */
    fun keepOldBackups() { prefs.oldBackups = emptySet(); _changed.value++ }

    /**
     * "Delete old backups now": the backups noted at the last "forget everything" are deleted from the folder, those and nothing
     * else. Returns how many, or null when the folder could not be read. Runs on the calling thread (not the main thread). Needs no key.
     */
    fun deleteOld(): Int? {
        val uri = prefs.folder?.toUri() ?: return null
        val names = prefs.oldBackups
        if (names.isEmpty()) return 0
        if (!busy.compareAndSet(false, true)) return null // not while a run writes
        return try {
            AutoBackup.deleteNamed(folderOf(uri), prefs.setId, names).also { prefs.oldBackups = emptySet() }
        } catch (e: Exception) { null } finally { busy.set(false); _changed.value++ }
    }

    /**
     * Arms the daily job (D133): at app start, at every lock, when a folder is chosen and after each run that asks for it
     * ([BackupSchedule.rearmAfter]). How long it waits is [BackupSchedule.armDelay]: after midnight once a backup was made today,
     * behind the back-off after a failure, and not at all while the folder must be chosen again. Persisted, so it survives a restart
     * of the phone. Never replaces a job already waiting unless [replace].
     */
    fun armDaily(replace: Boolean = false, now: Long = clock()) {
        val uri = prefs.folder?.toUri() ?: run { BackupJobService.cancelAll(context); return }
        // "choose the folder again" after a run could not reach it: while Android still holds the grant (a drive unplugged for a
        // while), it is tried again behind the back-off; when the grant is gone it waits for a folder to be chosen
        val s = prefs.schedule
        if (s.needsFolder && runCatching { granted(uri) }.getOrDefault(false)) prefs.schedule = BackupSchedule.folderBack(s)
        val wait = BackupSchedule.armDelay(prefs.schedule, now) ?: run { BackupJobService.cancelDaily(context); return }
        runCatching { BackupJobService.scheduleDaily(context, wait, replace) }
    }

    /** "Back up now": a job that runs at once (no constraint), or this thread's own run when Android will not take the job. */
    fun requestNow() {
        if (prefs.folder == null) return
        if (runCatching { BackupJobService.scheduleNow(context) }.getOrDefault(false)) return
        Thread({ run(manual = true) }, "engram-backup").apply { isDaemon = true }.start()
    }

    /**
     * The vault is being deleted: the folder's grant goes back to Android, the jobs and this file go. The backups stay in the folder.
     * A run still going writes nothing back into the cleared preferences, and stops at its next read.
     */
    fun forgetSetup() {
        epoch++; stopAsked = true
        prefs.folder?.let { releaseGrant(it.toUri()) }
        BackupJobService.cancelAll(context)
        prefs.clear()
        _changed.value++
    }

    private fun releaseGrant(uri: Uri) { runCatching { context.contentResolver.releasePersistableUriPermission(uri, SafBackupFolder.GRANT) } }

    companion object {
        /** How a run's end feeds the schedule. */
        fun scheduleOutcome(o: Outcome): BackupSchedule.Outcome = when (o) {
            is Outcome.Done -> BackupSchedule.Outcome.DONE
            Outcome.Skipped -> BackupSchedule.Outcome.NOT_DUE
            Outcome.Unlocked, Outcome.Busy -> BackupSchedule.Outcome.UNLOCKED
            is Outcome.Failed -> when (o.why) {
                BackupFailure.NO_ACCESS -> BackupSchedule.Outcome.NO_ACCESS
                BackupFailure.STOPPED -> BackupSchedule.Outcome.STOPPED
                else -> BackupSchedule.Outcome.FAILED
            }
        }
    }
}
