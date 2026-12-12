package io.github.namanwtf.engram.ui.capture

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.state.CaptureMode
import io.github.namanwtf.engram.ui.state.CaptureModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** The big "Add" button's sheet (D102): Note, Voice or Picture, with an optional note next to a recording or a picture. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSheet(model: CaptureModel, onDismiss: () -> Unit) {
    val voice = model.voice
    // while recording, the sheet cannot be swiped or tapped away: the recording ends only with "Stop and save" or "Discard"
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !voice.recorder.isRecording })
    val host = LocalEngramHost.current
    val activity = LocalActivity.current
    val recording = voice.state.collectAsStateWithLifecycle().value is RecorderState.Recording
    val close = { if (!voice.recorder.isRecording) { model.reset(); onDismiss() } }
    // the microphone is used only while this sheet is on screen: if it goes away while recording (the app is left), the recording is
    // stopped and kept, never lost (a rotation does not stop it)
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) voice.stopAndSave() } }
    // a voice note that was saved closes the sheet
    val saving = voice.saving.collectAsStateWithLifecycle().value
    LaunchedEffect(saving, recording) { if (model.mode == CaptureMode.VOICE && saving) { model.reset(); onDismiss() } }

    ModalBottomSheet(onDismissRequest = close, sheetState = sheetState) {
        CaptureSheetContent(
            mode = model.mode,
            text = model.text,
            onText = { if (model.mode == CaptureMode.VOICE) model.setVoiceNote(it) else model.text = it },
            picture = model.picture,
            pictureFailed = model.pictureFailed,
            saving = model.saving,
            recording = recording,
            onChoose = { m ->
                model.choose(m)
                if (m == CaptureMode.PICTURE && model.picture == null) host.pickPicture()
            },
            onPickAgain = host::pickPicture,
            onSave = { model.save(onSaved = onDismiss) },
            onCancel = close,
            voiceRow = { VoiceRecordRow(voice, onAskPermission = { host.onNeedsPermission(CaptureSource.VOICE) }, onOpenSettings = host::openAppSettings) },
        )
    }
}

@Composable
fun CaptureSheetContent(
    mode: CaptureMode,
    text: String,
    onText: (String) -> Unit,
    picture: ImageBitmap?,
    pictureFailed: Boolean,
    saving: Boolean,
    recording: Boolean,
    onChoose: (CaptureMode) -> Unit,
    onPickAgain: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    voiceRow: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = Spacing.m).padding(bottom = Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Text(stringResource(R.string.capture_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Choice(Icons.Outlined.EditNote, R.string.capture_note_choice, mode == CaptureMode.NOTE, enabled = !recording, Modifier.weight(1f)) { onChoose(CaptureMode.NOTE) }
            Choice(Icons.Outlined.Mic, R.string.capture_voice_choice, mode == CaptureMode.VOICE, enabled = !recording, Modifier.weight(1f)) { onChoose(CaptureMode.VOICE) }
            Choice(Icons.Outlined.Image, R.string.capture_picture_choice, mode == CaptureMode.PICTURE, enabled = !recording, Modifier.weight(1f)) { onChoose(CaptureMode.PICTURE) }
        }
        when (mode) {
            CaptureMode.CHOOSE -> Text(stringResource(R.string.capture_choose_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CaptureMode.NOTE -> {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                NoteField(text, onText, R.string.capture_hint, minLines = 4, Modifier.focusRequester(focus))
                Buttons(onCancel, onSave, saveEnabled = text.isNotBlank() && !saving)
            }
            CaptureMode.VOICE -> {
                voiceRow()
                NoteField(text, onText, R.string.capture_optional_note, minLines = 1)
            }
            CaptureMode.PICTURE -> {
                when {
                    picture != null -> Image(
                        picture, contentDescription = stringResource(R.string.capture_picture_preview), contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(16.dp)),
                    )
                    pictureFailed -> Text(stringResource(R.string.capture_picture_failed), color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onPickAgain, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(if (picture == null) R.string.capture_pick else R.string.capture_pick_other))
                }
                NoteField(text, onText, R.string.capture_optional_note, minLines = 1)
                Buttons(onCancel, onSave, saveEnabled = picture != null && !saving)
            }
        }
    }
}

@Composable
private fun Choice(icon: ImageVector, label: Int, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        selected = selected,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.heightIn(min = 88.dp).semantics { role = Role.Tab },
    ) {
        Column(Modifier.padding(Spacing.m), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp), tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary)
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun NoteField(text: String, onText: (String) -> Unit, placeholder: Int, minLines: Int, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = text,
        onValueChange = onText,
        placeholder = { Text(stringResource(placeholder)) },
        minLines = minLines,
        maxLines = 10,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
    )
}

@Composable
private fun Buttons(onCancel: () -> Unit, onSave: () -> Unit, saveEnabled: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) }
        Button(onClick = onSave, enabled = saveEnabled, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_save)) }
    }
}
