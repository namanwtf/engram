package io.github.namanwtf.engram.ui.common

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.state.FlowStep
import io.github.namanwtf.engram.ui.state.SourceSwitches
import io.github.namanwtf.engram.ui.theme.Spacing

/** The words of each step, per source. */
private data class PromptText(@StringRes val title: Int, @StringRes val body: Int)

private fun explainText(source: CaptureSource, stage: Int) = when (source) {
    CaptureSource.NOTIFICATION -> PromptText(R.string.notif_explain_title, R.string.notif_explain_body)
    CaptureSource.CALENDAR -> PromptText(R.string.calendar_explain_title, R.string.calendar_explain_body)
    CaptureSource.CALL_LOG -> PromptText(R.string.calls_explain_title, R.string.calls_explain_body)
    CaptureSource.PLACES -> if (stage == SourceAccess.STAGE_BACKGROUND) PromptText(R.string.places_background_title, R.string.places_background_body)
        else PromptText(R.string.places_explain_title, R.string.places_explain_body)
    else -> PromptText(R.string.photo_explain_title, R.string.photo_explain_body)
}

private fun settingsText(source: CaptureSource) = when (source) {
    CaptureSource.CALENDAR -> PromptText(R.string.calendar_settings_title, R.string.calendar_settings_body)
    CaptureSource.CALL_LOG -> PromptText(R.string.calls_settings_title, R.string.calls_settings_body)
    CaptureSource.PLACES -> PromptText(R.string.places_settings_title, R.string.places_settings_body)
    else -> PromptText(R.string.photo_settings_title, R.string.photo_settings_body)
}

/**
 * The questions asked before a source that needs a system access is switched on: first why (in Engram's words), then Android's own
 * request or settings page, and then what the answer means: refused (try again), refused for good (where to allow it), or blocked by
 * Android's restricted settings for an app that did not come from a store (how to allow those, then try again). Drawn at the root so it
 * works the same in setup and on Privacy, and survives a rotation (the state is in [SourceSwitches], which outlives the Activity).
 */
@Composable
fun SourcePromptDialogs(switches: SourceSwitches) {
    val prompt by switches.prompt.collectAsStateWithLifecycle()
    val host = LocalEngramHost.current
    val p = prompt ?: return
    val source = p.source
    val cancel = @Composable { TextButton(onClick = switches::dismissPrompt, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } }
    when (p.step) {
        FlowStep.EXPLAIN -> {
            val t = explainText(source, p.stage)
            AlertDialog(
                onDismissRequest = switches::dismissPrompt,
                title = { Text(stringResource(t.title)) },
                text = { Text(stringResource(t.body), Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = {
                    TextButton(onClick = { host.onNeedsPermission(source) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_continue)) }
                },
                dismissButton = { TextButton(onClick = switches::dismissPrompt, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_not_now)) } },
            )
        }
        FlowStep.PERMANENTLY_DENIED -> {
            val t = settingsText(source)
            AlertDialog(
                onDismissRequest = switches::dismissPrompt,
                title = { Text(stringResource(t.title)) },
                text = { Text(stringResource(t.body), Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = {
                    TextButton(onClick = { host.perform(source, switches.openAppDetails(source)) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                        Text(stringResource(R.string.action_open_settings))
                    }
                },
                dismissButton = cancel,
            )
        }
        FlowStep.DENIED -> AlertDialog(
            onDismissRequest = switches::dismissPrompt,
            title = { Text(stringResource(R.string.notif_denied_title)) },
            text = { Text(stringResource(R.string.notif_denied_body)) },
            confirmButton = {
                TextButton(onClick = { host.perform(source, switches.retry(source)) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_try_again)) }
            },
            dismissButton = cancel,
        )
        FlowStep.NEEDS_RESTRICTED_SETTINGS -> AlertDialog(
            onDismissRequest = switches::dismissPrompt,
            title = { Text(stringResource(R.string.restricted_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    val calls = source == CaptureSource.CALL_LOG
                    Text(stringResource(if (calls) R.string.calls_restricted_body else R.string.restricted_body))
                    for (step in listOf(R.string.restricted_step_1, R.string.restricted_step_2, R.string.restricted_step_3, if (calls) R.string.calls_restricted_step_4 else R.string.restricted_step_4)) {
                        Text(stringResource(step), style = MaterialTheme.typography.bodyMedium)
                    }
                    FilledTonalButton(
                        onClick = { host.perform(source, switches.openAppDetails(source)) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch),
                    ) { Text(stringResource(R.string.action_open_app_info)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { host.perform(source, switches.retry(source)) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_try_again)) }
            },
            dismissButton = cancel,
        )
        FlowStep.REQUESTING, FlowStep.GRANTED -> Unit
    }
}
