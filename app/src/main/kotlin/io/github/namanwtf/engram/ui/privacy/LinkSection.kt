package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.lock.rememberOwnerGate
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.core.link.Confirmations
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.HardenDialogWindow
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.RowButtons
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SmallButton
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.settings.StatusRow
import io.github.namanwtf.engram.ui.settings.atomLine
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.state.AiStatus
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing

/** What Atom's part of Apps and AIs can ask for; nothing by default. */
interface AccessAiActions {
    fun setUse(on: Boolean) {}
    fun setAllowCloud(on: Boolean) {}
    fun openAiReading() {}
}

/**
 * The newest rows of the log Apps and AIs shows itself (D422): what was handed to another app or an AI ([AuditAction.reads]), and a
 * request of an app's to read that was turned away ([AuditAction.REFUSED], written only by Cosmos Link for a calling app; a refused
 * write is left out, it read nothing). Chosen by action, never by who is named: a capture is logged with its source as the actor
 * (`screenshot`, `notification`, ...), so the person's own captures, edits, forgets and refused captures never show here.
 */
fun accessActivity(audit: List<AuditEntry>, max: Int = ACCESS_ROWS): List<AuditEntry> =
    audit.filter { isAppAccess(it) }.take(max)

/** Whether a row of the log is an app's or an AI's access to the memory ([accessActivity]). */
fun isAppAccess(e: AuditEntry): Boolean =
    e.action in AuditAction.reads || (e.action == AuditAction.REFUSED && e.dataClass != DataClass.WRITE)

/** How many rows of the log Apps and AIs shows before "Full activity log". */
const val ACCESS_ROWS = 8

/**
 * Apps and AIs that can read your memory, access and activity in one place (plan screen 5, D422; Other apps of D222 and the readers of
 * the activity log before). First what apps asked to do that waits for the person's tap; then each app the person allowed, with a
 * switch per kind of access, how much it read, and one tap that cuts all of its access; then Atom's AI, with "Use Atom's AI" and the
 * cloud switch (D370, D418); then the newest reads by apps and AIs, and the whole activity log one tap away. Every grant can be turned
 * off here and every read is listed; the log never holds what was read. A request runs only after a second, deliberate tap: the dialog
 * shows what will happen, in words Engram wrote, and is kept out of screenshots.
 */
