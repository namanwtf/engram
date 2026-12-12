package io.github.namanwtf.engram.ui.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.state.CaptureModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** Type a note, or record one, and keep it. Camera is added here when it exists. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSheet(model: CaptureModel, onDismiss: () -> Unit) {
    val voice = model.voice
    // while recording, the sheet cannot be swiped or tapped away: the recording ends only with "Stop and save" or "Discard"
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !voice.recorder.isRecording })
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val host = LocalEngramHost.current
    val activity = LocalActivity.current
    val recording = voice.state.collectAsStateWithLifecycle().value is RecorderState.Recording
    val close = { if (!voice.recorder.isRecording) onDismiss() }
    // the microphone is used only while this sheet is on screen: if it goes away while recording (the app is left), the recording is
    // stopped and kept, never lost (a rotation does not stop it)
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) voice.stopAndSave() } }

    ModalBottomSheet(onDismissRequest = close, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = Spacing.m).padding(bottom = Spacing.m),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(stringResource(R.string.capture_title), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = model.text,
                onValueChange = { model.text = it },
                placeholder = { Text(stringResource(R.string.capture_hint)) },
                minLines = 4,
                maxLines = 10,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).focusRequester(focus),
            )
            Text(stringResource(R.string.capture_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            VoiceRecordRow(model.voice, onAskPermission = { host.onNeedsPermission(CaptureSource.VOICE) }, onOpenSettings = host::openAppSettings)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = close, enabled = !recording, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) }
                Button(
                    onClick = { model.save(onSaved = onDismiss) },
                    enabled = model.text.isNotBlank() && !model.saving && !recording, // the recording is ended first, with Stop and save or Discard
                    modifier = Modifier.heightIn(min = Spacing.minTouch),
                ) { Text(stringResource(R.string.action_save)) }
            }
        }
    }
}
