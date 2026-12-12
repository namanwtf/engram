package io.github.namanwtf.engram.ui.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.ui.theme.Spacing
import io.github.namanwtf.engram.voice.MicPrompt
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.voice.VoiceNotes

/**
 * The microphone: a button that starts a voice note, and while recording a red dot, the time so far out of ten minutes (read by
 * TalkBack when focused; a warning is announced a minute before the limit), the loudness, "Discard" and "Stop and save". [onAskPermission] shows Android's microphone request; [onOpenSettings] opens the app's settings page.
 */
@Composable
fun VoiceRecordRow(voice: VoiceNotes, onAskPermission: () -> Unit, onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    val state by voice.state.collectAsStateWithLifecycle()
    val saving by voice.saving.collectAsStateWithLifecycle()
    val rec = state as? RecorderState.Recording

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (rec != null) {
            val recordingLabel = stringResource(R.string.voice_recording)
            val max = clock(VoiceFormat.MAX_SECONDS * 1000L)
            val spoken = stringResource(R.string.voice_elapsed, recordingLabel, clock(rec.elapsedMs), max)
            val nearLimit = rec.elapsedMs >= (VoiceFormat.MAX_SECONDS - 60) * 1000L
            Row(
                Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                // announced once when recording starts (the words do not change); the clock below is read when it is focused
                Text(recordingLabel, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Text(
                    stringResource(R.string.voice_position, clock(rec.elapsedMs), max),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { contentDescription = spoken },
                )
            }
            LinearProgressIndicator(progress = { rec.level.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().clearAndSetSemantics { })
            if (nearLimit) {
                Text(
                    stringResource(R.string.voice_near_limit),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = voice::discard, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Icon(Icons.Outlined.Delete, contentDescription = null)
                    Text(stringResource(R.string.voice_discard))
                }
                Button(
                    onClick = voice::stopAndSave,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.heightIn(min = Spacing.minTouch),
                ) {
                    Icon(Icons.Outlined.Stop, contentDescription = null)
                    Text(stringResource(R.string.voice_stop))
                }
            }
        } else {
            OutlinedButton(onClick = voice::toggle, enabled = !saving, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Icon(Icons.Outlined.Mic, contentDescription = null)
                Text(stringResource(if (saving) R.string.voice_saving else R.string.voice_record))
            }
        }
        Text(stringResource(R.string.voice_limit_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    MicPromptDialogs(voice, onAskPermission, onOpenSettings)
}

/** Why Engram asks for the microphone (before Android asks), and where to allow it when Android will not ask again. */
@Composable
fun MicPromptDialogs(voice: VoiceNotes, onAskPermission: () -> Unit, onOpenSettings: () -> Unit) {
    val prompt by voice.prompt.collectAsStateWithLifecycle()
    when (prompt) {
        null -> Unit
        MicPrompt.EXPLAIN -> AlertDialog(
            onDismissRequest = voice::dismissPrompt,
            title = { Text(stringResource(R.string.mic_explain_title)) },
            text = { Text(stringResource(R.string.mic_explain_body)) },
            confirmButton = {
                TextButton(onClick = { voice.dismissPrompt(); onAskPermission() }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_continue)) }
            },
            dismissButton = { TextButton(onClick = voice::dismissPrompt, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_not_now)) } },
        )
        MicPrompt.SETTINGS -> AlertDialog(
            onDismissRequest = voice::dismissPrompt,
            title = { Text(stringResource(R.string.mic_settings_title)) },
            text = { Text(stringResource(R.string.mic_settings_body)) },
            confirmButton = {
                TextButton(onClick = { voice.dismissPrompt(); onOpenSettings() }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_open_settings)) }
            },
            dismissButton = { TextButton(onClick = voice::dismissPrompt, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** 75_000 -> "1:15". */
fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
}
