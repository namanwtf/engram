package io.github.namanwtf.engram.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.whyRes
import io.github.namanwtf.engram.ui.state.OnboardingModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** What Engram may notice. Gestures you make (share, tile, paste, camera, voice) start on; things that happen in the background start off. */
@Composable
fun SourcesStep(model: OnboardingModel) {
    val consents by model.consents.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.loadConsents() }

    Text(stringResource(R.string.sources_title), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.sources_body), style = MaterialTheme.typography.bodyLarge)

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        for (source in ToggleableSources) {
            SourceSwitch(
                source = source,
                checked = consents[source] ?: false,
                onChange = { on -> model.setConsent(source, on) },
            )
            // which apps and which calendars is chosen on the Privacy screen: nothing is read until then
            if ((source == CaptureSource.NOTIFICATION || source == CaptureSource.CALENDAR) && consents[source] == true) {
                Text(stringResource(R.string.onboarding_pick_later), Modifier.padding(start = 40.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    Text(stringResource(R.string.sources_later), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = model::finish, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.sources_finish)) }
}

/** One source: icon, name, one line on why, and a switch. The whole row is the switch, so it is easy to hit. */
@Composable
fun SourceSwitch(source: CaptureSource, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val name = stringResource(source.labelRes())
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = Spacing.s),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(source.icon(), contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(source.whyRes()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
