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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
 * The open app (D102): Home, and Settings behind the gear. No tabs at the bottom. On an unfolded phone (or any wide window) the list is on
 * the left and the opened memory, person or Settings page on the right; folding it again keeps the place.
 */
@Composable
fun MainShell(models: SessionModels) {
    val nav = rememberNavState()
    var showCapture by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val controller = models.controller
    val draft by controller.draft.collectAsStateWithLifecycle()
    val pendingOpen by controller.pendingOpen.collectAsStateWithLifecycle()

    EventEffects(models, nav, snackbar)
    // a tapped reminder opens its memory
    LaunchedEffect(pendingOpen) { pendingOpen?.let { nav.openItem(it); controller.pendingOpen.value = null } }
    val pendingPage by controller.pendingPage.collectAsStateWithLifecycle()
    // the pages of an extra that is off are never shown: a notification that leads to one opens Home, and a restored place loses
    // it (D304). Dropped here, while composing and before anything below reads the stack, so not even one frame of such a page is drawn
    val extras by models.extras.state.collectAsStateWithLifecycle()
    val gate = NavGate(briefs = extras.briefs, matters = extras.matters)
    if (nav.stack.any { !gate.allows(it) }) nav.drop(gate)
    LaunchedEffect(pendingPage) { pendingPage?.let { nav.openSettings(it, gate); controller.pendingPage.value = null } }
    // a tapped brief opens the Brief screen, composed live from the open memory (D164)
    val pendingBrief by controller.pendingBrief.collectAsStateWithLifecycle()
    LaunchedEffect(pendingBrief) { pendingBrief?.let { nav.openBrief(Detail.Brief(it.kind, it.date), gate); controller.pendingBrief.value = null } }

    BackHandler(enabled = nav.stack.isNotEmpty() || nav.dest != Dest.HOME) { nav.back() }

    // the open days keep their state wherever they are drawn (D153); a day no longer in the stack lets its state go, so the saved
    // state does not grow with every day browsed
    val dayStates = rememberSaveableStateHolder()
    val openDays = nav.stack.mapNotNullTo(HashSet()) { (it as? Detail.Day)?.date }
    val keptDays = remember { HashSet<java.time.LocalDate>() }
    SideEffect {
        keptDays += openDays
        val gone = keptDays - openDays
        gone.forEach { dayStates.removeState(dayStateKey(it)) }
        keptDays -= gone
    }
    CompositionLocalProvider(LocalPictureLoader provides models.pictures, LocalDayStates provides dayStates) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            snackbarHost = {
                // where Home's list shows, the message (and its Undo) sits above Home's floating bar, not over it (D202)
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
                // "Add" is in Home's own floating bar (D202): a tap opens the pill for a note, a hold records while held (D291)
                val add = { showCapture = true }
                val holdAdd = { pressed: Boolean ->
                    if (pressed) { showCapture = true; models.capture.holdStart() } else models.capture.holdEnd()
                }
                val top = nav.top
                when {
                    // an open day takes the list's place; what was opened from it (or what it was opened from) is beside it (D153)
                    twoPane -> TwoPaneLayout(
                        list = { ListContent(models, nav, onAdd = add, onHoldAdd = holdAdd) },
                        detail = {
                            val shown = if (nav.day != null) nav.besideDay else top
                            val back = if (nav.day != null) nav.besideDayCloses else nav.stack.size > 1
                            if (shown == null) DetailPlaceholder(nav.dest, day = nav.day != null) else DetailContent(models, nav, shown, showBack = back)
                        },
                        fab = null,
                    )
                    top != null -> DetailContent(models, nav, top, showBack = true)
                    else -> SinglePaneLayout(list = { ListContent(models, nav, onAdd = add, onHoldAdd = holdAdd) }, fab = null)
                }
            }
        }
    }

    if (showCapture) CapturePill(models.capture, onDismiss = { showCapture = false })
    draft?.let { text -> DraftDialog(text, onShown = controller::message, onDismiss = { controller.draft.value = null }) }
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