@Composable
fun AccessPage(
    state: PrivacyState,
    actions: PrivacyActions,
    onBack: (() -> Unit)?,
    ai: AiSettings,
    aiStatus: AiStatus,
    aiActions: AccessAiActions,
    onOpenActivity: () -> Unit,
) {
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var cutting by rememberSaveable { mutableStateOf<String?>(null) }
    // turning an app back on, or online AI on, gives lasting access: confirm it's you when opening Engram did not (D436)
    val gate = rememberOwnerGate(stringResource(R.string.grant_prompt_title))
    state.pending.firstOrNull { it.id == asking }?.let { p ->
        ConfirmRequestDialog(p, onConfirm = { asking = null; actions.confirm(p.id) }, onCancel = { asking = null })
    }
    state.linkApps.firstOrNull { it.packageName == cutting }?.let { app ->
        CalmConfirmDialog(
            title = stringResource(R.string.access_cut_title, app.packageName),
            text = stringResource(R.string.access_cut_body),
            confirmLabel = stringResource(R.string.access_cut),
            destructive = true,
            onConfirm = { cutting = null; actions.cutOff(app.packageName) },
            onDismiss = { cutting = null },
        )
    }
    LazyTitlePage(title = stringResource(R.string.settings_access), onBack = onBack) {
        loadFailedItem(state.failed, actions::retry)
        if (state.pending.isNotEmpty()) {
            item(key = "pending") {
                SettingsGroup(title = stringResource(R.string.privacy_pending), footer = stringResource(R.string.privacy_pending_body), first = !state.failed) {
                    for (p in state.pending) {
                        // the summary is built from the item or card by Engram, never from the asking app
                        TextRow(p.summary)
                        NoteRow(stringResource(R.string.privacy_pending_from, p.caller))
                        RowButtons {
                            SmallButton(stringResource(R.string.privacy_pending_confirm), onClick = { asking = p.id }, primary = true)
                            SmallButton(stringResource(R.string.privacy_pending_reject), onClick = { actions.reject(p.id) })
                        }
                    }
                }
            }
        }
        if (state.linkApps.isEmpty()) {
            item(key = "none") {
                SettingsGroup(title = stringResource(R.string.access_apps), first = state.pending.isEmpty() && !state.failed, footer = stringResource(R.string.access_apps_body)) {
                    TextRow(stringResource(R.string.privacy_apps_none))
                }
            }
        }
        state.linkApps.forEachIndexed { i, app ->
            item(key = "app-${app.packageName}") {
                val reads = state.callers.firstOrNull { it.actor == app.packageName }
                SettingsGroup(
                    title = if (i == 0) stringResource(R.string.access_apps) else null,
                    first = i == 0 && state.pending.isEmpty() && !state.failed,
                    footer = if (i == state.linkApps.lastIndex) stringResource(R.string.access_apps_body) else null,
                ) {
                    TextRow(app.packageName)
                    NoteRow(
                        if (reads == null) stringResource(R.string.access_never_read)
                        else pluralStringResource(R.plurals.audit_reads, reads.reads, reads.reads, reads.items),
                    )
                    for (c in app.classes) {
                        SwitchRow(
                            title = stringResource(classLabel(c.dataClass)), checked = c.enabled,
                            onCheckedChange = { on -> gate.grant(on) { actions.setLinkClass(app.packageName, c.dataClass, it) } },
                            summary = if (!c.enabled) stringResource(R.string.privacy_app_off) else null,
                        )
                    }
                    if (app.classes.any { it.enabled }) {
                        ArrowRow(title = stringResource(R.string.access_cut), destructive = true, onClick = { cutting = app.packageName })
                    }
                }
            }
        }
        item(key = "ai") {
            SettingsGroup(title = stringResource(R.string.access_ai), footer = stringResource(R.string.access_ai_body)) {
                val (title, body) = atomLine(ai, aiStatus)
                StatusRow(title, body, live = true)
                SwitchRow(title = stringResource(R.string.ai_use), checked = ai.on, onCheckedChange = aiActions::setUse)
                if (ai.on) {
                    SwitchRow(
                        title = stringResource(R.string.ai_allow_cloud), checked = ai.allowCloud,
                        onCheckedChange = { on -> gate.grant(on, aiActions::setAllowCloud) },
                        summary = stringResource(R.string.ai_allow_cloud_body),
                    )
                }
                ArrowRow(title = stringResource(R.string.settings_ai_reading), onClick = aiActions::openAiReading)
            }
        }
        item(key = "activity") {
            val rows = accessActivity(state.access)
            SettingsGroup(title = stringResource(R.string.access_recent), footer = stringResource(R.string.ui_only_on_phone)) {
                if (rows.isEmpty()) TextRow(stringResource(R.string.access_recent_none))
                for (e in rows) AuditRow(e)
                ArrowRow(title = stringResource(R.string.access_full_log), onClick = onOpenActivity)
            }
        }
    }
}

@Composable
private fun ConfirmRequestDialog(p: Confirmations.Pending, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        // no backup words here: like the screen under it, it follows "Hide Engram in screenshots" (D435)
        properties = DialogProperties(securePolicy = SecureFlagPolicy.Inherit),
        title = { Text(stringResource(R.string.privacy_pending_sure)) },
        text = {
            HardenDialogWindow()
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(p.summary, style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.privacy_pending_from, p.caller), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.privacy_pending_sure_body), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.privacy_pending_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun classLabel(c: String) = when (c) {
    DataClass.READ_GENERAL -> R.string.link_class_general
    DataClass.READ_PERSONAL -> R.string.link_class_personal
    DataClass.READ_SENSITIVE -> R.string.link_class_sensitive
    DataClass.WRITE -> R.string.link_class_write
    else -> R.string.link_class_cards
}
