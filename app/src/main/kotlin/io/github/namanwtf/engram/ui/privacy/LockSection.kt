package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.LockSettings
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.ui.theme.Spacing

private val Delays = listOf(
    0L to R.string.lock_delay_now,
    60_000L to R.string.lock_delay_1m,
    300_000L to R.string.lock_delay_5m,
    900_000L to R.string.lock_delay_15m,
)

/** When Engram closes itself. */
@Composable
fun LockSection(lock: LockSettings, model: PrivacyModel) {
    SectionHeader(stringResource(R.string.lock_section))
    Column(Modifier.padding(horizontal = Spacing.m)) {
        Text(stringResource(R.string.lock_delay_title), style = MaterialTheme.typography.titleSmall)
        for ((ms, label) in Delays) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = lock.delayMs == ms, role = Role.RadioButton, onClick = { model.setLockDelay(ms) }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = lock.delayMs == ms, onClick = null)
                Text(stringResource(label), Modifier.padding(start = Spacing.m))
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = lock.lockOnScreenOff, role = Role.Switch, onValueChange = model::setLockOnScreenOff),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.lock_screen_off), Modifier.weight(1f))
            Switch(checked = lock.lockOnScreenOff, onCheckedChange = null)
        }
        OutlinedButton(onClick = model::lockNow, Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.lock_now)) }
    }
}
