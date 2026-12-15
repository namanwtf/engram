package io.github.namanwtf.engram.ui.privacy

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.ValueRow
import io.github.namanwtf.engram.ui.state.MetricsSummary

/** Plain counts for the past week, kept on this phone. They exist so Engram can be held to staying quiet. */
@Composable
fun MetricsGroup(m: MetricsSummary) {
    SettingsGroup(title = stringResource(R.string.metrics_title), footer = stringResource(R.string.metrics_note)) {
        TextRow(pluralStringResource(R.plurals.metrics_waited, m.waited.toInt(), m.waited.toInt()))
        ValueRow(stringResource(R.string.metrics_shown), m.shown.toString())
        ValueRow(stringResource(R.string.metrics_acted), m.acted.toString())
        ValueRow(stringResource(R.string.metrics_dismissed), m.dismissed.toString())
    }
}
