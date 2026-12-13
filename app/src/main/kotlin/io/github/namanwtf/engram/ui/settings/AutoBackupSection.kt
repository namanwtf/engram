package io.github.namanwtf.engram.ui.settings

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.backup.BackupFailure
import io.github.namanwtf.engram.core.backup.AutoBackup
import io.github.namanwtf.engram.core.backup.BackupHealth
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.sizeText
import io.github.namanwtf.engram.ui.state.AutoBackupModel
import io.github.namanwtf.engram.ui.state.AutoBackupView
import io.github.namanwtf.engram.ui.theme.Spacing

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

@Composable
fun AutoBackupContent(view: AutoBackupView, actions: AutoBackupActions) {
    SectionHeader(stringResource(R.string.autobackup_section))
    Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(R.string.autobackup_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!view.loaded) return@Column
        // the one thing a backup cannot do without: said plainly while the person has not said they saved the words
        if (!view.wordsSaved) Warning(stringResource(R.string.autobackup_words_unsaved))
        val folder = view.folder
        if (folder == null) {
            Button(onClick = actions::choose, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.autobackup_choose)) }
            Text(stringResource(R.string.autobackup_restore_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Text(stringResource(R.string.autobackup_folder, folder), style = MaterialTheme.typography.titleSmall)
        LastBackup(view)
        val running = view.running
        if (running != null) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(Spacing.m).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    val pct = (running.fraction * 100).toInt()
                    Text(stringResource(if (running.checking) R.string.autobackup_checking else R.string.autobackup_writing, pct), style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(progress = { running.fraction }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.autobackup_keep_open), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = actions::cancel, modifier = Modifier.padding(horizontal = Spacing.s).heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) }
            }
        } else {
            Button(
                onClick = actions::now, enabled = view.wordsKept && !view.deleting,
                modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch),
            ) { Text(stringResource(R.string.autobackup_now)) }
            if (!view.wordsKept) Text(stringResource(R.string.autobackup_needs_words), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        KeepRow(view.keep, enabled = running == null, actions)
        Text(pluralStringResource(R.plurals.autobackup_forget_note, view.keep, view.keep), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (view.offerDeleteOld) DeleteOldBackupsCard(view, actions)
        Text(stringResource(R.string.autobackup_restore_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            OutlinedButton(onClick = actions::choose, enabled = running == null, modifier = Modifier.weight(1f).heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.autobackup_change)) }
        }
        TextButton(onClick = actions::stop, enabled = running == null, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.autobackup_stop)) }
        Text(stringResource(R.string.autobackup_change_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "Last backup: 2 days ago", its time, size and duration, and why the last try failed when it came after it. */
@Composable
private fun LastBackup(view: AutoBackupView) {
    val age = view.ageDays
    val late = view.status == BackupHealth.Status.LATE
    val color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    when {
        age == null || view.lastAt == null -> Text(stringResource(R.string.autobackup_never), style = MaterialTheme.typography.bodyMedium)
        else -> {
            Text(
                if (age == 0) stringResource(R.string.autobackup_last_today) else pluralStringResource(R.plurals.autobackup_last_days, age, age),
                style = MaterialTheme.typography.bodyLarge, color = color,
            )
            Text(
                stringResource(R.string.autobackup_last_detail, Format.dateTime(view.lastAt), sizeText(view.lastBytes), DateUtils.formatElapsedTime((view.lastTookMs + 999) / 1000)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (late) {
        Text(stringResource(R.string.autobackup_late), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val failure = view.failure
    if (failure != null && view.running == null && (view.lastAt == null || view.failureAt > view.lastAt)) {
        val minutes = ((view.failureTookMs + 59_999) / 60_000).toInt()
        val why = if (failure == BackupFailure.STOPPED && minutes > 0) pluralStringResource(R.plurals.autobackup_failed_stopped_after, minutes, minutes)
            else stringResource(failureRes(failure))
        Text(
            stringResource(R.string.autobackup_failed_when, why, Format.dateTime(view.failureAt)),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun KeepRow(keep: Int, enabled: Boolean, actions: AutoBackupActions) {
    Row(Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch), verticalAlignment = Alignment.CenterVertically) {
        Text(pluralStringResource(R.plurals.autobackup_keep_value, keep, keep), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = { actions.keep(keep - 1) }, enabled = enabled && keep > AutoBackup.MIN_KEEP) {
            Icon(Icons.Outlined.Remove, contentDescription = stringResource(R.string.autobackup_keep_less))
        }
        IconButton(onClick = { actions.keep(keep + 1) }, enabled = enabled && keep < AutoBackup.MAX_KEEP) {
            Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.autobackup_keep_more))
        }
    }
}

/** After "forget everything": the backups made before it still hold what was forgotten (D134). Also on the Forget page. */
@Composable
fun DeleteOldBackupsCard(view: AutoBackupView, actions: AutoBackupActions) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(if (view.oldAfterNewWords) R.string.autobackup_delete_old_words_title else R.string.autobackup_delete_old_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(stringResource(if (view.oldAfterNewWords) R.string.autobackup_delete_old_words_body else R.string.autobackup_delete_old_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Button(onClick = actions::deleteOld, enabled = !view.deleting && view.running == null, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.autobackup_delete_old))
                }
                TextButton(onClick = actions::keepOld, enabled = !view.deleting, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.autobackup_delete_old_keep)) }
            }
        }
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
    Column(Modifier.padding(Spacing.m)) { DeleteOldBackupsCard(view, actions) }
}

@Composable
private fun Warning(text: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.padding(Spacing.m))
    }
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
