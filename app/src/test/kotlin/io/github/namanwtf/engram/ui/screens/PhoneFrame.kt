package io.github.namanwtf.engram.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import io.github.namanwtf.engram.ui.common.AppFrame

/**
 * The phone around a picture (D260): a status bar at the top and a navigation bar at the bottom, as the window insets a real phone
 * gives an app drawn edge to edge. Robolectric gives none, so a page drawn under the status bar looked right in the pictures and was
 * wrong on the phone. Here [StatusBar] and [NavigationBar] are handed to the view as insets, the page is drawn in the app's own
 * [AppFrame], and each bar is marked by a thin pink band over the picture: nothing of the page may show under a band.
 */
@Composable
internal fun PhoneFrame(content: @Composable () -> Unit) {
    val view = LocalView.current
    val density = LocalDensity.current
    LaunchedEffect(view) {
        val top = with(density) { StatusBar.roundToPx() }
        val bottom = with(density) { NavigationBar.roundToPx() }
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, top, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bottom))
            .setVisible(WindowInsetsCompat.Type.statusBars(), true)
            .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
            .build()
        // the window is drawn edge to edge, as the app's is (enableEdgeToEdge), and the view that holds the page is handed the fake
        // bars whatever Robolectric dispatches (it dispatches none, and would put none back on the next layout)
        (view.context as? android.app.Activity)?.window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
        val holder = view.parent as? View ?: view
        ViewCompat.setOnApplyWindowInsetsListener(holder) { _, _ -> insets }
        holder.requestApplyInsets()
    }
    Box(Modifier.fillMaxSize()) {
        AppFrame { content() }
        Band(Modifier.align(Alignment.TopStart).windowInsetsTopHeight(WindowInsets.statusBars), Alignment.BottomStart)
        Band(Modifier.align(Alignment.BottomStart).windowInsetsBottomHeight(WindowInsets.navigationBars), Alignment.TopStart)
    }
}

/** A bar's place: a pale pink over whatever is under it, with a line on the side that faces the page. */
@Composable
private fun Band(modifier: Modifier, line: Alignment) {
    Box(modifier.fillMaxWidth().background(BandFill)) {
        Box(Modifier.align(line).fillMaxWidth().height(1.dp).background(BandLine))
    }
}

/** A status bar of a recent phone (with a camera hole) and a navigation bar with three buttons, the tallest of the two kinds. */
internal val StatusBar = 32.dp
internal val NavigationBar = 48.dp
private val BandFill = Color(0x33E040FB)
private val BandLine = Color(0xFFE040FB)

