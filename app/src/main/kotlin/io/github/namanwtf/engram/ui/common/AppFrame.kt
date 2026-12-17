package io.github.namanwtf.engram.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The frame of every screen of the main window (D260). The app is drawn edge to edge (Android 15 and later always do so for an app
 * that targets them), so the grey page runs under the status bar, the camera cut-out and the navigation bar, but what is on it is
 * kept clear of them: the status bar and a cut-out at the top, the navigation bar (or gesture bar) at the bottom, a cut-out or the
 * bars at the sides in landscape, and the keyboard while it is open. Done once here, for Home, every page, both panes, the lock
 * screen and the first run; the bars and blocks inside see these insets as used, so nothing is padded twice.
 */
@Composable
fun AppFrame(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { content() }
    }
}
