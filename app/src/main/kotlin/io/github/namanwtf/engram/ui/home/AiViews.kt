package io.github.namanwtf.engram.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Description
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiTask
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CardButtonSpec
import io.github.namanwtf.engram.ui.common.CardButtons
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.LinkPill
import io.github.namanwtf.engram.ui.common.displayTitle
import io.github.namanwtf.engram.ui.shell.copy
import io.github.namanwtf.engram.ui.state.AiOrigin
import io.github.namanwtf.engram.ui.state.AiRun
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
 * The Ask result under the search field, as a white card: a small accent heading, the question, the answer as plain text (selectable,
 * never a link that opens by itself), the items it cites as pills that open them, and its buttons. Nothing is kept unless the person
 * taps Save.
 */
@Composable
fun AskPanel(run: AiRun, actions: HomeActions, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    GroupCard(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                Text(
                    stringResource(R.string.ai_answer_title), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.primary,
                    modifier = Modifier.semantics { heading() },
                )
            }
            (run.origin as? AiOrigin.Ask)?.let {
                Text(stringResource(R.string.ai_you_asked, it.question), fontSize = 13.sp, color = colors.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            AiRunBody(run, actions)
        }
        val buttons = when (run) {
            is AiRun.Working -> listOf(CardButtonSpec(stringResource(R.string.ai_stop), actions::stopAi))
            is AiRun.Done -> listOf(
                CardButtonSpec(stringResource(R.string.action_copy), { copy(context, run.answer.text); actions.copied() }),
                CardButtonSpec(stringResource(R.string.action_close), actions::closeAsk),
                CardButtonSpec(stringResource(if (run.saved) R.string.ai_saved else R.string.action_save), actions::saveAsk, primary = true, enabled = !run.saved),
            )
            is AiRun.Failed -> listOf(CardButtonSpec(stringResource(R.string.action_close), actions::closeAsk))
        }
        CardButtons(buttons, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
    }
}

/** The part of a result both the Ask panel and the card dialog show: progress, the text with its sources, or what went wrong. */
@Composable
private fun AiRunBody(run: AiRun, actions: HomeActions) {
    val colors = MiuixTheme.colorScheme
    when (run) {
        is AiRun.Working -> {
            val label = stringResource(if (run.task == AiTask.ANSWER) R.string.ai_asking else R.string.ai_writing)
            Text(label, fontSize = 15.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            LinearProgressIndicator(progress = null, modifier = Modifier.fillMaxWidth())
        }
        is AiRun.Done -> {
            // text only: no markup is read, no link is made clickable, nothing in it is acted on
            SelectionContainer { Text(run.answer.text, fontSize = 17.sp) }
            Text(answeredBy(run), fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
            if (run.sources.isNotEmpty()) SourceChips(run.sources, actions::openItem)
        }
        is AiRun.Failed -> {
            Text(stringResource(aiErrorRes(run.error, run.personalHeld)), fontSize = 15.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (run.error.kind == AiErrorKind.APPROVAL_REQUIRED && run.error.approveAction != null) {
                LinkPill(stringResource(R.string.ai_open_atom), onClick = { actions.aiApproval(run.error, run.provider) })
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SourceChips(sources: List<Item>, onOpenItem: (String) -> Unit) {
    Text(stringResource(R.string.ai_sources), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        for (item in sources) {
            val title = item.displayTitle().ifBlank { stringResource(R.string.item_title) }
            val cd = stringResource(R.string.ai_source_cd, title)
            LinkPill(
                title, onClick = { onOpenItem(item.id) }, icon = Icons.Outlined.Description,
                modifier = Modifier.widthIn(max = 240.dp).semantics { contentDescription = cd },
            )
        }
    }
}

/** A draft or summary for a card, as a miuix dialog. Copy and Close only: nothing here sends. */
@Composable
fun AiCardDialog(run: AiRun, actions: HomeActions) {
    val context = LocalContext.current
    val buttons = when (run) {
        is AiRun.Working -> listOf(DialogButton(stringResource(R.string.ai_stop), actions::stopCardAi))
        is AiRun.Done -> listOf(
            DialogButton(stringResource(R.string.action_close), actions::closeCardAi),
            DialogButton(stringResource(R.string.action_copy), { copy(context, run.answer.text); actions.copied() }, primary = true),
        )
        is AiRun.Failed -> listOf(DialogButton(stringResource(R.string.action_close), actions::closeCardAi))
    }
    CalmDialog(
        title = stringResource(if (run.task == AiTask.DRAFT_REPLY) R.string.ai_draft_title else R.string.ai_summary_title),
        onDismiss = if (run is AiRun.Working) actions::stopCardAi else actions::closeCardAi,
        buttons = buttons,
    ) {
        if (run.task == AiTask.DRAFT_REPLY && run is AiRun.Done) {
            Text(stringResource(R.string.ai_draft_hint), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        AiRunBody(run, actions)
    }
}
