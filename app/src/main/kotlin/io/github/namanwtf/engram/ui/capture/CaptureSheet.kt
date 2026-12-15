package io.github.namanwtf.engram.ui.capture

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.LinkPill
import io.github.namanwtf.engram.ui.common.PageIconButton
import io.github.namanwtf.engram.ui.state.CaptureMode
import io.github.namanwtf.engram.ui.state.CaptureModel
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowBottomSheet

/**
 * The "+" button's sheet (D102, D212): a miuix bottom sheet with Note, Voice or Picture, a large field to write in, and an optional note
 * next to a recording or a picture. While recording, it cannot be dragged or backed away: the recording ends only with "Stop and save"
 * or "Discard" (leaving the app stops and keeps it).
 */
@Composable
fun CaptureSheet(model: CaptureModel, onDismiss: () -> Unit) {
    val voice = model.voice
    val host = LocalEngramHost.current
    val activity = LocalActivity.current
    val recording = voice.state.collectAsStateWithLifecycle().value is RecorderState.Recording
    var show by remember { mutableStateOf(true) }
    val close = { if (!voice.recorder.isRecording) show = false }
    // the microphone is used only while this sheet is on screen: if it goes away while recording (the app is left), the recording is
    // stopped and kept, never lost (a rotation does not stop it)
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) voice.stopAndSave() } }
    // a voice note that was saved closes the sheet
    val saving = voice.saving.collectAsStateWithLifecycle().value
    LaunchedEffect(saving, recording) { if (model.mode == CaptureMode.VOICE && saving) { model.reset(); onDismiss() } }

    WindowBottomSheet(
        show = show,
        onDismissRequest = close,
        onDismissFinished = { model.reset(); onDismiss() },
        allowDismiss = !recording,
    ) {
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
            modifier = Modifier.navigationBarsPadding(),
        )
    }
}

/**
 * What the capture sheet shows, without the sheet (the screenshot tests draw it): a header with close, the title and "Save", the three
 * choices as soft tiles, and below them the large field to write in (a note), the microphone (voice), or the picture with its note.
 */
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
    modifier: Modifier = Modifier,
) {
    val canSave = when (mode) {
        CaptureMode.NOTE -> text.isNotBlank() && !saving
        CaptureMode.PICTURE -> picture != null && !saving
        else -> false
    }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        SheetHeader(
            title = stringResource(R.string.capture_title),
            onCancel = if (recording) null else onCancel,
            save = if (mode == CaptureMode.NOTE || mode == CaptureMode.PICTURE) ({ SaveButton(onSave, canSave) }) else null,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Choice(Icons.Outlined.EditNote, R.string.capture_note_choice, mode == CaptureMode.NOTE, enabled = !recording, Modifier.weight(1f)) { onChoose(CaptureMode.NOTE) }
            Choice(Icons.Outlined.Mic, R.string.capture_voice_choice, mode == CaptureMode.VOICE, enabled = !recording, Modifier.weight(1f)) { onChoose(CaptureMode.VOICE) }
            Choice(Icons.Outlined.Image, R.string.capture_picture_choice, mode == CaptureMode.PICTURE, enabled = !recording, Modifier.weight(1f)) { onChoose(CaptureMode.PICTURE) }
        }
        when (mode) {
            CaptureMode.CHOOSE -> Text(
                stringResource(R.string.capture_choose_hint), fontSize = 16.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s),
            )
            CaptureMode.NOTE -> {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                NoteField(text, onText, R.string.capture_hint, minLines = 5, large = true, modifier = Modifier.focusRequester(focus))
            }
            CaptureMode.VOICE -> {
                voiceRow()
                NoteField(text, onText, R.string.capture_optional_note, minLines = 1)
            }
            CaptureMode.PICTURE -> {
                when {
                    picture != null -> Box(Modifier.fillMaxWidth()) {
                        Image(
                            picture, contentDescription = stringResource(R.string.capture_picture_preview), contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(20.dp)),
                        )
                        // "Choose another" sits on the picture, as a small pill at its foot
                        LinkPill(
                            stringResource(R.string.capture_pick_other), onClick = onPickAgain, icon = Icons.Outlined.PhotoLibrary,
                            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                        )
                    }
                    else -> {
                        if (pictureFailed) Text(stringResource(R.string.capture_picture_failed), color = MiuixTheme.colorScheme.error, fontSize = 15.sp)
                        Button(onClick = onPickAgain, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), cornerRadius = 26.dp, colors = ButtonDefaults.buttonColors()) {
                            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, tint = MiuixTheme.colorScheme.onSecondaryVariant, modifier = Modifier.size(20.dp))
                            Text(stringResource(R.string.capture_pick), fontSize = 16.sp, color = MiuixTheme.colorScheme.onSecondaryVariant, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
                NoteField(text, onText, R.string.capture_optional_note, minLines = 2, large = true)
            }
        }
    }
}

/**
 * The top of a capture sheet: a round close button ([onCancel]; left out while it may not close), the [title] in the middle, and the
 * [save] button on the right.
 */
@Composable
fun SheetHeader(title: String, onCancel: (() -> Unit)?, save: (@Composable () -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(Spacing.minTouch)) {
            if (onCancel != null) PageIconButton(Icons.Outlined.Close, stringResource(R.string.action_cancel), onCancel)
        }
        Text(
            title, fontSize = 18.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
        )
        if (save != null) save() else Spacer(Modifier.size(Spacing.minTouch))
    }
}

/** "Save": a small accent pill, grey until there is something to save. */
@Composable
fun SaveButton(onSave: () -> Unit, enabled: Boolean) {
    Button(
        onClick = onSave, enabled = enabled, cornerRadius = 22.dp, minHeight = Spacing.minTouch,
        colors = ButtonDefaults.buttonColorsPrimary(), insideMargin = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp),
    ) {
        Text(
            stringResource(R.string.action_save), fontSize = 16.sp, fontWeight = FontWeight.Medium,
            color = if (enabled) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.disabledOnPrimaryButton,
        )
    }
}

/** One of Note, Voice and Picture: a soft grey tile, pale blue with the accent when chosen; a tab to TalkBack. */
@Composable
private fun Choice(icon: ImageVector, label: Int, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val tint = if (selected) colors.onTertiaryContainer else colors.onSurfaceSecondary
    Column(
        modifier.heightIn(min = 76.dp).clip(RoundedCornerShape(20.dp)).background(if (selected) colors.tertiaryContainer else colors.secondaryVariant)
            .selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = onClick).padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
        Text(stringResource(label), fontSize = 15.sp, color = tint, fontWeight = if (selected) FontWeight.Medium else null, textAlign = TextAlign.Center)
    }
}

/** The field to write in: large words for a note, a smaller field for the optional note under a recording or a picture. */
@Composable
fun NoteField(text: String, onText: (String) -> Unit, placeholder: Int, minLines: Int, modifier: Modifier = Modifier, large: Boolean = false) {
    CalmTextField(
        value = text, onValueChange = onText, label = stringResource(placeholder), minLines = minLines, maxLines = 10, large = large,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = modifier,
    )
}
