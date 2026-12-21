package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CalmTypedConfirmDialog
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.dialogButtons
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.state.PrivacyState
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class ForgetDialog { NONE, PICK_SOURCE, EVERYTHING, DELETE_VAULT }

private val ForgettableSources = listOf(
    CaptureSource.MANUAL, CaptureSource.DAY_PAGE, CaptureSource.SHARE, CaptureSource.TILE, CaptureSource.SCREENSHOT, CaptureSource.CAMERA, CaptureSource.VOICE,
    CaptureSource.NOTIFICATION, CaptureSource.CALENDAR, CaptureSource.CLIPBOARD, CaptureSource.LINK, CaptureSource.IMPORT,
)

/**
 * Forget, the way out (plan screen 7, D224, D423): a whole source, the things kept between two days (its own page), everything, or the
 * memory itself. Single items and people are forgotten on their own
 * pages. The questions are the same as before, in calm dialogs: one tap to confirm for a source, the typed words for the rest.
 * [after]: what follows the rows (the offer to delete backups made before "forget everything", D134).
 */
@Composable
fun ForgetPage(
    state: PrivacyState, actions: PrivacyActions, onBack: (() -> Unit)?, onOpenDates: () -> Unit = {}, after: @Composable () -> Unit = {},
) {
    var dialog by rememberSaveable { mutableStateOf(ForgetDialog.NONE.name) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    val current = ForgetDialog.valueOf(dialog)

    LazyTitlePage(title = stringResource(R.string.settings_forget), onBack = onBack) {
        loadFailedItem(state.failed, actions::retry)
        if (state.compactionPending) {
            item(key = "compaction") {
                // honest about the limit: the rows are gone, but until the file is rewritten the old pages may still hold the text (encrypted)
                SettingsGroup(first = true) {
                    TextRow(stringResource(R.string.forget_compaction_pending), color = MiuixTheme.colorScheme.error, small = true)
                    ArrowRow(title = stringResource(R.string.forget_compact_now), onClick = actions::compactNow)
                }
            }
        }
        item(key = "source") {
            SettingsGroup(first = !state.compactionPending, footer = stringResource(R.string.forget_body)) {
                ArrowRow(title = stringResource(R.string.forget_source), onClick = { dialog = ForgetDialog.PICK_SOURCE.name })
                ArrowRow(title = stringResource(R.string.forget_dates), onClick = onOpenDates)
            }
        }
        item(key = "everything") {
            SettingsGroup {
                ArrowRow(title = stringResource(R.string.forget_everything), destructive = true, onClick = { dialog = ForgetDialog.EVERYTHING.name })
                ArrowRow(title = stringResource(R.string.forget_delete_vault), destructive = true, onClick = { dialog = ForgetDialog.DELETE_VAULT.name })
            }
        }
        item(key = "after") { after() }
    }

    val close = { dialog = ForgetDialog.NONE.name; source = null }
    when (current) {
        ForgetDialog.NONE -> Unit
        ForgetDialog.PICK_SOURCE -> {
            val picked = ForgettableSources.firstOrNull { it.wire == source }
            if (picked == null) SourcePicker(onPick = { source = it.wire }, onDismiss = close)
            else CalmConfirmDialog(
                title = stringResource(R.string.forget_source_title, stringResource(picked.labelRes())),
                text = stringResource(R.string.forget_source_body) +
                    if (picked in io.github.namanwtf.engram.core.store.Forgetter.SWITCHED_OFF_BY_FORGET) "\n\n" + stringResource(R.string.forget_source_switches_off) else "",
                confirmLabel = stringResource(R.string.action_forget),
                destructive = true,
                onConfirm = { actions.forgetSource(picked); close() },
                onDismiss = close,
            )
        }
        ForgetDialog.EVERYTHING -> CalmTypedConfirmDialog(
            title = stringResource(R.string.forget_everything_title),
            text = stringResource(R.string.forget_everything_body),
            phrase = stringResource(R.string.forget_everything_phrase),
            confirmLabel = stringResource(R.string.forget_everything),
            onConfirm = { actions.forgetEverything(); close() },
            onDismiss = close,
        )
        ForgetDialog.DELETE_VAULT -> CalmTypedConfirmDialog(
            title = stringResource(R.string.forget_delete_title),
            text = stringResource(R.string.forget_delete_body),
            phrase = stringResource(R.string.forget_delete_phrase),
            confirmLabel = stringResource(R.string.forget_delete_vault),
            onConfirm = { actions.deleteVault(); close() },
            onDismiss = close,
        )
    }
}

@Composable
private fun SourcePicker(onPick: (CaptureSource) -> Unit, onDismiss: () -> Unit) {
    CalmDialog(title = stringResource(R.string.forget_source), onDismiss = onDismiss, buttons = dialogButtons(confirmLabel = stringResource(R.string.action_cancel), onConfirm = onDismiss, onCancel = null)) {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(ForgettableSources, key = { it.wire }) { s ->
                ArrowRow(title = stringResource(s.labelRes()), icon = s.icon(), onClick = { onPick(s) })
            }
        }
    }
}
