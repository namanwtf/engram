package io.github.namanwtf.engram.ui.item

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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.ui.capture.clock
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.CardRow
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.theme.Spacing
import io.github.namanwtf.engram.voice.SpeechStatus
import io.github.namanwtf.engram.voice.VoicePlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * A voice note, in one white card: play it (decrypted into memory only), read its transcript with where it came from, correct it, or
 * transcribe it now.
 */
@Composable
fun VoiceSection(d: ItemDetail, model: ItemActions) {
    val audio = d.item.attachments.firstOrNull { it.kind == "audio" } ?: return
    GroupCard {
        PlayerRow(audio.id, model)
        RowDivider()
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
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val label = stringResource(if (playing) R.string.voice_pause else R.string.voice_play)
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(colors.primary)
                .clickable(role = Role.Button) {
                    when {
                        playing -> { player.pause(); playing = false }
                        player.isLoaded -> { player.resume(); playing = true }
                        else -> scope.launch {
                            val bytes = model.audio(attachmentId)
                            failed = bytes == null || runCatching { player.play(bytes) }.isFailure
                            if (!failed) { duration = player.durationMs; playing = true }
                        }
                    }
                }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // a simple seek: drag to a place, the player jumps there when the finger lifts
            val seekLabel = stringResource(R.string.voice_seek)
            Slider(
                value = if (duration > 0) position.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                onValueChange = { seeking = true; position = it.toInt() },
                onValueChangeFinished = { player.seekTo(position); seeking = false },
                valueRange = 0f..maxOf(duration, 1).toFloat(),
                enabled = player.isLoaded && duration > 0,
                modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch).semantics { contentDescription = seekLabel },
            )
            Text(
                if (duration > 0) stringResource(R.string.voice_position, clock(position.toLong()), clock(duration.toLong())) else stringResource(R.string.kind_voice),
                fontSize = 13.sp, color = colors.onSurfaceVariantSummary,
            )
        }
    }
    if (failed) Text(stringResource(R.string.voice_play_failed), color = colors.error, fontSize = 14.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
}

@Composable
private fun TranscriptBlock(d: ItemDetail, model: ItemActions) {
    val item = d.item
    val progress by model.transcribing.collectAsStateWithLifecycle()
    val running = progress[item.id]
    var editing by remember(item.id) { mutableStateOf(false) }
    val t = d.transcript
    val canTranscribe = d.speech is SpeechStatus.Ready
    val colors = MiuixTheme.colorScheme

    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.transcript_title), fontSize = 13.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.semantics { heading() })
        when {
            t != null -> {
                if (item.text.isNotBlank()) SelectionContainer { Text(item.text, fontSize = 17.sp) }
                else Text(stringResource(R.string.transcript_empty), fontSize = 16.sp)
                Text(
                    if (t.userState == UserState.CORRECTED && t.modelId.isEmpty()) stringResource(R.string.transcript_written)
                    else if (t.userState == UserState.CORRECTED) stringResource(R.string.transcript_corrected, modelName(t.modelId))
                    else stringResource(R.string.transcript_source, modelName(t.modelId), languageNames(t.language), (t.confidence * 100).toInt()),
                    fontSize = 13.sp, color = colors.onSurfaceVariantSummary,
                )
            }
            running != null -> {
                Text(
                    if (running.total > 0) stringResource(R.string.transcript_running_part, running.done, running.total) else stringResource(R.string.transcript_running),
                    fontSize = 16.sp,
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            d.speech is SpeechStatus.NoModel -> Text(stringResource(R.string.transcript_no_model), fontSize = 16.sp)
            d.speech is SpeechStatus.NeedsAttention -> Text(stringResource(R.string.transcript_model_problem), fontSize = 16.sp, color = colors.error)
            d.speech is SpeechStatus.TooLittleMemory -> Text(stringResource(R.string.transcript_low_memory, d.speech.totalMb.toInt(), d.speech.neededMb.toInt()), fontSize = 16.sp)
            d.transcribeJob == "failed" -> Text(stringResource(R.string.transcript_failed), fontSize = 16.sp, color = colors.error)
            else -> Text(stringResource(R.string.transcript_waiting), fontSize = 16.sp)
        }
    }
    if (t != null) CardRow(stringResource(R.string.transcript_edit), onClick = { editing = true }, icon = Icons.Outlined.Edit, accent = true)
    // only where a model can run, and not over a text the person wrote themselves
    if (canTranscribe && running == null && t?.userState != UserState.CORRECTED && (t == null || d.transcribeJob == "failed")) {
        CardRow(stringResource(R.string.transcript_now), onClick = { model.transcribeNow(item.id) }, icon = Icons.Outlined.GraphicEq, accent = true)
    }
    if (editing) {
        TranscriptDialog(item.text, onSave = { model.correctTranscript(item.id, it); editing = false }, onDismiss = { editing = false })
    }
}

@Composable
private fun TranscriptDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    CalmDialog(
        title = stringResource(R.string.transcript_edit_title),
        onDismiss = onDismiss,
        buttons = listOf(DialogButton(stringResource(R.string.action_cancel), onDismiss), DialogButton(stringResource(R.string.action_save), { onSave(text) }, primary = true)),
    ) {
        CalmTextField(text, { text = it }, label = stringResource(R.string.transcript_edit_title), minLines = 4)
        Text(stringResource(R.string.transcript_edit_note), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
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
