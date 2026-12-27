package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiAudit
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.state.AiModel
import io.github.namanwtf.engram.ui.state.PrivacyState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Activity log: which apps read, and what was added, read, refused or forgotten. The log never holds the content itself. */
@Composable
fun ActivityPage(state: PrivacyState, onRetry: () -> Unit, onBack: (() -> Unit)?) {
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    LazyTitlePage(title = stringResource(R.string.audit_log), onBack = onBack) {
        loadFailedItem(state.failed, onRetry)
        item(key = "callers") {
            SettingsGroup(title = stringResource(R.string.audit_callers), first = true) {
                if (state.callers.isEmpty()) TextRow(stringResource(R.string.audit_callers_none))
                for (c in state.callers) {
                    LogRow(c.actor, listOf(pluralStringResource(R.plurals.audit_reads, c.reads, c.reads, c.items)))
                }
            }
        }
        item(key = "log") {
            SettingsGroup(title = stringResource(R.string.audit_log), footer = stringResource(R.string.ui_only_on_phone)) {
                if (state.audit.isEmpty()) TextRow(stringResource(R.string.audit_none))
                for (e in state.audit.take(shown)) AuditRow(e)
                if (state.audit.size > shown) ArrowRow(title = stringResource(R.string.audit_more), onClick = { shown += PAGE })
            }
        }
    }
}

