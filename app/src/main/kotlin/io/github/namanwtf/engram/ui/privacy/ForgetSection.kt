package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.ConfirmDialog
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.TypedConfirmDialog
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing

private enum class ForgetDialog { NONE, PICK_SOURCE, EVERYTHING, DELETE_VAULT }

private val ForgettableSources = listOf(
    CaptureSource.MANUAL, CaptureSource.DAY_PAGE, CaptureSource.SHARE, CaptureSource.TILE, CaptureSource.SCREENSHOT, CaptureSource.CAMERA, CaptureSource.VOICE,
    CaptureSource.NOTIFICATION, CaptureSource.CALENDAR, CaptureSource.CLIPBOARD, CaptureSource.LINK, CaptureSource.IMPORT,
)

/** The way out. Single items and people are forgotten on their own screens; here: a whole source, everything, or the vault itself. */
@Composable
fun ForgetSection(state: PrivacyState, model: PrivacyModel) {
    var dialog by rememberSaveable { mutableStateOf(ForgetDialog.NONE.name) }
    var source by remember { mutableStateOf<CaptureSource?>(null) }
    val current = ForgetDialog.valueOf(dialog)

    SectionHeader(stringResource(R.string.forget_section))
    Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(R.string.forget_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.compactionPending) {
            // honest about the limit: the rows are gone, but until the file is rewritten the old pages may still hold the text (encrypted)
            Text(stringResource(R.string.forget_compaction_pending), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = model::compactNow, Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.forget_compact_now)) }
        }
        OutlinedButton(onClick = { dialog = ForgetDialog.PICK_SOURCE.name }, Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.forget_source)) }
        OutlinedButton(onClick = { dialog = ForgetDialog.EVERYTHING.name }, Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) {
            Text(stringResource(R.string.forget_everything), color = MaterialTheme.colorScheme.error)
        }
        OutlinedButton(onClick = { dialog = ForgetDialog.DELETE_VAULT.name }, Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) {
            Text(stringResource(R.string.forget_delete_vault), color = MaterialTheme.colorScheme.error)
        }
    }

    val close = { dialog = ForgetDialog.NONE.name; source = null }
    when (current) {
        ForgetDialog.NONE -> Unit
        ForgetDialog.PICK_SOURCE -> {
            val picked = source
            if (picked == null) SourcePicker(onPick = { source = it }, onDismiss = close)
            else ConfirmDialog(
                title = stringResource(R.string.forget_source_title, stringResource(picked.labelRes())),
                text = stringResource(R.string.forget_source_body) +
                    if (picked in io.github.namanwtf.engram.core.store.Forgetter.SWITCHED_OFF_BY_FORGET) "\n\n" + stringResource(R.string.forget_source_switches_off) else "",
                confirmLabel = stringResource(R.string.action_forget),
                destructive = true,
                onConfirm = { model.forgetSource(picked); close() },
                onDismiss = close,
            )
        }
        ForgetDialog.EVERYTHING -> TypedConfirmDialog(
            title = stringResource(R.string.forget_everything_title),
            text = stringResource(R.string.forget_everything_body),
            phrase = stringResource(R.string.forget_everything_phrase),
            confirmLabel = stringResource(R.string.forget_everything),
            onConfirm = { model.forgetEverything(); close() },
            onDismiss = close,
        )
        ForgetDialog.DELETE_VAULT -> TypedConfirmDialog(
            title = stringResource(R.string.forget_delete_title),
            text = stringResource(R.string.forget_delete_body),
            phrase = stringResource(R.string.forget_delete_phrase),
            confirmLabel = stringResource(R.string.forget_delete_vault),
            onConfirm = { model.deleteVault(); close() },
            onDismiss = close,
        )
    }
}

@Composable
private fun SourcePicker(onPick: (CaptureSource) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.forget_source)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (s in ForgettableSources) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch).clickable(role = Role.Button) { onPick(s) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                    ) {
                        Icon(s.icon(), contentDescription = null, modifier = Modifier.size(24.dp))
                        Text(stringResource(s.labelRes()))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}
