package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.ui.capture.clock
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.theme.Spacing
import io.github.namanwtf.engram.voice.SpeechStatus
import io.github.namanwtf.engram.voice.VoicePlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A voice note: play it (decrypted into memory only), read its transcript with where it came from, correct it, or transcribe it now. */
@Composable
fun VoiceSection(d: ItemDetail, model: ItemActions) {
    val audio = d.item.attachments.firstOrNull { it.kind == "audio" } ?: return
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        PlayerRow(audio.id, model)
        TranscriptBlock(d, model)
    }
}

@Composable
private fun PlayerRow(attachmentId: String, model: ItemActions) {
    val player = remember { VoicePlayer() }
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var seeking by remember { mutableStateOf(false) }
    DisposableEffect(attachmentId) {
        player.onCompletion = { playing = false; position = 0 }
        onDispose { player.release() } // the decrypted bytes are zeroed with it
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause(); playing = false }
    LaunchedEffect(playing) {
        while (playing) { if (!seeking) position = player.positionMs; duration = player.durationMs; delay(250) }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(
            onClick = {
                when {
                    playing -> { player.pause(); playing = false }
                    player.isLoaded -> { player.resume(); playing = true }
                    else -> scope.launch {
                        val bytes = model.audio(attachmentId)
                        failed = bytes == null || runCatching { player.play(bytes) }.isFailure
                        if (!failed) { duration = player.durationMs; playing = true }
                    }
                }
            },
            modifier = Modifier.size(Spacing.minTouch),
        ) {
            Icon(
                if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                contentDescription = stringResource(if (playing) R.string.voice_pause else R.string.voice_play),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            // a simple seek: drag to a place, the player jumps there when the finger lifts
            val seekLabel = stringResource(R.string.voice_seek)
            Slider(
                value = if (duration > 0) position.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                onValueChange = { seeking = true; position = it.toInt() },
                onValueChangeFinished = { player.seekTo(position); seeking = false },
                valueRange = 0f..maxOf(duration, 1).toFloat(),
                enabled = player.isLoaded && duration > 0,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = seekLabel },
            )
            Text(
                if (duration > 0) stringResource(R.string.voice_position, clock(position.toLong()), clock(duration.toLong())) else stringResource(R.string.kind_voice),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (failed) Text(stringResource(R.string.voice_play_failed), Modifier.padding(horizontal = Spacing.m), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun TranscriptBlock(d: ItemDetail, model: ItemActions) {
    val item = d.item
    val progress by model.transcribing.collectAsStateWithLifecycle()
    val running = progress[item.id]
    var editing by remember(item.id) { mutableStateOf(false) }
    val t = d.transcript
    val canTranscribe = d.speech is SpeechStatus.Ready

    SectionHeader(stringResource(R.string.transcript_title))
    Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        when {
            t != null -> {
                if (item.text.isNotBlank()) SelectionContainer { Text(item.text, style = MaterialTheme.typography.bodyLarge) }
                else Text(stringResource(R.string.transcript_empty), style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (t.userState == UserState.CORRECTED && t.modelId.isEmpty()) stringResource(R.string.transcript_written)
                    else if (t.userState == UserState.CORRECTED) stringResource(R.string.transcript_corrected, modelName(t.modelId))
                    else stringResource(R.string.transcript_source, modelName(t.modelId), languageNames(t.language), (t.confidence * 100).toInt()),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { editing = true }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.transcript_edit), Modifier.padding(start = Spacing.xs))
                }
            }
            running != null -> {
                Text(
                    if (running.total > 0) stringResource(R.string.transcript_running_part, running.done, running.total) else stringResource(R.string.transcript_running),
                    style = MaterialTheme.typography.bodyLarge,
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            d.speech is SpeechStatus.NoModel -> Text(stringResource(R.string.transcript_no_model), style = MaterialTheme.typography.bodyLarge)
            d.speech is SpeechStatus.NeedsAttention -> Text(stringResource(R.string.transcript_model_problem), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
            d.speech is SpeechStatus.TooLittleMemory -> Text(
                stringResource(R.string.transcript_low_memory, d.speech.totalMb.toInt(), d.speech.neededMb.toInt()),
                style = MaterialTheme.typography.bodyLarge,
            )
            d.transcribeJob == "failed" -> Text(stringResource(R.string.transcript_failed), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
            else -> Text(stringResource(R.string.transcript_waiting), style = MaterialTheme.typography.bodyLarge)
        }
        // only where a model can run, and not over a text the person wrote themselves
        if (canTranscribe && running == null && t?.userState != UserState.CORRECTED && (t == null || d.transcribeJob == "failed")) {
            OutlinedButton(onClick = { model.transcribeNow(item.id) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.transcript_now)) }
        }
    }
    if (editing) {
        TranscriptDialog(item.text, onSave = { model.correctTranscript(item.id, it); editing = false }, onDismiss = { editing = false })
    }
}

@Composable
private fun TranscriptDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.transcript_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, minLines = 4, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.transcript_edit_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun modelName(id: String): String = when (id) {
    SpeechModels.BASE -> stringResource(R.string.speech_model_base)
    SpeechModels.TINY -> stringResource(R.string.speech_model_tiny)
    else -> id
}

@Composable
private fun languageNames(codes: String): String {
    val names = codes.split(',').filter { it.isNotBlank() }.map { code ->
        when (code) {
            "en" -> stringResource(R.string.language_en)
            "hi" -> stringResource(R.string.language_hi)
            else -> code
        }
    }
    return if (names.isEmpty()) stringResource(R.string.language_unknown) else names.joinToString(", ")
}
