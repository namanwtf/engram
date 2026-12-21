package io.github.namanwtf.engram.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.retention.RetentionPolicy
import io.github.namanwtf.engram.core.retention.RetentionReport
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.sizeText
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Old pictures and recordings, the page of the same name on More (D427; on Sources until D434): what the retention of originals would free now, from a trial run with the default
 * rule ([RetentionPolicy.DEFAULT]). Nothing is deleted in this build and nothing here offers to; the person's own choice of the window
 * and the space limit comes with the change that turns deletion on.
 */
@Composable
fun OriginalsTrial(report: RetentionReport, policy: RetentionPolicy = RetentionPolicy.DEFAULT, first: Boolean = false) {
    val colors = MiuixTheme.colorScheme
    val gb = (policy.budgetBytes / (1024L * 1024 * 1024)).toInt()
    SettingsGroup(title = stringResource(R.string.retention_group), first = first, footer = pluralStringResource(R.plurals.retention_trial_footer, policy.months, policy.months, gb)) {
        TextRow(
            if (report.originals == 0) stringResource(R.string.retention_would_free_none)
            else pluralStringResource(R.plurals.retention_would_free, report.originals, sizeText(report.bytes), report.originals),
            live = true,
        )
        TextRow(stringResource(R.string.retention_held, sizeText(report.heldBytes)), small = true, color = colors.onSurfaceVariantSummary)
        if (report.budgetUnmet) TextRow(stringResource(R.string.retention_budget_unmet), small = true, color = colors.onSurfaceVariantSummary)
    }
}
