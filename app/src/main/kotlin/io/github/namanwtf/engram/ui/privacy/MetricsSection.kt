package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.LabelValue
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.MetricsSummary
import io.github.namanwtf.engram.ui.theme.Spacing

/** Plain counts for the past week, kept on this phone. They exist so Engram can be held to staying quiet. */
@Composable
fun MetricsSection(m: MetricsSummary) {
    SectionHeader(stringResource(R.string.metrics_title))
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            pluralStringResource(R.plurals.metrics_waited, m.waited.toInt(), m.waited.toInt()),
            Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyLarge,
        )
        LabelValue(stringResource(R.string.metrics_shown), m.shown.toString())
        LabelValue(stringResource(R.string.metrics_acted), m.acted.toString())
        LabelValue(stringResource(R.string.metrics_dismissed), m.dismissed.toString())
        Text(stringResource(R.string.metrics_note), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
