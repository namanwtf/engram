package io.github.namanwtf.engram.ui.common

import android.os.Build
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy

/** Makes [window] ignore touches while another window covers it and asks Android to hide overlay windows over it (tapjacking). */
fun Window.hardenAgainstOverlays() {
    decorView.filterTouchesWhenObscured = true
    if (Build.VERSION.SDK_INT >= 31) runCatching { setHideOverlayWindows(true) } // HIDE_OVERLAY_WINDOWS is in the manifest
}

/** A dialog's own window is not the activity's: call this inside its content to protect it the same way. */
@Composable
fun HardenDialogWindow() {
    val view = LocalView.current
    SideEffect { (view.parent as? DialogWindowProvider)?.window?.hardenAgainstOverlays() }
}

/** Blank in screenshots and recordings, like the screen under it. */
val SecureDialog = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)
