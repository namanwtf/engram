package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.theme.Spacing

/** Promises in this item, both ways: what you said you would do and what someone said to you. */
@Composable
fun CommitmentsSection(d: ItemDetail, model: ItemActions) {
    val list = d.commitments.filter { it.state != "dropped" }
    if (list.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SectionHeader(stringResource(R.string.commitments_title))
        for (c in list) CommitmentCard(c, model, Modifier.padding(horizontal = Spacing.m))
    }
}

@Composable
private fun CommitmentCard(c: Commitment, model: ItemActions, modifier: Modifier) {
    val mine = c.direction == "mine"
    val done = c.state == "done"
    OutlinedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(if (mine) R.string.commitment_mine else R.string.commitment_theirs), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(c.what, style = MaterialTheme.typography.titleMedium)
            val sub = buildList {
                c.dueAt?.let { add(stringResource(R.string.commitment_due, Format.dateTime(it))) }
                add(stringResource(if (done) R.string.commitment_state_done else R.string.commitment_state_open))
                add(stringResource(R.string.facts_sure, Format.percent(c.confidence)))
            }.joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                if (done) TextButton(onClick = { model.setCommitmentState(c.id, "open") }, Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.commitment_reopen)) }
                else TextButton(onClick = { model.setCommitmentState(c.id, "done") }, Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_done)) }
                TextButton(onClick = { model.setCommitmentState(c.id, "dropped") }, Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.commitment_not_one)) }
            }
        }
    }
}
