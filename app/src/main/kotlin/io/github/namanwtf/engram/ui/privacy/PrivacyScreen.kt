package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.state.ExportModel
import io.github.namanwtf.engram.ui.state.ModelsModel
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** What Engram can see, who asked for what, what it counted, how it locks, which models it has, and how to forget. All of it local. */
@Composable
fun PrivacyScreen(model: PrivacyModel, models: ModelsModel, export: ExportModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val lock by model.lockSettings.collectAsStateWithLifecycle()

    ScreenFrame(title = stringResource(R.string.dest_privacy)) {
        ReadableBox {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
                Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.s)) {
                    Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.privacy_promise), style = MaterialTheme.typography.titleMedium)
                    Text(
                        pluralStringResource(R.plurals.privacy_kept, state.itemCount.toInt(), state.itemCount.toInt()) +
                            if (state.keyProtection.isNotBlank()) " " + stringResource(R.string.privacy_key, state.keyProtection) else "",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.failed) {
                    EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.error_load_title), stringResource(R.string.error_load_body))
                    TextButton(onClick = model::retry, Modifier.padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_try_again)) }
                }
                ConsentSection(state, model)
                LinkSection(state, model)
                MetricsSection(state.metrics)
                AuditSection(state)
                LockSection(lock, model)
                RecoverySection(lock.phraseConfirmed)
                ModelsSection(models)
                ExportSection(export, state, model)
                ForgetSection(state, model)
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}
