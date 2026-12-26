package io.github.namanwtf.engram.ui.capture

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.tapOrHold
import io.github.namanwtf.engram.ui.state.CaptureMode
import io.github.namanwtf.engram.ui.state.CaptureModel
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The capture pill of the app (D290), opened by "+": a floating rounded bar at the bottom over the dimmed page, with the keyboard up
 * for a note, and a small "Picture" pill above it. Held "+" opens it recording (D291). The microphone is used only while the pill is on
 * screen: if it goes away while recording (the app is left), the recording is stopped and kept, never lost (a rotation does not stop
 * it). A voice note that was saved closes it; while recording, a tap on the dimmed page or back does not.
 */
@Composable
fun CapturePill(model: CaptureModel, onDismiss: () -> Unit, onMeeting: (() -> Unit)? = null) {
    val voice = model.voice
    val host = LocalEngramHost.current
    val activity = LocalActivity.current
    val state by voice.state.collectAsStateWithLifecycle()
    val saving by voice.saving.collectAsStateWithLifecycle()
    val rec = state as? RecorderState.Recording
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) voice.stopAndSave() } }
    LaunchedEffect(saving) { if (saving) { model.reset(); onDismiss() } }
    val close = { if (!voice.recorder.isRecording) { model.reset(); onDismiss() } }
    BackHandler(onBack = close)

    PillScrim(onDismiss = close) {
        CapturePillContent(
            text = model.text,
            onText = model::type,
            thumb = model.picture,
            onThumb = host::pickPicture,
            pictureFailed = model.pictureFailed,
            rec = rec,
            held = voice.isHeld,
            canSave = !model.saving && (if (model.mode == CaptureMode.PICTURE) model.picture != null else model.text.isNotBlank()),
            onSave = { if (voice.recorder.isRecording) voice.stopAndSave() else model.save(onSaved = onDismiss) },
            onMicTap = model::micTap,
            onMicHoldStart = model::micHoldStart,
            onMicHoldEnd = voice::holdEnd,
            onDiscard = voice::discard,
            onPicture = host::pickPicture,
            onMeeting = onMeeting?.let { open -> { model.reset(); onDismiss(); open() } },
            focus = !model.openedByHold,
            micEnabled = !saving,
        )
    }
    MicPromptDialogs(voice, onAskPermission = { host.onNeedsPermission(CaptureSource.VOICE) }, onOpenSettings = host::openAppSettings)
}

/**
 * The dimmed page under the pill ([scrim]; the quick note's window dims itself): a tap on it is [onDismiss] (a "Close" button to
 * TalkBack). [content] sits at the bottom, at most
 * 640 dp wide (an unfolded phone), clear of the keyboard and the system bars (the frame around the window, D260).
 */
@Composable
fun PillScrim(onDismiss: () -> Unit, modifier: Modifier = Modifier, scrim: Color = Color.Black.copy(alpha = 0.4f), content: @Composable BoxScope.() -> Unit) {
    val closeLabel = stringResource(R.string.pill_close)
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().background(scrim)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = closeLabel, role = Role.Button, onClick = onDismiss)
                .semantics { contentDescription = closeLabel },
        )
        Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp)) { content() }
    }
}

/**
 * The pill itself, without its microphone or model (the quick note and the screenshot tests draw it too). Left to right: the picture
 * ([thumb], a tap chooses another, [onThumb]; or the screenshot a note is for, named [thumbLabel], D320) or, while recording, "Discard"; the words ("Add a note…") or, while recording, a red dot,
 * "Recording" and the time; the microphone; and ✓. The microphone: a tap records until it is tapped again (or ✓), and press and hold
 * records while held, letting go saves (D291). [onPicture]: the small grey "Picture" pill above (only from the app's "+"). [focus]:
 * the keyboard comes up at once (opened for a note, not for a recording).
 */
@Composable
fun CapturePillContent(
    text: String,
    onText: (String) -> Unit,
    rec: RecorderState.Recording?,
    held: Boolean,
    canSave: Boolean,
    onSave: () -> Unit,
    onMicTap: () -> Unit,
    onMicHoldStart: () -> Unit,
    onMicHoldEnd: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
    thumb: ImageBitmap? = null,
    onThumb: (() -> Unit)? = null,
    thumbLabel: String? = null,
    pictureFailed: Boolean = false,
    onPicture: (() -> Unit)? = null,
    onMeeting: (() -> Unit)? = null,
    focus: Boolean = true,
    micEnabled: Boolean = true,
) {
    val colors = MiuixTheme.colorScheme
    val recording = rec != null
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onPicture != null && !recording && thumb == null) {
            PillChip(stringResource(R.string.pill_picture), icon = Icons.Outlined.Image, onPage = true, onClick = onPicture, action = true)
        }
        if (onMeeting != null && !recording && thumb == null) {
            PillChip(stringResource(R.string.meeting_entry), icon = Icons.Outlined.Groups, onPage = true, onClick = onMeeting, action = true)
        }
        if (pictureFailed && !recording) {
            Text(
                stringResource(R.string.capture_picture_failed), fontSize = 14.sp, color = Color.White,
                modifier = Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Row(
            Modifier.fillMaxWidth().shadow(8.dp, RoundedCornerShape(30.dp)).clip(RoundedCornerShape(30.dp)).background(colors.surfaceContainer)
                .heightIn(min = 64.dp).padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (rec != null) {
                RoundIcon(Icons.Outlined.Close, stringResource(R.string.pill_discard), onDiscard, tint = colors.error)
                RecordingLine(rec, held, Modifier.weight(1f))
            } else {
                if (thumb != null) {
                    val choose = thumbLabel ?: stringResource(R.string.pill_choose_another)
                    Image(
                        thumb, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                            .then(if (onThumb != null) Modifier.clickable(onClickLabel = choose, role = Role.Button, onClick = onThumb) else Modifier)
                            .semantics { contentDescription = choose },
                    )
                }
                NoteInput(text, onText, focus, Modifier.weight(1f))
            }
            MicButton(recording, micEnabled, onMicTap, onMicHoldStart, onMicHoldEnd)
            SaveCheck(enabled = canSave || recording, onSave = onSave, label = stringResource(if (recording) R.string.pill_stop else R.string.pill_save))
        }
    }
}

