package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The look settings that are not secrets (D446): for now just "Translucent bars", the person's switch over the frosted/blurred glass on
 * the app's bars. Held in plain [AppPrefs] and mirrored here as a flow, so a change in Settings reaches the bars at once. The blur also
 * turns itself off on its own where the phone cannot afford it; this is only whether it is allowed to run at all.
 */
class AppearanceStore(private val prefs: AppPrefs) {
    private val _blurBars = MutableStateFlow(prefs.translucentBlur)
    val blurBars: StateFlow<Boolean> = _blurBars.asStateFlow()

    fun setBlurBars(on: Boolean) {
        prefs.translucentBlur = on
        _blurBars.value = on
    }
}
