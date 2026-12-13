package io.github.namanwtf.engram.ui.state

import android.net.Uri
import androidx.core.net.toUri
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.backup.BackupFailure
import io.github.namanwtf.engram.backup.BackupRunning
import io.github.namanwtf.engram.backup.Backups
import io.github.namanwtf.engram.core.backup.BackupHealth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The setup guide's "Automatic backup" step (part 1's hook, D120) from the backup's health (D135): done once a folder is chosen and the
 * backups are not late; needed with no folder, and again once they are late (from day [BackupHealth.LATE_AFTER_DAYS]).
 */
fun backupSetupStatus(status: BackupHealth.Status): StepStatus = when (status) {
    BackupHealth.Status.NEVER, BackupHealth.Status.CURRENT -> StepStatus.DONE
    BackupHealth.Status.OFF, BackupHealth.Status.NEEDS_WORDS, BackupHealth.Status.LATE -> StepStatus.NEEDED
}

/** What Settings > Backup shows about automatic backup (D130 to D139). */
data class AutoBackupView(
    val loaded: Boolean = true,
    /** The folder's name, or null when no folder is chosen (automatic backup off). */
    val folder: String? = null,
    val status: BackupHealth.Status = BackupHealth.Status.OFF,
    /** Whole days since the last good backup (0 today); null when there has been none. */
    val ageDays: Int? = null,
    val lastAt: Long? = null,
    val lastBytes: Long = 0,
    val lastTookMs: Long = 0,
    val keep: Int = 3,
    val failure: BackupFailure? = null,
    val failureAt: Long = 0,
    /** How long the failed run had been going (for "stopped after N min"). */
    val failureTookMs: Long = 0,
    val running: BackupRunning? = null,
    /** The person said they saved the backup words (the Home card is gone). */
    val wordsSaved: Boolean = true,
    /** This memory keeps its backup words, which "Back up now" (an export) needs; the nightly snapshot does not. */
    val wordsKept: Boolean = true,
    /** "Forget everything" ran since the backups in the folder were made: offer to delete them. */
    val offerDeleteOld: Boolean = false,
    /** Those backups are offered because "Make new words" ran (they open with the old words), not "forget everything". */
    val oldAfterNewWords: Boolean = false,
    /** Busy deleting old backups. */
    val deleting: Boolean = false,
)

/**
 * Settings > Backup, the automatic part: the folder, the last backup and its age (`BackupHealth.lastBackupAgeDays`, the same hook as
 * part 1's health checks), "Back up now" with progress and Cancel, how many to keep, "Change folder", and "Delete old backups now"
 * after "forget everything". Everything is read from [Backups] and its plain preferences; nothing here holds a key.
 */
class AutoBackupModel(private val c: AppController, private val scope: CoroutineScope) {
    private val backups: Backups = c.app.backups
    private val deleting = MutableStateFlow(false)
    private val _view = MutableStateFlow(AutoBackupView(loaded = false))
    val view: StateFlow<AutoBackupView> = _view

    init {
        // the preferences file and the vault's directory are read off the main thread
        scope.launch(Dispatchers.IO) { combine(backups.changed, backups.running, deleting, c.version) { _, _, _, _ -> }.collect { _view.value = read() } }
    }

    private fun read(): AutoBackupView {
        val p = backups.prefs
        val (status, age) = backups.health()
        return AutoBackupView(
            folder = p.folder?.let { p.folderName ?: it.toUri().lastPathSegment?.substringAfterLast(':') ?: "" },
            status = status, ageDays = age, lastAt = p.lastGoodAt, lastBytes = p.lastGoodBytes, lastTookMs = p.lastGoodTookMs,
            keep = p.keep, failure = p.lastFailure, failureAt = p.lastFailureAt, failureTookMs = p.lastFailureTookMs, running = backups.running.value,
            wordsSaved = c.prefs.backupCardGone,
            wordsKept = c.vault.keepsBackupWords(),
            offerDeleteOld = p.folder != null && p.oldBackups.isNotEmpty(),
            oldAfterNewWords = p.oldBackupsWhy == io.github.namanwtf.engram.backup.OldBackups.OLD_WORDS,
            deleting = deleting.value,
        )
    }

    /** The folder picker answered: null when the person backed out. */
    fun folderChosen(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) { backups.chooseFolder(uri) }
            if (!ok) c.message(R.string.autobackup_folder_failed)
        }
    }

    fun noPicker() = c.message(R.string.autobackup_no_picker)

    fun backUpNow() { if (backups.running.value == null) scope.launch(Dispatchers.IO) { backups.requestNow() } }

    fun cancel() = backups.cancel()

    fun setKeep(n: Int) = backups.setKeep(n)

    fun stop() { scope.launch(Dispatchers.IO) { backups.stop() } }

    fun keepOld() = backups.keepOldBackups()

    fun deleteOld() {
        if (deleting.value) return
        deleting.value = true
        scope.launch {
            val n = withContext(Dispatchers.IO) { backups.deleteOld() }
            deleting.value = false
            if (n == null) c.message(R.string.autobackup_delete_failed) else c.message(R.string.autobackup_deleted, n.toString())
        }
    }
}
