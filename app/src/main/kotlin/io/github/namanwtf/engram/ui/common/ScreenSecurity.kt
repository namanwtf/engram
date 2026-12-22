package io.github.namanwtf.engram.ui.common

import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Whether the main window is blank in screenshots, screen recordings and the recents picture (D435). The backup words are the one
 * thing never captured: on screen ([wordsShown]) or being typed ([typingWords]) the window is secure whatever the setting. Everything
 * else follows "Hide Engram in screenshots and recent apps" ([hide]), off unless the person turns it on (D261).
 */
fun secureFor(hide: Boolean, wordsShown: Boolean, typingWords: Boolean): Boolean = hide || wordsShown || typingWords

/** Sets or clears FLAG_SECURE. */
fun Window.setSecure(on: Boolean) {
    if (on) setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    else clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

/**
 * A window that shows no backup words follows "Hide Engram in screenshots and recent apps" live (D435): the value now, before anything
 * is drawn (lifecycleScope runs on Dispatchers.Main.immediate, so the first value is applied inside this call on the main thread),
 * then every change while the activity lives. The quick note and the approval of another app use it.
 */
fun ComponentActivity.secureWhileHiding(hide: StateFlow<Boolean>) {
    lifecycleScope.launch { hide.collect { window.setSecure(it) } }
}

/**
 * The main window's rule (D435): secure while [hide] is on, and whatever it says while the backup words are on screen or being typed.
 * MainActivity hands its host calls and its pause and resume to this, so the rule is tested on a real window (ScreenSecurityTest).
 * A change of the words is applied inside the call that makes it, on the main thread, so no frame is drawn before the flag. While
 * paused the window only ever becomes more secure: the words hidden on pause must not lift it before Android takes the recents
 * picture.
 */
class MainWindowSecurity(private val activity: ComponentActivity, private val hide: StateFlow<Boolean>) {
    private var words = false
    private var typing = false
    private var paused = false

    private fun apply() {
        val on = secureFor(hide.value, words, typing)
        if (!paused || on) activity.window.setSecure(on)
    }

    /**
     * The rule now, before anything is drawn (lifecycleScope runs on Dispatchers.Main.immediate, so the first value is applied inside
     * this call on the main thread), then every change of the switch while the activity lives.
     */
    fun start() {
        activity.lifecycleScope.launch { hide.collect { apply() } }
    }

    /** EngramHost.wordsOnScreen: the window is secure, and the recents thumbnail stays blank (Android 13+), while [shown]. */
    fun wordsOnScreen(shown: Boolean) {
        words = shown
        apply()
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!shown)
    }

    /** EngramHost.typingWords. */
    fun typingWords(on: Boolean) { typing = on; apply() }

    /** Leaving. With the words shown the window is already secure, and stays so until [resumed]. */
    fun paused() { paused = true }

    /** Back in front: the rule decides again (the words may have been hidden while paused). */
    fun resumed() {
        paused = false
        apply()
    }
}
