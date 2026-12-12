package io.github.namanwtf.engram.ui.common

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.state.SourcePrompt
import io.github.namanwtf.engram.ui.state.SourceSwitches
import io.github.namanwtf.engram.ui.theme.Spacing
import androidx.compose.foundation.layout.heightIn

/**
 * The questions asked before a source that needs a system permission is switched on: first why (in Engram's words), then Android's own
 * request, and if Android will not ask again, where to allow it. Drawn at the root so it works the same in setup and on Privacy, and
 * survives a rotation (the state is in [SourceSwitches], which outlives the Activity).
 */
@Composable
fun SourcePromptDialogs(switches: SourceSwitches) {
    val prompt by switches.prompt.collectAsStateWithLifecycle()
    val host = LocalEngramHost.current
    when (val p = prompt) {
        null -> Unit
        is SourcePrompt.Explain -> AlertDialog(
            onDismissRequest = switches::dismissPrompt,
            title = { Text(stringResource(R.string.photo_explain_title)) },
            text = { Text(stringResource(R.string.photo_explain_body)) },
            confirmButton = {
                TextButton(onClick = { switches.dismissPrompt(); host.onNeedsPermission(p.source) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.action_continue))
                }
            },
            dismissButton = { TextButton(onClick = switches::dismissPrompt, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_not_now)) } },
        )
        is SourcePrompt.Settings -> AlertDialog(
            onDismissRequest = switches::dismissPrompt,
            title = { Text(stringResource(R.string.photo_settings_title)) },
            text = { Text(stringResource(R.string.photo_settings_body)) },
            confirmButton = {
                TextButton(onClick = { switches.dismissPrompt(); host.openAppSettings() }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.action_open_settings))
                }
            },
            dismissButton = { TextButton(onClick = switches::dismissPrompt, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
