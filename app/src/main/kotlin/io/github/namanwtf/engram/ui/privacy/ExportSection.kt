package io.github.namanwtf.engram.ui.privacy

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text as M3Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.export.ExportFormat
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.SecureDialog
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.lock.AuthOutcome
import io.github.namanwtf.engram.ui.lock.DeviceAuth
import io.github.namanwtf.engram.ui.lock.checkOwner
import io.github.namanwtf.engram.ui.state.AuthProblem
import io.github.namanwtf.engram.ui.state.ExportModel
import io.github.namanwtf.engram.ui.state.ExportStage
import io.github.namanwtf.engram.ui.state.PhraseProblem
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Export the whole memory to a file the person chooses, encrypted under their recovery phrase; and, when this memory is empty,
 * replace it by a restore. The honest limits are on screen: who can open the file, and that a later forget does not reach it.
 */
@Composable
fun ExportSection(export: ExportModel, state: PrivacyState, privacy: PrivacyModel, auth: DeviceAuth?) {
    val stage by export.stage.collectAsStateWithLifecycle()
    val restoreAuth by privacy.restoreAuth.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val promptTitle = stringResource(R.string.export_auth_title)
    val promptSubtitle = stringResource(R.string.export_auth_subtitle)
    val restoreTitle = stringResource(R.string.restore_privacy_auth_title)
    val restoreSubtitle = stringResource(R.string.restore_privacy_auth_subtitle)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.MIME)) { uri -> context.engram.systemScreenClosed(); export.onTarget(uri) }
    // the grace of D95 is armed only for screens that stop Engram: the screen-lock confirmation and the file picker, not the biometric prompt
    val beforeSystemScreen = { context.engram.allowSystemScreen() }

    LaunchedEffect(stage) {
        when (stage) {
            ExportStage.Authenticating -> if (export.claimAuth()) {
                // a phone with no screen lock has nobody to ask (decisions D20); with a lock and no prompt to show, the check fails
                auth.checkOwner(context, promptTitle, promptSubtitle, beforeSystemScreen, proceed = export::onAuthenticated) {
                    export.onAuthFailed(AuthProblem.UNAVAILABLE)
                }
            }
            ExportStage.ChooseFile -> if (export.claimPicker()) {
                beforeSystemScreen()
                // a phone with no document picker gets a sentence, not a crash
                if (runCatching { picker.launch(export.suggestedName()) }.isFailure) { context.engram.systemScreenClosed(); export.pickerUnavailable() }
            }
            else -> Unit
        }
    }
    LaunchedEffect(restoreAuth) {
        if (restoreAuth && privacy.claimRestoreAuth()) {
            auth.checkOwner(context, restoreTitle, restoreSubtitle, beforeSystemScreen, proceed = { privacy.onRestoreAuth(true, null) }) {
                privacy.onRestoreAuth(false, AuthProblem.UNAVAILABLE)
            }
        }
    }

    ExportContent(
        stage = stage, loaded = state.loaded, empty = state.loaded && state.itemCount == 0L, restoreAsking = restoreAuth,
        onExport = export::start, onCancel = export::cancel, onDismiss = export::dismiss, onRestore = privacy::askReplaceEmptyByRestore,
    )

    if (stage is ExportStage.Phrase) PhraseDialog(stage as ExportStage.Phrase, export)
}

/**
 * Export, and restore while this memory is empty: the part that draws, without the prompts and pickers (D226). The honest limits stay
 * in words: that a later forget does not reach an export, who can open the file, and that models are not in it.
 */
@Composable
fun ExportContent(
    stage: ExportStage,
    loaded: Boolean,
    empty: Boolean,
    restoreAsking: Boolean,
    onExport: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onRestore: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    // restore: only into an empty memory (decisions D92), so it is shown only while this memory is empty
    var confirm by rememberSaveable { mutableStateOf(false) }
    Column {
        SettingsGroup(
            title = stringResource(R.string.export_section),
            footer = stringResource(R.string.export_body) + "\n\n" + stringResource(R.string.export_models_note),
        ) {
            TextRow(stringResource(R.string.export_forget_note), small = true)
            when (val s = stage) {
                is ExportStage.Writing -> {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                        Text(stringResource(if (s.checking) R.string.export_checking else R.string.export_writing, (s.fraction * 100).toInt()), fontSize = 16.sp, color = colors.onSurface)
                        LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        Text(stringResource(R.string.export_keep_open), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                    }
                    ArrowRow(title = stringResource(R.string.action_cancel), onClick = onCancel)
                }
                is ExportStage.Done -> {
                    TextRow(
                        pluralStringResource(R.plurals.export_done, s.items.toInt(), s.items.toInt()) + " " +
                            pluralStringResource(R.plurals.export_done_files, s.files.toInt(), s.files.toInt()) + " " + stringResource(R.string.export_checked),
                        live = true,
                    )
                    ArrowRow(title = stringResource(R.string.action_close), onClick = onDismiss)
                }
                is ExportStage.Failed -> {
                    TextRow(stringResource(s.message), color = colors.error, live = true)
                    ArrowRow(title = stringResource(R.string.action_close), onClick = onDismiss)
                }
                else -> ArrowRow(title = stringResource(R.string.export_start), onClick = onExport, enabled = stage == ExportStage.Idle && loaded)
            }
        }
        if (empty) {
            SettingsGroup(title = stringResource(R.string.restore_section), footer = stringResource(R.string.restore_privacy_body)) {
                ArrowRow(
                    title = stringResource(R.string.restore_privacy_start), onClick = { confirm = true },
                    enabled = !restoreAsking && (stage == ExportStage.Idle || stage is ExportStage.Done || stage is ExportStage.Failed),
                )
            }
        }
    }
    if (confirm) CalmConfirmDialog(
        title = stringResource(R.string.restore_privacy_title),
        text = stringResource(R.string.restore_privacy_confirm),
        confirmLabel = stringResource(R.string.restore_privacy_go),
        destructive = true,
        onConfirm = { confirm = false; onRestore() },
        onDismiss = { confirm = false },
    )
}

/** The 17 words, typed again: they key the file, and they are checked against this memory before anything is written. */
@Composable
private fun PhraseDialog(stage: ExportStage.Phrase, export: ExportModel) {
    // kept only in this composition: never in saved state
    var phrase by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!stage.checking) export.cancel() },
        // the words are typed here: blank in screenshots whatever the setting (D106)
        properties = SecureDialog,
        title = { M3Text(stringResource(R.string.export_phrase_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                M3Text(stringResource(R.string.export_phrase_body))
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it },
                    label = { M3Text(stringResource(R.string.recovery_field)) },
                    isError = stage.problem != null,
                    supportingText = {
                        when (stage.problem) {
                            PhraseProblem.NOT_A_PHRASE -> M3Text(stringResource(R.string.export_phrase_malformed))
                            PhraseProblem.NOT_THIS_MEMORY -> M3Text(stringResource(R.string.export_phrase_wrong))
                            null -> Unit
                        }
                    },
                    minLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { export.submitPhrase(phrase) }, enabled = phrase.isNotBlank() && !stage.checking, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                M3Text(stringResource(R.string.export_phrase_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = export::cancel, enabled = !stage.checking, modifier = Modifier.heightIn(min = Spacing.minTouch)) { M3Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** The answer of the screen-lock check, when it was asked for an export. */
fun onExportAuth(export: ExportModel, outcome: AuthOutcome) = when (outcome) {
    AuthOutcome.Success -> export.onAuthenticated()
    AuthOutcome.Cancelled -> export.onAuthFailed(null)
    is AuthOutcome.Failed -> export.onAuthFailed(outcome.problem)
}
