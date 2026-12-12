package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.ui.common.isBackground
import io.github.namanwtf.engram.ui.onboarding.SourceSwitch
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing

/** One switch per way of adding things. Turning off stops new things; it does not delete what is there (Forget does). */
@Composable
fun ConsentSection(state: PrivacyState, model: PrivacyModel) {
    val host = LocalEngramHost.current
    SectionHeader(stringResource(R.string.privacy_sources))
    Text(stringResource(R.string.privacy_sources_body), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.padding(horizontal = Spacing.m)) {
        for (source in ToggleableSources) {
            SourceSwitch(
                source = source,
                checked = state.consents[source] ?: false,
                onChange = { on ->
                    model.setConsent(source, on)
                    if (on && source.isBackground()) host.onNeedsPermission(source)
                },
            )
        }
        if (state.notificationApps.isNotEmpty()) {
            Text(stringResource(R.string.privacy_notification_apps), Modifier.padding(top = Spacing.s), style = MaterialTheme.typography.titleSmall)
            for (pkg in state.notificationApps) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = true, role = Role.Switch, onValueChange = { model.setNotificationApp(pkg, false) }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(pkg, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = true, onCheckedChange = null)
                }
            }
        }
    }
}
