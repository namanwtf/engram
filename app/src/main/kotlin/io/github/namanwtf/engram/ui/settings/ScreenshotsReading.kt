package io.github.namanwtf.engram.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.PlainRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.state.ShotsModel
import io.github.namanwtf.engram.ui.state.ShotsState
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What the screenshots' part of Sources can ask for; nothing by default. */
interface ShotsActions {
    fun readNow() {}
    fun readAgain() {}
    fun leaveFailed() {}
}

/** The [ShotsActions] of the app: each goes to the model. */
fun ShotsModel.actions(): ShotsActions = object : ShotsActions {
    val m = this@actions
    override fun readNow() = m.readNow()
    override fun readAgain() = m.readAgain()
    override fun leaveFailed() = m.leaveFailed()
}

/** Whether Sources shows the screenshots' text: while screenshots are kept, or while some still wait for their text or failed. */
fun ShotsState.shownOnSources(): Boolean = loaded && (sourceOn || backlog.waiting > 0 || backlog.failed > 0)

/**
 * The screenshots' text, a group of Sources (D191, D416; its own page before D422): the screenshots that wait for their text, with
 * "Read now", and those that could not be read. Every screenshot is kept; nothing here offers to remove one, and nothing is posted after
 * a screenshot.
 */
@Composable
fun ScreenshotsReading(state: ShotsState, reading: Boolean, actions: ShotsActions) {
    val colors = MiuixTheme.colorScheme
    val b = state.backlog
    // what is kept, said once: from every screenshot folder, with nothing posted after it and nothing offered for removal
    val footer = if (state.sourceOn) stringResource(R.string.shots_kept_footer) else null
    SettingsGroup(title = stringResource(R.string.shots_reading_title), footer = footer) {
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
