package io.github.namanwtf.engram.ui.settings

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.backup.BackupFailure
import io.github.namanwtf.engram.core.backup.AutoBackup
import io.github.namanwtf.engram.core.backup.BackupHealth
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupTitle
import io.github.namanwtf.engram.ui.common.MainButton
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.sizeText
import io.github.namanwtf.engram.ui.state.AutoBackupModel
import io.github.namanwtf.engram.ui.state.AutoBackupView
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What the automatic backup part of Settings > Backup can be asked to do; nothing by default (for previews and screenshot tests). */
interface AutoBackupActions {
    fun choose() {}
    fun now() {}
    fun cancel() {}
    fun keep(n: Int) {}
    fun stop() {}
    fun deleteOld() {}
    fun keepOld() {}
}

/** Automatic backup (D130 to D139), with the system folder picker. */
@Composable
fun AutoBackupSection(model: AutoBackupModel) {
    val view by model.view.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // the folder picker is a system screen on top of Engram: the auto-lock waits for it as for the export's file picker (D95)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> context.engram.systemScreenClosed(); model.folderChosen(uri) }
    val actions = object : AutoBackupActions {
        override fun choose() {
            context.engram.allowSystemScreen()
            if (runCatching { picker.launch(null) }.isFailure) { context.engram.systemScreenClosed(); model.noPicker() }
        }
        override fun now() = model.backUpNow()
        override fun cancel() = model.cancel()
        override fun keep(n: Int) = model.setKeep(n)
        override fun stop() = model.stop()
        override fun deleteOld() = model.deleteOld()
        override fun keepOld() = model.keepOld()
    }
    AutoBackupContent(view, actions)
}

/**
 * Automatic backup (D130 to D139, D226): a card with the folder, when the last backup was, Back up now (or the progress, with Cancel),
 * and how many to keep; a second card to change the folder or stop; the notes under them.
 */
@Composable
fun AutoBackupContent(view: AutoBackupView, actions: AutoBackupActions) {
    val colors = MiuixTheme.colorScheme
    Column {
        if (!view.loaded) {
            GroupTitle(stringResource(R.string.autobackup_section))
            Footnote(stringResource(R.string.autobackup_body))
            return@Column
        }
        val folder = view.folder
        val running = view.running
        SettingsGroup(title = stringResource(R.string.autobackup_section), footer = stringResource(R.string.autobackup_body)) {
            // the one thing a backup cannot do without: said plainly while the person has not said they saved the words
            if (!view.wordsSaved) Callout(stringResource(R.string.autobackup_words_unsaved))
            if (folder == null) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) { MainButton(stringResource(R.string.autobackup_choose), onClick = actions::choose) }
            } else {
                TextRow(stringResource(R.string.autobackup_folder, folder))
                LastBackup(view)
                if (running != null) {
                    val pct = (running.fraction * 100).toInt()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                        Text(stringResource(if (running.checking) R.string.autobackup_checking else R.string.autobackup_writing, pct), fontSize = 16.sp, color = colors.onSurface)
                        LinearProgressIndicator(progress = { running.fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        Text(stringResource(R.string.autobackup_keep_open), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                    }
                    ArrowRow(title = stringResource(R.string.action_cancel), onClick = actions::cancel)
                } else {
                    ArrowRow(
                        title = stringResource(R.string.autobackup_now), onClick = actions::now, enabled = view.wordsKept && !view.deleting,
                        summary = if (!view.wordsKept) stringResource(R.string.autobackup_needs_words) else null,
                    )
                }
                KeepRow(view.keep, enabled = running == null, actions)
                NoteRow(pluralStringResource(R.plurals.autobackup_forget_note, view.keep, view.keep))
            }
        }
        if (folder != null && view.offerDeleteOld) DeleteOldBackupsCard(view, actions)
        if (folder != null) {
            SettingsGroup(footer = stringResource(R.string.autobackup_restore_note) + "\n\n" + stringResource(R.string.autobackup_change_note)) {
                ArrowRow(title = stringResource(R.string.autobackup_change), onClick = actions::choose, enabled = running == null)
                ArrowRow(title = stringResource(R.string.autobackup_stop), onClick = actions::stop, enabled = running == null)
            }
        } else Footnote(stringResource(R.string.autobackup_restore_note))
    }
}

