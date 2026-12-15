package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.ChoiceRow
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.state.LockSettings

private val Delays = listOf(
    0L to R.string.lock_delay_now,
    60_000L to R.string.lock_delay_1m,
    300_000L to R.string.lock_delay_5m,
    900_000L to R.string.lock_delay_15m,
)

/** Lock: when Engram closes itself after it is left, whether it also locks when the screen turns off, and "Lock now". */
@Composable
fun LockPage(lock: LockSettings, actions: PrivacyActions, onBack: (() -> Unit)?) {
    LargeTitlePage(title = stringResource(R.string.settings_lock), onBack = onBack) {
        item(key = "delay") {
            SettingsGroup(title = stringResource(R.string.lock_delay_title), first = true, modifier = Modifier.selectableGroup()) {
                for ((ms, label) in Delays) ChoiceRow(title = stringResource(label), selected = lock.delayMs == ms, onClick = { actions.setLockDelay(ms) })
            }
        }
        item(key = "screen-off") {
            SettingsGroup {
                SwitchRow(title = stringResource(R.string.lock_screen_off), checked = lock.lockOnScreenOff, onCheckedChange = actions::setLockOnScreenOff)
            }
        }
        item(key = "now") {
            SettingsGroup { ArrowRow(title = stringResource(R.string.lock_now), icon = Icons.Outlined.Lock, onClick = actions::lockNow) }
        }
    }
}
