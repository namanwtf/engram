package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * The lock options of Lock and security, read from the plain preferences when made and written back on every change, so a choice
 * ("Ask to unlock Engram" on, D436) survives the process. [hide] is the screenshot switch, which the app itself stores.
 */
class LockSettingsStore(private val prefs: AppPrefs, hide: Boolean) {
    private val _settings = MutableStateFlow(LockSettings(prefs.lockDelayMs, prefs.lockOnScreenOff, hide, prefs.askToUnlock))
    val settings: StateFlow<LockSettings> = _settings

    fun setDelay(ms: Long) { prefs.lockDelayMs = ms; _settings.update { it.copy(delayMs = ms) } }

    fun setLockOnScreenOff(on: Boolean) { prefs.lockOnScreenOff = on; _settings.update { it.copy(lockOnScreenOff = on) } }

    fun shownHide(on: Boolean) { _settings.update { it.copy(hideInScreenshots = on) } }

    /** "Ask to unlock Engram" (D436); the screen checks the person before it turns this off. */
    fun setAskToUnlock(on: Boolean) { prefs.askToUnlock = on; _settings.update { it.copy(askToUnlock = on) } }
}