/** "Last backup: 2 days ago", its time, size and duration, and why the last try failed when it came after it. */
@Composable
private fun LastBackup(view: AutoBackupView) {
    val colors = MiuixTheme.colorScheme
    val age = view.ageDays
    val late = view.status == BackupHealth.Status.LATE
    when {
        age == null || view.lastAt == null -> TextRow(stringResource(R.string.autobackup_never))
        else -> Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}) {
            Text(
                if (age == 0) stringResource(R.string.autobackup_last_today) else pluralStringResource(R.plurals.autobackup_last_days, age, age),
                fontSize = 16.sp, color = if (late) colors.error else colors.onSurface,
            )
            Text(
                stringResource(R.string.autobackup_last_detail, Format.dateTime(view.lastAt), sizeText(view.lastBytes), DateUtils.formatElapsedTime((view.lastTookMs + 999) / 1000)),
                fontSize = 14.sp, color = colors.onSurfaceVariantSummary,
            )
            if (late) Text(stringResource(R.string.autobackup_late), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
        }
    }
    val failure = view.failure
    if (failure != null && view.running == null && (view.lastAt == null || view.failureAt > view.lastAt)) {
        val minutes = ((view.failureTookMs + 59_999) / 60_000).toInt()
        val why = if (failure == BackupFailure.STOPPED && minutes > 0) pluralStringResource(R.plurals.autobackup_failed_stopped_after, minutes, minutes)
            else stringResource(failureRes(failure))
        TextRow(stringResource(R.string.autobackup_failed_when, why, Format.dateTime(view.failureAt)), color = colors.error, small = true, live = true)
    }
}

/** "Keep the last 3", with a minus and a plus (each a 48 dp target with its own name). */
@Composable
private fun KeepRow(keep: Int, enabled: Boolean, actions: AutoBackupActions) {
    val colors = MiuixTheme.colorScheme
    BasicComponent(
        endActions = {
            IconButton(onClick = { actions.keep(keep - 1) }, enabled = enabled && keep > AutoBackup.MIN_KEEP, modifier = Modifier.size(Spacing.minTouch)) {
                Icon(Icons.Outlined.Remove, contentDescription = stringResource(R.string.autobackup_keep_less), tint = colors.onSurface)
            }
            IconButton(onClick = { actions.keep(keep + 1) }, enabled = enabled && keep < AutoBackup.MAX_KEEP, modifier = Modifier.size(Spacing.minTouch)) {
                Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.autobackup_keep_more), tint = colors.onSurface)
            }
        },
    ) {
        Text(pluralStringResource(R.plurals.autobackup_keep_value, keep, keep), fontSize = 17.sp, color = colors.onSurface, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** After "forget everything": the backups made before it still hold what was forgotten (D134). Also on the Forget page. */
@Composable
fun DeleteOldBackupsCard(view: AutoBackupView, actions: AutoBackupActions) {
    SettingsGroup {
        TextRow(stringResource(if (view.oldAfterNewWords) R.string.autobackup_delete_old_words_title else R.string.autobackup_delete_old_title), color = MiuixTheme.colorScheme.error)
        NoteRow(stringResource(if (view.oldAfterNewWords) R.string.autobackup_delete_old_words_body else R.string.autobackup_delete_old_body))
        ArrowRow(title = stringResource(R.string.autobackup_delete_old), destructive = true, onClick = actions::deleteOld, enabled = !view.deleting && view.running == null)
        ArrowRow(title = stringResource(R.string.autobackup_delete_old_keep), onClick = actions::keepOld, enabled = !view.deleting)
    }
}

/** The offer on the Forget page, shown only after "forget everything" while a backup folder is chosen. */
@Composable
fun DeleteOldBackupsOffer(model: AutoBackupModel) {
    val view by model.view.collectAsStateWithLifecycle()
    if (!view.offerDeleteOld || view.oldAfterNewWords) return // after new words the offer is on the Backup page only
    val actions = object : AutoBackupActions {
        override fun deleteOld() = model.deleteOld()
        override fun keepOld() = model.keepOld()
    }
    DeleteOldBackupsCard(view, actions)
}

/** A short line that must not be missed, in a pale blue box inside a card (not an alarm: nothing is wrong yet). */
@Composable
internal fun Callout(text: String) {
    val colors = MiuixTheme.colorScheme
    Text(
        text, fontSize = 15.sp, color = colors.onTertiaryContainer,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.tertiaryContainer).padding(12.dp),
    )
}

private fun failureRes(f: BackupFailure): Int = when (f) {
    BackupFailure.LOCKED -> R.string.autobackup_failed_locked
    BackupFailure.NOT_CLOSED -> R.string.autobackup_failed_not_closed
    BackupFailure.FORGET_PENDING -> R.string.autobackup_failed_forget_pending
    BackupFailure.NO_WORDS -> R.string.autobackup_needs_words
    BackupFailure.NO_ACCESS -> R.string.autobackup_failed_no_access
    BackupFailure.WRITE_FAILED -> R.string.autobackup_failed_write
    BackupFailure.CHECK_FAILED -> R.string.autobackup_failed_check
    BackupFailure.STORED_DAMAGED -> R.string.autobackup_failed_stored
    BackupFailure.STOPPED -> R.string.autobackup_failed_stopped
    BackupFailure.FAILED -> R.string.autobackup_failed
}
