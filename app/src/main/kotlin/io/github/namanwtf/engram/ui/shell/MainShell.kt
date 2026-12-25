package io.github.namanwtf.engram.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.ui.capture.CapturePill
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.ui.common.largeFont
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.theme.Spacing

/** Whether a list and the opened thing fit side by side: anything wider than a phone held upright (an unfolded phone, a tablet). */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
fun isTwoPane(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp): Boolean =
    WindowSizeClass.calculateFromSize(DpSize(width, height)).widthSizeClass != WindowWidthSizeClass.Compact

/**
 * The open app (D432, after D420): Today, the start screen, and the tabs at the bottom (Today, Memory, Search, Ask); Settings behind the
 * gear. On an unfolded phone (or any wide window) the list is on the left and the opened note, capture or Settings page on the right;
 * folding it again keeps the place. The tabs show under a tab's list, not over an opened page on a phone or on Settings.
 */
@Composable
fun MainShell(models: SessionModels) {
    val nav = rememberNavState()
    var showCapture by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    EventEffects(models, nav, snackbar)

    BackHandler(enabled = nav.stack.isNotEmpty() || nav.dest != Dest.TODAY) { nav.back() }
    val aiSettings by models.ai.settings.collectAsStateWithLifecycle()
    val atomPresent by models.ai.present.collectAsStateWithLifecycle()
    val ask = aiSettings.on && atomPresent

    CompositionLocalProvider(LocalPictureLoader provides models.pictures) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                BoxWithConstraints {
                    val shown = nav.dest.tab && (nav.top == null || isTwoPane(maxWidth, maxHeight))
                    if (shown) BottomTabs(nav.dest, ask, onTab = { d ->
                        // Memory shows its list: the words of a search are cleared (Search keeps them)
                        if (d == Dest.MEMORY) models.clearSearch()
                        nav.go(d)
                    })
                }
            },
            snackbarHost = {
                // where Memory's list shows, the message (and its Undo) sits above its Add button, not over it
                BoxWithConstraints {
                    val overBar = nav.top == null || isTwoPane(maxWidth, maxHeight)
                    val lift = if (largeFont()) BlockDefaults.BarClearanceTall else BlockDefaults.BarClearance
                    // the navigation bar is already left clear by the frame around the whole app (AppFrame, D260)
                    SnackbarHost(snackbar, if (overBar) Modifier.padding(bottom = lift - 16.dp) else Modifier)
                }
            },
        ) { padding ->
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(padding),
            ) {
                val twoPane = isTwoPane(maxWidth, maxHeight)
                // "Add" is on Memory: a tap opens the pill for a note, a hold records while held (D291)
                val add = { showCapture = true }
                val holdAdd = { pressed: Boolean ->
                    if (pressed) { showCapture = true; models.capture.holdStart() } else models.capture.holdEnd()
                }
                val top = nav.top
                when {
                    twoPane -> TwoPaneLayout(
                        list = { ListContent(models, nav, onAdd = add, onHoldAdd = holdAdd) },
                        detail = { if (top == null) DetailPlaceholder(nav.dest) else DetailContent(models, nav, top, showBack = nav.stack.size > 1) },
                        fab = null,
                    )
                    top != null -> DetailContent(models, nav, top, showBack = true)
                    else -> SinglePaneLayout(list = { ListContent(models, nav, onAdd = add, onHoldAdd = holdAdd) }, fab = null)
                }
            }
        }
    }

    if (showCapture) CapturePill(models.capture, onDismiss = { showCapture = false })
}

/** One pane: the list, and [fab] (if any) floating at its bottom end. */
@Composable
fun SinglePaneLayout(list: @Composable () -> Unit, fab: (@Composable () -> Unit)?) {
    Box(Modifier.fillMaxSize()) {
        list()
        if (fab != null) Box(Modifier.align(Alignment.BottomEnd).padding(Spacing.m)) { fab() }
    }
}

/** List on the left (about two fifths, 300 to 420 dp), the opened thing on the right. The add button stays with the list. */
@Composable
fun TwoPaneLayout(list: @Composable () -> Unit, detail: @Composable () -> Unit, fab: (@Composable () -> Unit)?) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val listWidth = (maxWidth * 0.4f).coerceIn(300.dp, 420.dp)
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(listWidth).fillMaxHeight()) {
                list()
                if (fab != null) Box(Modifier.align(Alignment.BottomEnd).padding(Spacing.m)) { fab() }
            }
            VerticalDivider()
            Box(Modifier.weight(1f).fillMaxHeight()) { detail() }
        }
    }
}
