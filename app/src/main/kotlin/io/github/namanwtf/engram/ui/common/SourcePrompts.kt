package io.github.namanwtf.engram.ui.common

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.PastShotsRule
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.state.FlowStep
import io.github.namanwtf.engram.ui.state.SourcePrompt
import io.github.namanwtf.engram.ui.state.SourceSwitches
import top.yukonga.miuix.kmp.theme.MiuixTheme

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

/** Refused in Android's dialog, which would ask again (D434): what stays off, and that "Try again" asks once more. */
private fun deniedText(source: CaptureSource, stage: Int) = when (source) {
    CaptureSource.NOTIFICATION -> PromptText(R.string.notif_denied_title, R.string.notif_denied_body)
    CaptureSource.CALENDAR -> PromptText(R.string.calendar_denied_title, R.string.calendar_denied_body)
    CaptureSource.CALL_LOG -> PromptText(R.string.calls_denied_title, R.string.calls_denied_body)
    CaptureSource.PLACES -> if (stage == SourceAccess.STAGE_BACKGROUND) PromptText(R.string.places_background_denied_title, R.string.places_background_denied_body)
        else PromptText(R.string.places_denied_title, R.string.places_denied_body)
    else -> PromptText(R.string.photo_denied_title, R.string.photo_denied_body)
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
    SourcePromptDialog(
        p,
        onDismiss = switches::dismissPrompt,
        onContinue = { host.onNeedsPermission(source) },
        onOpenAppDetails = { host.perform(source, switches.openAppDetails(source)) },
        onRetry = { host.perform(source, switches.retry(source)) },
    )
}

/**
 * The offer, made once, to bring in the screenshots that were already on the phone when Engram started keeping them (D417). Any way
 * out but "Bring them in" is a no: it is not offered again. Drawn only over the open memory.
 */
@Composable
fun PastScreenshotsOffer(switches: SourceSwitches) {
    val count by switches.pastOffer.collectAsStateWithLifecycle()
    PastScreenshotsDialog(count ?: return, onAnswer = switches::answerPastOffer)
}

/** [PastScreenshotsOffer] drawn from the count alone (and so in the screenshots). */
@Composable
internal fun PastScreenshotsDialog(count: Int, onAnswer: (bringIn: Boolean) -> Unit) {
    CalmDialog(
        title = stringResource(R.string.past_shots_title),
        onDismiss = { onAnswer(false) },
        buttons = listOf(
            DialogButton(stringResource(R.string.past_shots_no), { onAnswer(false) }),
            DialogButton(stringResource(R.string.past_shots_yes), { onAnswer(true) }, primary = true),
        ),
    ) { DialogText(pluralStringResource(R.plurals.past_shots_body, count, count, PastShotsRule.DAYS)) }
}

/** One step of [SourcePromptDialogs], drawn from [p] alone (and so in the screenshots). Every way out but a button is [onDismiss]. */
@Composable
internal fun SourcePromptDialog(p: SourcePrompt, onDismiss: () -> Unit, onContinue: () -> Unit, onOpenAppDetails: () -> Unit, onRetry: () -> Unit) {
    val source = p.source
    val cancel = DialogButton(stringResource(R.string.action_cancel), onDismiss)
    val tryAgain = DialogButton(stringResource(R.string.action_try_again), onRetry, primary = true)
    when (p.step) {
        FlowStep.EXPLAIN -> {
            val t = explainText(source, p.stage)
            CalmDialog(
                title = stringResource(t.title),
                onDismiss = onDismiss,
                buttons = listOf(
                    DialogButton(stringResource(R.string.action_not_now), onDismiss),
                    DialogButton(stringResource(R.string.action_continue), onContinue, primary = true),
                ),
            ) { DialogText(stringResource(t.body)) }
        }
        FlowStep.PERMANENTLY_DENIED -> {
            val t = settingsText(source)
            CalmDialog(
                title = stringResource(t.title),
                onDismiss = onDismiss,
                buttons = listOf(cancel, DialogButton(stringResource(R.string.action_open_settings), onOpenAppDetails, primary = true)),
            ) { DialogText(stringResource(t.body)) }
        }
        FlowStep.DENIED -> {
            val t = deniedText(source, p.stage)
            CalmDialog(
                title = stringResource(t.title),
                onDismiss = onDismiss,
                buttons = listOf(DialogButton(stringResource(R.string.action_not_now), onDismiss), tryAgain),
            ) { DialogText(stringResource(t.body)) }
        }
        FlowStep.NEEDS_RESTRICTED_SETTINGS -> CalmDialog(
            title = stringResource(R.string.restricted_title),
            onDismiss = onDismiss,
            // "Open app info" is the step to take first, "Try again" the one after it: stacked in that order, then Cancel
            buttons = listOf(
                DialogButton(stringResource(R.string.action_open_app_info), onOpenAppDetails, primary = true),
                DialogButton(stringResource(R.string.action_try_again), onRetry),
                cancel,
            ),
        ) {
            val calls = source == CaptureSource.CALL_LOG
            DialogText(stringResource(if (calls) R.string.calls_restricted_body else R.string.restricted_body))
            for (step in listOf(R.string.restricted_step_1, R.string.restricted_step_2, R.string.restricted_step_3, if (calls) R.string.calls_restricted_step_4 else R.string.restricted_step_4)) {
                DialogText(stringResource(step), color = MiuixTheme.colorScheme.onSurface)
            }
        }
        FlowStep.REQUESTING, FlowStep.GRANTED -> Unit
    }
}
