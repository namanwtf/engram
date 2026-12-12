package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.theme.Spacing

/** A reminder only: the phrase is not stored, so it cannot be shown again. */
@Composable
fun RecoverySection(confirmed: Boolean) {
    SectionHeader(stringResource(R.string.recovery_section))
    Card(
        Modifier.padding(horizontal = Spacing.m),
        colors = CardDefaults.cardColors(containerColor = if (confirmed) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(if (confirmed) R.string.recovery_ok_title else R.string.recovery_unconfirmed_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.recovery_reminder), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