/** One row of the log: [title] over grey [lines], one TalkBack node. */
@Composable
private fun LogRow(title: String, lines: List<String>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}) {
        Text(title, fontSize = 16.sp, color = MiuixTheme.colorScheme.onSurface)
        for (l in lines) Text(l, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

private const val PAGE = 15

/** One row of the activity log, as the log and Apps and AIs show it. */
@Composable
internal fun AuditRow(e: AuditEntry) {
    val actor = when (e.actor) {
        "user" -> stringResource(R.string.audit_actor_you)
        "engram" -> stringResource(R.string.audit_actor_engram)
        else -> e.actor
    }
    val known = auditActionRes(e.action)
    val action = if (known != null) stringResource(known) else e.action.replace('_', ' ')
    val lines = buildList {
        add(
            buildList {
                add(Format.dateTime(e.ts))
                auditDataClass(e.dataClass)?.let { add(it) }
                if (e.n > 0) add(pluralStringResource(R.plurals.audit_items, e.n, e.n))
                if (showsOutcome(e.action)) add(stringResource(if (e.allowed) R.string.audit_allowed else R.string.audit_refused))
            }.joinToString(" · "),
        )
        if (e.action == AuditAction.AI_GENERATE) aiAuditLine(e)?.let { add(it) }
        if (e.action == AiModel.SETTING) aiSettingLine(e.detail)?.let { add(it) }
        if (e.action == EXTRA_AUDIT_ACTION) addAll(extraLines(e.detail))
        // the stored detail is English text of the engine: shown only for actions this screen does not know by name
        if (known == null && e.detail.isNotBlank()) add(e.detail)
    }
    LogRow("$actor · $action", lines)
}

/** An AI request (D113): the task, how much was sent, where it ran and how it ended. The item ids stay in the log, not on screen. */
@Composable
private fun aiAuditLine(e: AuditEntry): String? {
    val a = AiAudit.parse(e.detail) ?: return null
    val parts = buildList {
        when (a.task) {
            "answer" -> add(stringResource(R.string.audit_ai_task_answer))
            "draft_reply" -> add(stringResource(R.string.audit_ai_task_draft_reply))
            "summarize" -> add(stringResource(R.string.audit_ai_task_summarize))
            "digest" -> add(stringResource(R.string.audit_ai_task_digest))
            "extract" -> add(stringResource(R.string.audit_ai_task_extract))
            "read_text" -> add(stringResource(R.string.audit_ai_task_read_text))
        }
        if (a.chars > 0) add(pluralStringResource(R.plurals.audit_ai_chars, a.chars, a.chars))
        when (a.where) {
            "on_device" -> add(stringResource(R.string.audit_ai_on_device))
            "cloud" -> add(stringResource(R.string.audit_ai_cloud))
        }
        add(
            when (a.result) {
                "ok" -> stringResource(R.string.audit_ai_answered)
                AiAudit.PENDING -> stringResource(R.string.audit_ai_pending)
                else -> stringResource(R.string.audit_ai_not_answered, a.result.replace('_', ' '))
            },
        )
    }
    return parts.joinToString(" · ")
}

/** A change of the AI settings: the value it was changed to. */
@Composable
private fun aiSettingLine(detail: String): String? {
    val res = when (detail) {
        "mode=off" -> R.string.audit_ai_setting_off
        "mode=on_device" -> R.string.audit_ai_setting_on_device
        "mode=cloud" -> R.string.audit_ai_setting_cloud
        "include_personal=true" -> R.string.audit_ai_setting_personal_on
        "include_personal=false" -> R.string.audit_ai_setting_personal_off
        AiModel.USE_ON -> R.string.audit_ai_setting_use_on
        AiModel.USE_OFF -> R.string.audit_ai_setting_use_off
        AiModel.CLOUD_ON -> R.string.audit_ai_setting_cloud_on
        AiModel.CLOUD_OFF -> R.string.audit_ai_setting_cloud_off
        else -> return null
    }
    return stringResource(res)
}

/**
 * Whether a row says "Allowed" or "Refused". A setting that was changed (an extra, by the person or decided once by Engram, or the AI
 * settings) was not asked for by anyone, so it has no outcome: the row says what it was changed to.
 */
internal fun showsOutcome(action: String): Boolean = action != EXTRA_AUDIT_ACTION && action != AiModel.SETTING

/**
 * The action of an extra switched on or off (D300 to D302). The extras are gone (D420), but the activity log keeps 90 days, so rows
 * written before are still read by name.
 */
internal const val EXTRA_AUDIT_ACTION = "extra_set"

/** An extra switched on or off (D300 to D302): which, and, when Engram decided it once, whether it was in use before. */
@Composable
private fun extraLines(detail: String): List<String> {
    val parts = detail.split(';')
    val which = when (parts.first()) {
        "briefs=on" -> R.string.audit_extra_briefs_on
        "briefs=off" -> R.string.audit_extra_briefs_off
        "matters=on" -> R.string.audit_extra_matters_on
        "matters=off" -> R.string.audit_extra_matters_off
        else -> return emptyList()
    }
    val was = when (parts.getOrNull(1)) {
        "was=used" -> R.string.audit_extra_was_used
        "was=unused" -> R.string.audit_extra_was_unused
        else -> null
    }
    return listOfNotNull(stringResource(which), was?.let { stringResource(it) })
}

@androidx.annotation.StringRes
private fun auditActionRes(action: String): Int? = when (action) {
    EXTRA_AUDIT_ACTION -> R.string.audit_action_extra
    AuditAction.AI_GENERATE -> R.string.audit_action_ai
    AuditAction.OPEN_IN_ATOM -> R.string.audit_action_open_in_atom
    AiModel.SETTING -> R.string.audit_action_ai_setting
    "forget" -> R.string.audit_action_forget
    AuditAction.JOIN_SCREENSHOT -> R.string.audit_action_join
    "write" -> R.string.audit_action_write
    "read" -> R.string.audit_action_read
    "capture_refused" -> R.string.audit_action_refused
    "inbox_rejected" -> R.string.audit_action_dropped
    AuditAction.SEARCH -> R.string.audit_action_search
    AuditAction.GET -> R.string.audit_action_get
    AuditAction.OPEN -> R.string.audit_action_open
    AuditAction.CARDS_LIST -> R.string.audit_action_cards_list
    AuditAction.CARDS_ACT -> R.string.audit_action_cards_act
    AuditAction.CAPTURE -> R.string.audit_action_capture
    AuditAction.PROFILE -> R.string.audit_action_profile
    AuditAction.REMEMBER -> R.string.audit_action_remember
    AuditAction.SESSION -> R.string.audit_action_session
    AuditAction.TODO_ADD -> R.string.audit_action_todo_add
    AuditAction.TODO_LIST -> R.string.audit_action_todo_list
    AuditAction.UPCOMING -> R.string.audit_action_upcoming
    AuditAction.TODO_DONE -> R.string.audit_action_todo_done
    AuditAction.REFUSED -> R.string.audit_action_turned_away
    "link_allowed" -> R.string.audit_action_link_allowed
    "link_denied" -> R.string.audit_action_link_denied
    "link_revoked" -> R.string.audit_action_link_revoked
    "confirmation_requested" -> R.string.audit_action_confirm_requested
    "confirmation_accepted" -> R.string.audit_action_confirm_accepted
    "confirmation_rejected" -> R.string.audit_action_confirm_rejected
    "export" -> R.string.audit_action_export
    io.github.namanwtf.engram.core.backup.AutoBackup.AUDIT_ACTION -> R.string.audit_action_backup
    "restore" -> R.string.audit_action_restore
    else -> null
}

/** The data class of a log row in words: how private it was, which source, or what was forgotten. Null when there is nothing to say. */
@Composable
private fun auditDataClass(dataClass: String): String? {
    if (dataClass.isBlank() || dataClass == "none") return null
    io.github.namanwtf.engram.core.model.Sensitivity.entries.firstOrNull { it.wire == dataClass }?.let { return stringResource(it.labelRes()) }
    val source = dataClass.removePrefix("source:")
    io.github.namanwtf.engram.core.model.CaptureSource.entries.firstOrNull { it.wire == source }?.let { return stringResource(it.labelRes()) }
    when (dataClass) {
        DataClass.READ_GENERAL -> return stringResource(R.string.link_class_general)
        DataClass.READ_PERSONAL -> return stringResource(R.string.link_class_personal)
        DataClass.READ_SENSITIVE -> return stringResource(R.string.link_class_sensitive)
        DataClass.WRITE -> return stringResource(R.string.link_class_write)
        DataClass.CARDS -> return stringResource(R.string.link_class_cards)
    }
    return when (dataClass) {
        "item" -> stringResource(R.string.audit_class_item)
        "entity" -> stringResource(R.string.audit_class_entity)
        "all" -> stringResource(R.string.audit_class_all)
        "on_device_only" -> stringResource(R.string.audit_class_on_device_only)
        "allow_cloud" -> stringResource(R.string.audit_class_allow_cloud)
        else -> dataClass
    }
}
