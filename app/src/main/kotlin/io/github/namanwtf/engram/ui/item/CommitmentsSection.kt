package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.QuietTextButton
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.state.ItemTodos
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * What others said they would do, under "Why Engram noticed this" (D281): not the person's to do, so not in TO-DOS. Each can be marked
 * done, opened again or said not to be a promise. The person's own promises are the page's TO-DOS.
 */
@Composable
fun CommitmentsSection(d: ItemDetail, model: ItemActions) {
    val list = ItemTodos.othersPromises(d.commitments)
    if (list.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WhyHeading(stringResource(R.string.item_others_promises))
        for (c in list) CommitmentCard(c, model)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CommitmentCard(c: Commitment, model: ItemActions) {
    val done = c.state == "done"
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    SoftBox {
        Text(stringResource(R.string.commitment_theirs), fontSize = 13.sp, color = muted)
        Text(c.what, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        val sub = buildList {
            c.dueAt?.let { add(stringResource(R.string.commitment_due, Format.dueFull(it, c.dueDayOnly))) }
            add(stringResource(if (done) R.string.commitment_state_done else R.string.commitment_state_open))
            add(stringResource(R.string.facts_sure, Format.percent(c.confidence)))
        }.joinToString(" · ")
        Text(sub, fontSize = 13.sp, color = muted)
        FlowRow {
            if (done) QuietTextButton(stringResource(R.string.commitment_reopen), onClick = { model.setCommitmentState(c.id, "open") })
            else QuietTextButton(stringResource(R.string.action_done), onClick = { model.setCommitmentState(c.id, "done") })
            QuietTextButton(stringResource(R.string.commitment_not_one), onClick = { model.setCommitmentState(c.id, "dropped") })
        }
    }
}
