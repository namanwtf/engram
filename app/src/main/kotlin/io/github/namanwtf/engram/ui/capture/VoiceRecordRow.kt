package io.github.namanwtf.engram.ui.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.theme.Spacing
import io.github.namanwtf.engram.voice.MicPrompt
import io.github.namanwtf.engram.voice.VoiceNotes
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The microphone: a button that starts a voice note, and while recording a red dot, the time so far out of ten minutes (read by
 * TalkBack when focused; a warning is announced a minute before the limit), the loudness, "Discard" (grey, red words: it throws the
 * recording away) and "Stop and save" (the accent). [onAskPermission] shows Android's microphone request; [onOpenSettings] opens the
 * app's settings page.
 */
@Composable
fun VoiceRecordRow(voice: VoiceNotes, onAskPermission: () -> Unit, onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    val state by voice.state.collectAsStateWithLifecycle()
    val saving by voice.saving.collectAsStateWithLifecycle()
    VoiceRecordContent(
        rec = state as? RecorderState.Recording, saving = saving, onToggle = voice::toggle, onDiscard = voice::discard, onStop = voice::stopAndSave,
        modifier = modifier,
    )
    MicPromptDialogs(voice, onAskPermission, onOpenSettings)
}

/** [VoiceRecordRow] without its recorder, so the screenshot tests can draw it. */
@Composable
fun VoiceRecordContent(
    rec: RecorderState.Recording?, saving: Boolean, onToggle: () -> Unit, onDiscard: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rec != null) {
            val recordingLabel = stringResource(R.string.voice_recording)
            val max = clock(VoiceFormat.MAX_SECONDS * 1000L)
            val spoken = stringResource(R.string.voice_elapsed, recordingLabel, clock(rec.elapsedMs), max)
            val nearLimit = rec.elapsedMs >= (VoiceFormat.MAX_SECONDS - 60) * 1000L
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.secondaryVariant).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(colors.error, CircleShape))
                    // announced once when recording starts (the words do not change); the clock below is read when it is focused
                    Text(recordingLabel, fontSize = 17.sp, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                    Text(
                        stringResource(R.string.voice_position, clock(rec.elapsedMs), max), fontSize = 17.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.semantics { contentDescription = spoken },
                    )
                }
                LinearProgressIndicator(progress = rec.level.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth().clearAndSetSemantics { })
                if (nearLimit) {
                    Text(stringResource(R.string.voice_near_limit), fontSize = 14.sp, color = colors.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onDiscard, modifier = Modifier.weight(1f).heightIn(min = 52.dp), cornerRadius = 26.dp, colors = ButtonDefaults.buttonColors()) {
                    Icon(Icons.Outlined.Delete, contentDescription = null, tint = colors.error, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.voice_discard), color = colors.error, fontSize = 16.sp, modifier = Modifier.padding(start = 6.dp))
                }
                Button(onClick = onStop, modifier = Modifier.weight(1f).heightIn(min = 52.dp), cornerRadius = 26.dp, colors = ButtonDefaults.buttonColorsPrimary()) {
                    Icon(Icons.Outlined.Stop, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.voice_stop), color = colors.onPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 6.dp))
                }
            }
        } else {
            // one big round microphone: the way into a voice note
            val label = stringResource(if (saving) R.string.voice_saving else R.string.voice_record)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(80.dp).clip(CircleShape).background(if (saving) colors.disabledPrimaryButton else colors.primary)
                        .clickable(enabled = !saving, role = Role.Button, onClick = onToggle).semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Outlined.Mic, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(36.dp)) }
                Text(label, fontSize = 16.sp, modifier = Modifier.clearAndSetSemantics { })
            }
        }
        Text(stringResource(R.string.voice_limit_note), fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
    }
}

/** Why Engram asks for the microphone (before Android asks), and where to allow it when Android will not ask again. */
@Composable
fun MicPromptDialogs(voice: VoiceNotes, onAskPermission: () -> Unit, onOpenSettings: () -> Unit) {
    val prompt by voice.prompt.collectAsStateWithLifecycle()
    when (prompt) {
        null -> Unit
        MicPrompt.EXPLAIN -> CalmDialog(
            title = stringResource(R.string.mic_explain_title), text = stringResource(R.string.mic_explain_body), onDismiss = voice::dismissPrompt,
            buttons = listOf(
                DialogButton(stringResource(R.string.action_not_now), voice::dismissPrompt),
                DialogButton(stringResource(R.string.action_continue), { voice.dismissPrompt(); onAskPermission() }, primary = true),
            ),
        )
        MicPrompt.SETTINGS -> CalmDialog(
            title = stringResource(R.string.mic_settings_title), text = stringResource(R.string.mic_settings_body), onDismiss = voice::dismissPrompt,
            buttons = listOf(
                DialogButton(stringResource(R.string.action_cancel), voice::dismissPrompt),
                DialogButton(stringResource(R.string.action_open_settings), { voice.dismissPrompt(); onOpenSettings() }, primary = true),
            ),
        )
    }
}

/** 75_000 -> "1:15". */
fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
}
