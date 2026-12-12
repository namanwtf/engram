package io.github.namanwtf.engram.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.common.SecureWhileTypingWords
import io.github.namanwtf.engram.ui.state.OnboardingModel
import io.github.namanwtf.engram.ui.state.RestoreError
import io.github.namanwtf.engram.ui.theme.Spacing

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

    Text(stringResource(R.string.restore_title), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.restore_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.restore_sources_off), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.export_models_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.restore_calendar_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

    OutlinedButton(
        onClick = {
            app.allowSystemScreen()
            // a phone with no document picker (some stripped-down builds) gets a sentence, not a crash
            if (runCatching { picker.launch(arrayOf("*/*")) }.isFailure) { app.systemScreenClosed(); model.pickerUnavailable() }
        },
        enabled = !r.running,
        modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch),
    ) { Text(stringResource(if (r.file == null) R.string.restore_choose else R.string.restore_choose_other)) }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            when {
                r.file == null -> stringResource(R.string.restore_no_file)
                r.fileName != null -> stringResource(R.string.restore_file, r.fileName!!)
                else -> stringResource(R.string.restore_file_unnamed)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }

    OutlinedTextField(
        value = phrase,
        onValueChange = { phrase = it },
        label = { Text(stringResource(R.string.recovery_field)) },
        enabled = !r.running,
        isError = r.error == RestoreError.BAD_PHRASE || r.error == RestoreError.WRONG_PHRASE,
        minLines = 3,
        // a password-type keyboard does not learn or suggest the words
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )

    r.error?.let { e ->
        Text(
            stringResource(e.messageRes()),
            color = if (e == RestoreError.CANCELLED) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }

    if (r.running) {
        val p = r.progress
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s), modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(stringResource(if (p?.rebuilding == true) R.string.restore_phase_rebuild else R.string.restore_phase_read), style = MaterialTheme.typography.bodyMedium)
            val f = p?.fraction
            if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.restore_keep_open), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton(onClick = model::cancelRestore, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) }
    } else {
        Button(
            onClick = { model.startRestore(phrase) },
            enabled = r.file != null && phrase.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) { Text(stringResource(R.string.restore_start)) }
        TextButton(onClick = model::closeRestore, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_back)) }
    }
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
