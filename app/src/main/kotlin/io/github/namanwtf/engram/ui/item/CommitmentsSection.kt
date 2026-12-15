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
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Promises in this item, both ways: what you said you would do and what someone said to you. */
@Composable
fun CommitmentsSection(d: ItemDetail, model: ItemActions) {
    val list = d.commitments.filter { it.state != "dropped" }
    if (list.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WhyHeading(stringResource(R.string.commitments_title))
        for (c in list) CommitmentCard(c, model)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CommitmentCard(c: Commitment, model: ItemActions) {
    val mine = c.direction == "mine"
    val done = c.state == "done"
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    SoftBox {
        Text(stringResource(if (mine) R.string.commitment_mine else R.string.commitment_theirs), fontSize = 13.sp, color = muted)
        Text(c.what, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        val sub = buildList {
            c.dueAt?.let { add(stringResource(R.string.commitment_due, Format.dateTime(it))) }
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
