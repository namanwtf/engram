package io.github.namanwtf.engram.ui.privacy

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.lock.AuthOutcome
import io.github.namanwtf.engram.ui.lock.changeAskToUnlock
import io.github.namanwtf.engram.ui.lock.checkOwner
import io.github.namanwtf.engram.ui.lock.rememberDeviceAuth
import io.github.namanwtf.engram.ui.common.ChoiceRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.state.LockSettings

private val Delays = listOf(
    0L to R.string.lock_delay_now,
    60_000L to R.string.lock_delay_1m,
    300_000L to R.string.lock_delay_5m,
    900_000L to R.string.lock_delay_15m,
)

/**
 * When Engram closes itself after it is left, and whether it also locks when the screen turns off: one card on Lock and security
 * (D423; the Lock page of D303 before). The lock's default is not changed here (a stronger default is step 5 of the plan).
 */
@Composable
fun LockGroup(lock: LockSettings, actions: PrivacyActions) {
    SettingsGroup(title = stringResource(R.string.lock_delay_title), modifier = Modifier.selectableGroup()) {
        for ((ms, label) in Delays) ChoiceRow(title = stringResource(label), selected = lock.delayMs == ms, onClick = { actions.setLockDelay(ms) })
        SwitchRow(title = stringResource(R.string.lock_screen_off), checked = lock.lockOnScreenOff, onCheckedChange = actions::setLockOnScreenOff)
    }
}

/**
 * "Ask to unlock Engram" (D436): off by default, the memory opens without a prompt and is encrypted all the same. Turning it off asks
 * who is holding the phone first, as the backup words do; turning it on needs nothing.
 */
@Composable
fun AskToUnlockGroup(on: Boolean, actions: PrivacyActions, first: Boolean = false) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? FragmentActivity
    val title = stringResource(R.string.lock_ask_off_prompt)
    val subtitle = stringResource(R.string.prompt_subtitle)
    val auth = activity?.let {
        rememberDeviceAuth(it) { o ->
            context.engram.systemScreenClosed()
            if (o == AuthOutcome.Success) actions.setAskToUnlock(false)
        }
    }
    SettingsGroup(first = first) {
        SwitchRow(
            title = stringResource(R.string.lock_ask), checked = on, summary = stringResource(R.string.lock_ask_body),
            onCheckedChange = { want ->
                changeAskToUnlock(
                    want,
                    check = { proceed ->
                        auth.checkOwner(context, title, subtitle, beforeSystemScreen = { context.engram.allowSystemScreen() }, proceed = proceed, fail = {})
                    },
                    set = actions::setAskToUnlock,
                )
            },
        )
    }
}
