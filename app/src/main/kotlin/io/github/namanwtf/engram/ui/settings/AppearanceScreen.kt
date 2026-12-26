package io.github.namanwtf.engram.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.state.AppearanceStore
import androidx.compose.ui.res.stringResource

/** Appearance (D446): the person's own switch over the glass look of the bars. One toggle today; the blur still auto-off's where the phone cannot afford it. */
@Composable
fun AppearanceScreen(appearance: AppearanceStore, onBack: (() -> Unit)?) {
    val blurBars by appearance.blurBars.collectAsStateWithLifecycle()
    AppearanceContent(blurBars = blurBars, onBlurBars = appearance::setBlurBars, onBack = onBack)
}

/** [AppearanceScreen] drawn from plain state, so it can be shown on its own in the screenshot tests. */
@Composable
fun AppearanceContent(blurBars: Boolean, onBlurBars: (Boolean) -> Unit, onBack: (() -> Unit)?) {
    LazyTitlePage(title = stringResource(R.string.settings_appearance), onBack = onBack) {
        item(key = "bars") {
            SettingsGroup(footer = stringResource(R.string.appearance_translucent_footer), first = true) {
                SwitchRow(
                    title = stringResource(R.string.appearance_translucent_bars),
                    summary = stringResource(R.string.appearance_translucent_summary),
                    checked = blurBars,
                    onCheckedChange = onBlurBars,
                )
            }
        }
    }
}
