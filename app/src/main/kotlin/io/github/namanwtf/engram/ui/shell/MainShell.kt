package io.github.namanwtf.engram.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.capture.CaptureSheet
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.UiEvent

/** How much room there is. Recomputed live, so folding or unfolding the phone moves between layouts without losing the place. */
enum class WidthClass {
    Compact, Medium, Expanded;

    companion object {
        fun of(width: Dp): WidthClass = when {
            width < 600.dp -> Compact
            width < 840.dp -> Medium
            else -> Expanded
        }
    }
}

/**
 * From this width (dp) a list and the opened thing fit side by side beside the rail: 80 for the rail, at least 280 for the list and 320 for
 * the detail. A phone unfolded to about 700 dp gets both panes; from 600 to this width (a small tablet in portrait) the rail stays and one
 * pane is shown at a time.
 */
val TwoPaneMinWidth: Dp = 680.dp

/**
 * The signed-in app: bottom bar on a narrow screen, rail beside it on a wider one, and on a wide screen (an unfolded phone, a tablet) a
 * list on the left and the opened memory or person on the right.
 */
@Composable
fun MainShell(models: SessionModels) {
    val nav = rememberNavState()
    var showCapture by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val controller = models.controller
    val draft by controller.draft.collectAsStateWithLifecycle()

    EventEffects(models, nav, snackbar)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = WidthClass.of(maxWidth)
        val twoPane = maxWidth >= TwoPaneMinWidth
        val imeUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0

        BackHandler(enabled = nav.stack.isEmpty() && nav.dest != Dest.HOME) { nav.go(Dest.HOME) }
        BackHandler(enabled = nav.stack.isNotEmpty()) { nav.back() }

        Scaffold(
            contentWindowInsets = WindowInsets(0),
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                if (width == WidthClass.Compact && nav.stack.isEmpty() && !showCapture) CaptureFab { showCapture = true }
            },
            bottomBar = {
                if (width == WidthClass.Compact && !imeUp) {
                    NavigationBar {
                        for (d in Dest.entries) {
                            NavigationBarItem(
                                selected = nav.dest == d,
                                onClick = { nav.go(d) },
                                icon = { Icon(d.icon, contentDescription = null) },
                                label = { androidx.compose.material3.Text(stringResource(d.labelRes)) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).then(if (width == WidthClass.Compact) Modifier.imePadding() else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)))) {
                if (width != WidthClass.Compact) {
                    NavigationRail(
                        header = { CaptureFab(small = true) { showCapture = true } },
                        modifier = Modifier.fillMaxHeight(),
                    ) {
                        for (d in Dest.entries) {
                            NavigationRailItem(
                                selected = nav.dest == d,
                                onClick = { nav.go(d) },
                                icon = { Icon(d.icon, contentDescription = null) },
                                label = { androidx.compose.material3.Text(stringResource(d.labelRes)) },
                            )
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (twoPane && nav.dest.hasDetail) {
                        TwoPane(models, nav)
                    } else {
                        SinglePane(models, nav)
                    }
                }
            }
        }
    }

    if (showCapture) CaptureSheet(models.capture, onDismiss = { showCapture = false })
    draft?.let { text -> DraftDialog(text, onShown = controller::message, onDismiss = { controller.draft.value = null }) }
}

@Composable
private fun CaptureFab(small: Boolean = false, onClick: () -> Unit) {
    val label = stringResource(R.string.capture_open)
    if (small) {
        androidx.compose.material3.SmallFloatingActionButton(onClick = onClick, modifier = Modifier.padding(vertical = 8.dp)) { Icon(Icons.Outlined.Add, contentDescription = label) }
    } else {
        FloatingActionButton(onClick = onClick) { Icon(Icons.Outlined.Add, contentDescription = label) }
    }
}

@Composable
private fun TwoPane(models: SessionModels, nav: NavState) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // the list takes about two fifths, never less than it needs to read and never more than it needs on a big screen
        val listWidth = (maxWidth * 0.4f).coerceIn(280.dp, 420.dp)
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(listWidth).fillMaxHeight()) { DestinationContent(models, nav) }
            VerticalDividerLine()
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (nav.top == null) DetailPlaceholder() else DetailContent(models, nav, showBack = nav.stack.size > 1)
            }
        }
    }
}

@Composable
private fun VerticalDividerLine() {
    androidx.compose.material3.VerticalDivider()
}

@Composable
private fun SinglePane(models: SessionModels, nav: NavState) {
    if (nav.top != null) DetailContent(models, nav, showBack = true) else DestinationContent(models, nav)
}