/** The words of the pill: one line that grows to five, "Add a note…" while empty. */
@Composable
private fun NoteInput(text: String, onText: (String) -> Unit, focus: Boolean, modifier: Modifier) {
    val colors = MiuixTheme.colorScheme
    val hint = stringResource(R.string.pill_hint)
    val requester = remember { FocusRequester() }
    LaunchedEffect(focus) { if (focus) runCatching { requester.requestFocus() } }
    BasicTextField(
        value = text,
        onValueChange = onText,
        textStyle = TextStyle(fontSize = 17.sp, color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        maxLines = 5,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = modifier.heightIn(min = Spacing.minTouch).focusRequester(requester).semantics { contentDescription = hint },
        decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) Text(hint, fontSize = 17.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.clearAndSetSemantics { })
                inner()
            }
        },
    )
}

/** While recording: a red dot, "Recording" (with "Let go to save" under it while held), and the time out of ten minutes. */
@Composable
private fun RecordingLine(rec: RecorderState.Recording, held: Boolean, modifier: Modifier) {
    val colors = MiuixTheme.colorScheme
    val recording = stringResource(R.string.voice_recording)
    val max = clock(VoiceFormat.MAX_SECONDS * 1000L)
    val nearLimit = rec.elapsedMs >= (VoiceFormat.MAX_SECONDS - 60) * 1000L
    Row(modifier.heightIn(min = Spacing.minTouch).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(10.dp).background(colors.error, CircleShape))
        Column(Modifier.weight(1f)) {
            // announced once when recording starts; a minute before the limit, that is announced too
            Text(recording, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (held && !nearLimit) {
                Text(stringResource(R.string.pill_release_to_save), fontSize = 12.sp, color = colors.onSurfaceVariantSummary, maxLines = 2)
            }
            if (nearLimit) {
                Text(stringResource(R.string.voice_near_limit), fontSize = 12.sp, color = colors.error, maxLines = 2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        Text(
            clock(rec.elapsedMs), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = if (nearLimit) colors.error else colors.onSurface,
            modifier = Modifier.semantics { contentDescription = "${clock(rec.elapsedMs)} / $max" },
        )
    }
}

/** The microphone: a tap starts (and, recording, stops and saves); press and hold records while held. 48 dp. */
@Composable
private fun MicButton(recording: Boolean, enabled: Boolean, onTap: () -> Unit, onHoldStart: () -> Unit, onHoldEnd: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val label = stringResource(if (recording) R.string.pill_stop else R.string.pill_record)
    Box(
        Modifier.size(Spacing.minTouch).clip(CircleShape).background(if (recording) colors.errorContainer else colors.secondaryVariant)
            .tapOrHold(label, enabled = enabled, onTap = onTap, onHoldStart = { if (!recording) onHoldStart() }, onHoldEnd = onHoldEnd)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (recording) Icons.Outlined.Stop else Icons.Outlined.Mic, contentDescription = null,
            tint = if (recording) colors.onErrorContainer else colors.onSecondaryVariant, modifier = Modifier.size(24.dp),
        )
    }
}

/** ✓: saves the words (or the picture with them), or stops and saves the recording. The accent, grey while there is nothing to save. */
@Composable
private fun SaveCheck(enabled: Boolean, onSave: () -> Unit, label: String) {
    val colors = MiuixTheme.colorScheme
    Box(
        Modifier.size(Spacing.minTouch).clip(CircleShape).background(if (enabled) colors.primary else colors.disabledPrimaryButton)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onSave)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.Check, contentDescription = null, tint = if (enabled) colors.onPrimary else colors.disabledOnPrimaryButton, modifier = Modifier.size(24.dp))
    }
}

/** A round 48 dp icon button inside the pill ("Discard"). */
@Composable
private fun RoundIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, tint: Color) {
    Box(
        Modifier.size(Spacing.minTouch).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp)) }
}
