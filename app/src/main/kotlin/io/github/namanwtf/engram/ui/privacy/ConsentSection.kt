package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.ui.onboarding.SourceSwitch
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing

/** One switch per way of adding things that exists. Turning off stops new things; it does not delete what is there (Forget does). */
@Composable
fun ConsentSection(state: PrivacyState, model: PrivacyModel) {
    val host = LocalEngramHost.current
    val context = LocalContext.current
    // photo access can be taken away in Android's settings at any time: look again each time the screen comes back
    var photoAccess by remember { mutableStateOf(ScreenshotWatcher.hasAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { photoAccess = ScreenshotWatcher.hasAccess(context) }

    SectionHeader(stringResource(R.string.privacy_sources))
    Text(stringResource(R.string.privacy_sources_body), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.padding(horizontal = Spacing.m)) {
        for (source in ToggleableSources) {
            SourceSwitch(source = source, checked = state.consents[source] ?: false, onChange = { on -> model.setConsent(source, on) })
            if (source == CaptureSource.SCREENSHOT && state.consents[source] == true && !photoAccess) {
                Column(Modifier.padding(bottom = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(stringResource(R.string.photo_lost), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = host::openAppSettings, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_open_settings)) }
                }
            }
        }
        if (state.notificationApps.isNotEmpty()) {
            Text(stringResource(R.string.privacy_notification_apps), Modifier.padding(top = Spacing.s), style = MaterialTheme.typography.titleSmall)
            // an app stays in the list after it is switched off, so it can be switched on again
            for (app in state.notificationApps) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = app.enabled, role = Role.Switch, onValueChange = { model.setNotificationApp(app.pkg, it) }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge)
                        if (app.label != app.pkg) Text(app.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = app.enabled, onCheckedChange = null)
                }
            }
        }
    }
}
