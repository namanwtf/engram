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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.capture.CapturePill
import io.github.namanwtf.engram.ui.capture.MeetingScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.LocalBlurBars
import io.github.namanwtf.engram.ui.common.LocalGlassState
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.ui.common.glassSource
import io.github.namanwtf.engram.ui.common.rememberGlassState
import io.github.namanwtf.engram.ui.common.largeFont
import io.github.namanwtf.engram.ui.state.SessionModels

/** Whether a list and the opened thing fit side by side: anything wider than a phone held upright (an unfolded phone, a tablet). */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
fun isTwoPane(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp): Boolean =
    WindowSizeClass.calculateFromSize(DpSize(width, height)).widthSizeClass != WindowWidthSizeClass.Compact

/**
 * The open app (D420): Memory, and Settings behind its gear. No tabs at the bottom. On an unfolded phone (or any wide window) the list is
 * on the left and the opened note, capture or Settings page on the right; folding it again keeps the place.
 */
@Composable
fun MainShell(models: SessionModels) {
    val nav = rememberNavState()
    var showCapture by rememberSaveable { mutableStateOf(false) }
    var showMeeting by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    EventEffects(models, nav, snackbar)
    OpenTappedNudge(nav)

    BackHandler(enabled = nav.stack.isNotEmpty() || nav.dest != Dest.HOME) { nav.back() }

    val blurBars by models.appearance.blurBars.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalPictureLoader provides models.pictures, LocalBlurBars provides blurBars) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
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
                // the bottom navigation's "Add" opens the capture pill; recording is on the pill's microphone (a tap, or press and hold, D291)
                val add = { showCapture = true }
                val top = nav.top
                // the bottom navigation (D445) rides with the list on Home, Notes and People; Settings is its own flow, with no bar
                val bar: (@Composable () -> Unit)? = if (nav.dest != Dest.SETTINGS) {
                    { BottomNav(nav.dest, onHome = { nav.openHome() }, onNotes = { nav.openMemory() }, onPeople = { nav.openPeople() }, onAdd = add) }
                } else {
                    null
                }
                when {
                    twoPane -> TwoPaneLayout(
                        list = { ListContent(models, nav) },
                        detail = { if (top == null) DetailPlaceholder(nav.dest) else DetailContent(models, nav, top, showBack = nav.stack.size > 1) },
                        bottomBar = bar,
                    )
                    top != null -> DetailContent(models, nav, top, showBack = true)
                    else -> SinglePaneLayout(list = { ListContent(models, nav) }, bottomBar = bar)
                }
            }
        }
    }

    if (showCapture) CapturePill(models.capture, onDismiss = { showCapture = false }, onMeeting = { showMeeting = true })
    if (showMeeting) MeetingScreen(models, onClose = { showMeeting = false })
}

/**
 * Opens the reminder whose notification was tapped (D469), once the memory is unlocked and this shell is up. The id was stashed on the
 * app by the tap; it is read here and cleared, so it opens once. Nothing happened while the memory was locked — only now, in front of the
 * person.
 */
@Composable
private fun OpenTappedNudge(nav: NavState) {
    val app = LocalContext.current.engram
    val pending by app.pendingNudge.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        val id = pending ?: return@LaunchedEffect
        app.pendingNudge.value = null
        nav.openNudge(id)
    }
}

/**
 * One pane: the list, and [bottomBar] (if any) across its bottom. The bar is glass (D446): the list is marked as what it blurs
 * ([glassSource]) and the shared [LocalGlassState] reaches the bar, so the list shows through it.
 */
@Composable
fun SinglePaneLayout(list: @Composable () -> Unit, bottomBar: (@Composable () -> Unit)?) {
    val glass = rememberGlassState()
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().glassSource(glass)) { list() }
        if (bottomBar != null) CompositionLocalProvider(LocalGlassState provides glass) {
            Box(Modifier.align(Alignment.BottomCenter)) { bottomBar() }
        }
    }
}

/** List on the left (about two fifths, 300 to 420 dp), the opened thing on the right. The bottom bar stays with the list, as glass (D446). */
@Composable
fun TwoPaneLayout(list: @Composable () -> Unit, detail: @Composable () -> Unit, bottomBar: (@Composable () -> Unit)?) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val listWidth = (maxWidth * 0.4f).coerceIn(300.dp, 420.dp)
        val glass = rememberGlassState()
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(listWidth).fillMaxHeight()) {
                Box(Modifier.fillMaxSize().glassSource(glass)) { list() }
                if (bottomBar != null) CompositionLocalProvider(LocalGlassState provides glass) {
                    Box(Modifier.align(Alignment.BottomCenter)) { bottomBar() }
                }
            }
            VerticalDivider()
            Box(Modifier.weight(1f).fillMaxHeight()) { detail() }
        }
    }
}
