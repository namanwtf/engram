package io.github.namanwtf.engram.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.PlainRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.state.ShotsModel
import io.github.namanwtf.engram.ui.state.ShotsState
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What the Screenshots page can ask for; nothing by default. */
interface ShotsActions {
    fun readNow() {}
    fun readAgain() {}
    fun leaveFailed() {}
}

/** Screenshots, from the model. */
@Composable
fun ScreenshotsScreen(model: ShotsModel, onBack: (() -> Unit)?) {
    val state by model.state.collectAsStateWithLifecycle()
    val reading by model.reading.collectAsStateWithLifecycle()
    val actions = remember(model) {
        object : ShotsActions {
            override fun readNow() = model.readNow()
            override fun readAgain() = model.readAgain()
            override fun leaveFailed() = model.leaveFailed()
        }
    }
    ScreenshotsContent(state, reading, actions, onBack)
}

/**
 * Settings, Screenshots (D191, D416): the screenshots that wait for their text, with "Read now". Every screenshot is kept; nothing
 * here offers to remove one, and nothing is posted after a screenshot.
 */
@Composable
fun ScreenshotsContent(state: ShotsState, reading: Boolean, actions: ShotsActions, onBack: (() -> Unit)?) {
    val colors = MiuixTheme.colorScheme
    LazyTitlePage(title = stringResource(R.string.settings_screenshots), onBack = onBack) {
        item(key = "reading") {
            val b = state.backlog
            // what is kept, said once: from every screenshot folder, with nothing posted after it and nothing offered for removal
            val footer = if (state.sourceOn) stringResource(R.string.shots_kept_footer) else null
            SettingsGroup(title = stringResource(R.string.shots_reading_title), first = true, footer = footer) {
                TextRow(
                    when {
                        b.waiting == 0 && b.failed == 0 -> stringResource(R.string.shots_all_read)
                        b.waiting == 0 -> stringResource(R.string.shots_none_waiting)
                        !state.ocrReady -> pluralStringResource(R.plurals.shots_waiting_models, b.waiting, b.waiting)
                        else -> pluralStringResource(R.plurals.shots_waiting, b.waiting, b.waiting)
                    },
                    live = true,
                )
                if (b.waiting > 0 && state.ocrReady) {
                    if (reading) {
                        PlainRow(onClick = null, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                            InfiniteProgressIndicator(size = 20.dp)
                            Text(stringResource(R.string.ocr_reading), Modifier.padding(start = 12.dp), fontSize = 16.sp, color = colors.onSurface)
                        }
                    } else ArrowRow(title = stringResource(R.string.shots_read_now), onClick = actions::readNow)
                }
                if (b.failed > 0) {
                    TextRow(pluralStringResource(R.plurals.shots_failed, b.failed, b.failed), small = true, color = colors.onSurfaceVariantSummary)
                    if (state.ocrReady && !reading) ArrowRow(title = stringResource(R.string.shots_read_again), onClick = actions::readAgain)
                    ArrowRow(title = stringResource(R.string.shots_leave_it), onClick = actions::leaveFailed)
                }
            }
        }
    }
}
