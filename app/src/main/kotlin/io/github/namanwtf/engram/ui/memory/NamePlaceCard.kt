package io.github.namanwtf.engram.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Place
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.store.NamingCandidate
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.ui.common.CardButtonSpec
import io.github.namanwtf.engram.ui.common.CardButtons
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.durationText
import io.github.namanwtf.engram.ui.item.NameDialog
import io.github.namanwtf.engram.ui.item.PlaceQuickLabels
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * "Name this place?" (D143, D424): shown when an unnamed place has been a regular stop for more than a week. One tap names it Home,
 * Office, Gym or Hotel; any other name through the dialog; or never ask about it again. Asked once: [onShown] records the day the
 * question was first shown, and one left unanswered past that day is not asked again. Drawn like the other suggestions at the top of
 * Memory (D240, D420): a white card, the question and why, a soft round place badge, the four names as grey pills, and two buttons
 * (grey "Don't ask", accent "Name").
 */
@Composable
fun NamePlaceCard(c: NamingCandidate, onName: (String, PlaceLabel) -> Unit, onIgnore: () -> Unit, modifier: Modifier = Modifier, onShown: () -> Unit = {}) {
    val resources = LocalResources.current
    var naming by rememberSaveable(c.anchorItemId) { mutableStateOf(false) }
    LaunchedEffect(c.anchorItemId) { onShown() }
    val quick = PlaceQuickLabels
    val colors = MiuixTheme.colorScheme
    GroupCard(modifier) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.name_place_card_title), fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
                val since = Format.dayHeading(resources, c.days.first())
                Text(
                    pluralStringResource(R.plurals.name_place_card_body, c.days.size, c.days.size, durationText(c.totalMs / 1000), since),
                    fontSize = 14.sp, color = colors.onSurfaceVariantSummary,
                )
            }
            Box(Modifier.size(40.dp).clip(CircleShape).background(colors.tertiaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Place, contentDescription = null, tint = colors.onTertiaryContainer, modifier = Modifier.size(22.dp))
            }
        }
        // each pill keeps a 48 dp target around its 32 dp look, which is the gap above and below the row
        FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((label, res) in quick) {
                val text = stringResource(res)
                PillChip(text, action = true, onClick = { onName(text, label) })
            }
        }
        CardButtons(
            listOf(
                CardButtonSpec(stringResource(R.string.action_not_this_place), onIgnore),
                CardButtonSpec(stringResource(R.string.action_name_place), { naming = true }, primary = true),
            ),
            Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 4.dp),
        )
    }
    if (naming) {
        NameDialog(stringResource(R.string.name_place_title), "", withLabels = true, onDismiss = { naming = false }) { name, label -> onName(name, label); naming = false }
    }
}
