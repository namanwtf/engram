package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.SectionLabel
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * SUMMARY (D280, D390): what the capture is about in a few lines, in one white card under a small label: the person's own summary,
 * else Atom's when its digest is current (else one the rules stored before D418). [byAtom] (the text is Atom's) adds the small grey
 * "✦ Summary by Atom · on this phone" under it, or "· in the cloud" when [inCloud] (D418), [working] (Atom is writing this capture's
 * digest right now) a "Summarising…" line. Nothing here asks Atom for anything: the digest queue does, while Engram is open.
 */
@Composable
fun SummarySection(text: String, byAtom: Boolean = false, working: Boolean = false, inCloud: Boolean = false) {
    if (text.isBlank() && !working) return
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel(stringResource(R.string.item_summary))
        GroupCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (text.isNotBlank()) SelectionContainer { Text(text, fontSize = 16.sp, lineHeight = 22.sp) }
                if (working) Text(stringResource(R.string.item_summarising), fontSize = 14.sp, color = muted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (byAtom && text.isNotBlank()) Text(stringResource(if (inCloud) R.string.item_summary_by_atom_cloud else R.string.item_summary_by_atom), fontSize = 13.sp, color = muted)
            }
        }
    }
}
