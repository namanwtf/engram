package io.github.namanwtf.engram.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiTask
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.shell.copy
import io.github.namanwtf.engram.ui.state.AiOrigin
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * What Home shows of AI from Atom: whether Ask is offered (the setting is on) and the Ask result. [workQuestion]: the cloud is chosen and
 * the company allows work there, so Ask offers "Work question" (D174).
 */
data class HomeAi(val on: Boolean = false, val ask: AiRun? = null, val workQuestion: Boolean = false)

/** The words for what went wrong; [personalHeld]: what matched was someone else's message and that switch is off. */
@StringRes
fun aiErrorRes(error: AiError, personalHeld: Boolean = false): Int = when (error.kind) {
    AiErrorKind.NOT_ALLOWED -> R.string.ai_err_not_allowed
    AiErrorKind.APPROVAL_REQUIRED -> R.string.ai_err_approval
    AiErrorKind.TOO_LARGE -> R.string.ai_err_too_large
    AiErrorKind.BUSY -> R.string.ai_err_busy
    AiErrorKind.NOT_AVAILABLE -> R.string.ai_err_not_available
    AiErrorKind.CLOUD_REFUSED -> R.string.ai_err_cloud_refused
    AiErrorKind.TIMEOUT, AiErrorKind.DEADLINE -> R.string.ai_err_timeout
    AiErrorKind.USER_DISABLED -> R.string.ai_err_user_disabled
    AiErrorKind.PRIVACY_BROKEN -> R.string.ai_err_privacy
    AiErrorKind.NOTHING_TO_SEND, AiErrorKind.OFF -> if (personalHeld) R.string.ai_err_nothing_personal else R.string.ai_err_nothing
    AiErrorKind.NOT_INSTALLED -> R.string.ai_status_not_installed
    AiErrorKind.NO_AI -> R.string.ai_status_no_ai
    AiErrorKind.CERT_MISMATCH -> R.string.ai_status_cert
    AiErrorKind.UNVERIFIED -> R.string.ai_status_unverified
    AiErrorKind.FAILED, AiErrorKind.BAD_RESPONSE, AiErrorKind.BIND_FAILED, AiErrorKind.GONE -> R.string.ai_err_failed
    AiErrorKind.NOT_LOGGED -> R.string.ai_err_not_logged
    AiErrorKind.LOCKED -> R.string.ai_err_locked
    AiErrorKind.FORGOTTEN -> R.string.ai_err_forgotten
    AiErrorKind.CHANGED -> R.string.ai_err_changed
}

/** "Answered by Gemma on this phone" / "... in the cloud, through Atom". */
@Composable
fun answeredBy(run: AiRun.Done): String {
    val model = run.answer.model.ifBlank { stringResource(R.string.ai_atom) }
    return stringResource(if (run.answer.where == AiWhere.CLOUD) R.string.ai_by_cloud else R.string.ai_by_on_device, model)
}

/**
 * The Ask result under the search field. The answer is plain text (selectable, never a link that opens by itself), the items it cites
 * are chips that open them, and nothing is kept unless the person taps Save.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AskPanel(run: AiRun, actions: HomeActions) {
    val context = LocalContext.current
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.ai_answer_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            (run.origin as? AiOrigin.Ask)?.let {
                Text(stringResource(R.string.ai_you_asked, it.question), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            AiRunBody(run, actions)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.End)) {
                when (run) {
                    is AiRun.Working -> TextButton(onClick = actions::stopAi, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.ai_stop)) }
                    is AiRun.Done -> {
                        TextButton(onClick = { copy(context, run.answer.text); actions.copied() }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_copy)) }
                        TextButton(onClick = actions::saveAsk, enabled = !run.saved, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                            Text(stringResource(if (run.saved) R.string.ai_saved else R.string.action_save))
                        }
                        TextButton(onClick = actions::closeAsk, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_close)) }
                    }
                    is AiRun.Failed -> TextButton(onClick = actions::closeAsk, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_close)) }
                }
            }
        }
    }
}

/** The part of a result both the Ask panel and the card dialog show: progress, the text with its sources, or what went wrong. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AiRunBody(run: AiRun, actions: HomeActions) {
    when (run) {
        is AiRun.Working -> {
            val label = stringResource(if (run.task == AiTask.ANSWER) R.string.ai_asking else R.string.ai_writing)
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        is AiRun.Done -> {
            // text only: no markup is read, no link is made clickable, nothing in it is acted on
            SelectionContainer { Text(run.answer.text, style = MaterialTheme.typography.bodyLarge) }
            Text(answeredBy(run), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (run.sources.isNotEmpty()) SourceChips(run.sources, actions::openItem)
        }
        is AiRun.Failed -> {
            Text(stringResource(aiErrorRes(run.error, run.personalHeld)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (run.error.kind == AiErrorKind.APPROVAL_REQUIRED && run.error.approveAction != null) {
                TextButton(onClick = { actions.aiApproval(run.error, run.provider) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.ai_open_atom)) }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SourceChips(sources: List<Item>, onOpenItem: (String) -> Unit) {
    Text(stringResource(R.string.ai_sources), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        for (item in sources) {
            val title = item.displayTitle().ifBlank { stringResource(R.string.item_title) }
            val cd = stringResource(R.string.ai_source_cd, title)
            AssistChip(
                onClick = { onOpenItem(item.id) },
                label = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp)) },
                modifier = Modifier.heightIn(min = Spacing.minTouch).semantics { contentDescription = cd },
            )
        }
    }
}

/** A draft or summary for a card. Copy and Close only: nothing here sends. */
@Composable
fun AiCardDialog(run: AiRun, actions: HomeActions) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = if (run is AiRun.Working) actions::stopCardAi else actions::closeCardAi,
        title = { Text(stringResource(if (run.task == AiTask.DRAFT_REPLY) R.string.ai_draft_title else R.string.ai_summary_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (run.task == AiTask.DRAFT_REPLY && run is AiRun.Done) {
                    Text(stringResource(R.string.ai_draft_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AiRunBody(run, actions)
            }
        },
        confirmButton = {
            when (run) {
                is AiRun.Working -> TextButton(onClick = actions::stopCardAi, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.ai_stop)) }
                is AiRun.Done -> TextButton(onClick = { copy(context, run.answer.text); actions.copied() }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_copy)) }
                is AiRun.Failed -> Unit
            }
        },
        dismissButton = {
            if (run !is AiRun.Working) TextButton(onClick = actions::closeCardAi, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_close)) }
        },
    )
}
