package io.github.namanwtf.engram.ui.common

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
