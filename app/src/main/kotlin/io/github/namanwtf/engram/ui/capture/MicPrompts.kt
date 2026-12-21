package io.github.namanwtf.engram.ui.capture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.voice.MicPrompt
import io.github.namanwtf.engram.voice.VoiceNotes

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
        MicPrompt.DENIED -> CalmDialog(
            title = stringResource(R.string.mic_denied_title), text = stringResource(R.string.voice_mic_denied), onDismiss = voice::dismissPrompt,
            buttons = listOf(
                DialogButton(stringResource(R.string.action_not_now), voice::dismissPrompt),
                DialogButton(stringResource(R.string.action_try_again), { voice.dismissPrompt(); onAskPermission() }, primary = true),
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
