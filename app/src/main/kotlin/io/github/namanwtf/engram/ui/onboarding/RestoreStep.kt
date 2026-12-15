package io.github.namanwtf.engram.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmPage
import io.github.namanwtf.engram.ui.common.CalmText
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.CalmTitle
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.LearnMoreRow
import io.github.namanwtf.engram.ui.common.MainButton
import io.github.namanwtf.engram.ui.common.QuietTextButton
import io.github.namanwtf.engram.ui.common.SecureWhileTypingWords
import io.github.namanwtf.engram.ui.state.OnboardingModel
import io.github.namanwtf.engram.ui.state.RestoreError
import io.github.namanwtf.engram.ui.state.RestoreState
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Restore an export into a new, empty memory: choose the file with the system picker (no storage permission), type its phrase, and
 * wait. The phrase is checked against the file before anything is made on the phone. The typed words are kept only in this
 * composition, never in saved state.
 */
@Composable
fun RestoreStep(model: OnboardingModel) {
    val r by model.restore.collectAsStateWithLifecycle()
    val app = LocalContext.current.engram
    var phrase by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> app.systemScreenClosed(); model.fileChosen(uri?.toString()) }

    BackHandler(enabled = !r.running) { model.closeRestore() }
    // the words are typed here: blank in screenshots and recents whatever the setting (D106)
    SecureWhileTypingWords()

    RestoreContent(
        r = r, phrase = phrase, onPhrase = { phrase = it },
        onChoose = {
            app.allowSystemScreen()
            // a phone with no document picker (some stripped-down builds) gets a sentence, not a crash
            if (runCatching { picker.launch(arrayOf("*/*")) }.isFailure) { app.systemScreenClosed(); model.pickerUnavailable() }
        },
        onStart = { model.startRestore(phrase) },
        onCancel = model::cancelRestore,
        onBack = model::closeRestore,
    )
}

/**
 * The restore page in the calm look of the first run (D229): what it does in one paragraph, the file and the words in one white card,
 * the line that every source starts off, and what else to know behind "Learn more". At the foot: what went wrong, the progress, and
 * one button.
 */
@Composable
fun RestoreContent(
    r: RestoreState,
    phrase: String,
    onPhrase: (String) -> Unit,
    onChoose: () -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val phraseError = r.error == RestoreError.BAD_PHRASE || r.error == RestoreError.WRONG_PHRASE
    CalmPage(
        badge = Icons.Outlined.SettingsBackupRestore,
        top = {
            CalmTitle(stringResource(R.string.restore_title))
            CalmText(stringResource(R.string.restore_body))
            GroupCard {
                ArrowRow(
                    title = stringResource(if (r.file == null) R.string.restore_choose else R.string.restore_choose_other),
                    onClick = onChoose, icon = Icons.Outlined.Description, enabled = !r.running,
                    summary = when {
                        r.file == null -> stringResource(R.string.restore_no_file)
                        r.fileName != null -> stringResource(R.string.restore_file, r.fileName)
                        else -> stringResource(R.string.restore_file_unnamed)
                    },
                )
                LearnMoreRow(
                    title = stringResource(R.string.restore_title),
                    body = stringResource(R.string.export_models_note) + "\n\n" + stringResource(R.string.restore_calendar_note),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // a white card around the grey field, so it stands out on the grey page
                GroupCard {
                    CalmTextField(
                        value = phrase, onValueChange = onPhrase, label = stringResource(R.string.recovery_field), enabled = !r.running,
                        minLines = 3, words = true, error = if (phraseError) stringResource(r.error!!.messageRes()) else null,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                Footnote(stringResource(R.string.restore_sources_off))
            }
        },
        bottom = {
            val e = r.error
            if (e != null && !phraseError) {
                CalmText(stringResource(e.messageRes()), color = if (e == RestoreError.CANCELLED) colors.onSurfaceVariantSummary else colors.error, live = true)
            }
            if (r.running) {
                val p = r.progress
                Column(
                    Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CalmText(stringResource(if (p?.rebuilding == true) R.string.restore_phase_rebuild else R.string.restore_phase_read), color = colors.onSurface)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), progress = p?.fraction)
                    Footnote(stringResource(R.string.restore_keep_open))
                }
                MainButton(stringResource(R.string.action_cancel), onCancel, primary = false)
            } else {
                MainButton(stringResource(R.string.restore_start), onStart, enabled = r.file != null && phrase.isNotBlank())
                QuietTextButton(stringResource(R.string.action_back), onBack)
            }
        },
    )
}

private fun RestoreError.messageRes(): Int = when (this) {
    RestoreError.BAD_PHRASE -> R.string.restore_err_bad_phrase
    RestoreError.WRONG_PHRASE -> R.string.restore_err_wrong_phrase
    RestoreError.NOT_AN_EXPORT -> R.string.restore_err_not_export
    RestoreError.UNSUPPORTED -> R.string.restore_err_unsupported
    RestoreError.OLDER -> R.string.restore_err_older
    RestoreError.DAMAGED -> R.string.restore_err_damaged
    RestoreError.TOO_LARGE -> R.string.restore_err_too_large
    RestoreError.UNREADABLE -> R.string.restore_err_unreadable
    RestoreError.NO_ROOM -> R.string.restore_err_no_room
    RestoreError.NO_PICKER -> R.string.restore_err_no_picker
    RestoreError.CANCELLED -> R.string.restore_err_cancelled
    RestoreError.FAILED -> R.string.restore_err_failed
}
