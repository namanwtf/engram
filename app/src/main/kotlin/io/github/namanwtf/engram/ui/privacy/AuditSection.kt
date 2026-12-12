package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing

/** Which apps read, and the log of what was added, read, refused or forgotten. The log never holds the content itself. */
@Composable
fun AuditSection(state: PrivacyState) {
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }

    SectionHeader(stringResource(R.string.audit_callers))
    if (state.callers.isEmpty()) {
        Text(stringResource(R.string.audit_callers_none), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        for (c in state.callers) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs).semantics(mergeDescendants = true) {}) {
                Text(c.actor, style = MaterialTheme.typography.bodyLarge)
                Text(
                    pluralStringResource(R.plurals.audit_reads, c.reads, c.reads, c.items),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    SectionHeader(stringResource(R.string.audit_log))
    if (state.audit.isEmpty()) {
        Text(stringResource(R.string.audit_none), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        for (e in state.audit.take(shown)) AuditRow(e)
    }
    if (state.audit.size > shown) {
        TextButton(onClick = { shown += PAGE }, Modifier.padding(horizontal = Spacing.s).heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.audit_more)) }
    }
}

private const val PAGE = 15

@Composable
private fun AuditRow(e: AuditEntry) {
    val actor = when (e.actor) {
        "user" -> stringResource(R.string.audit_actor_you)
        "engram" -> stringResource(R.string.audit_actor_engram)
        else -> e.actor
    }
    val action = e.action.replace('_', ' ')
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.m).semantics(mergeDescendants = true) {}) {
        Text("$actor · $action", style = MaterialTheme.typography.bodyMedium)
        val line = buildList {
            add(Format.dateTime(e.ts))
            if (e.dataClass.isNotBlank() && e.dataClass != "none") add(e.dataClass)
            if (e.n > 0) add(pluralStringResource(R.plurals.audit_items, e.n, e.n))
            add(stringResource(if (e.allowed) R.string.audit_allowed else R.string.audit_refused))
        }.joinToString(" · ")
        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (e.detail.isNotBlank()) Text(e.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
