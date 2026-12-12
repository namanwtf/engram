package io.github.namanwtf.engram.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.state.OnboardingModel
import io.github.namanwtf.engram.ui.theme.Spacing

@Composable
fun WelcomeStep(model: OnboardingModel) {
    val busy by model.busy.collectAsStateWithLifecycle()
    val failed by model.createFailed.collectAsStateWithLifecycle()

    Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.displaySmall)
    Text(stringResource(R.string.welcome_lead), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m), modifier = Modifier.padding(vertical = Spacing.s)) {
        Point(Icons.Outlined.CloudOff, R.string.welcome_point_offline_title, R.string.welcome_point_offline_body)
        Point(Icons.Outlined.Lock, R.string.welcome_point_lock_title, R.string.welcome_point_lock_body)
        Point(Icons.Outlined.Tune, R.string.welcome_point_choice_title, R.string.welcome_point_choice_body)
        Point(Icons.Outlined.Key, R.string.welcome_point_phrase_title, R.string.welcome_point_phrase_body)
    }

    if (failed) Text(stringResource(R.string.welcome_failed), color = MaterialTheme.colorScheme.error)
    Button(onClick = model::createVault, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.welcome_create))
    }
    OutlinedButton(onClick = model::openRestore, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) {
        Text(stringResource(R.string.welcome_restore))
    }
}

@Composable
private fun Point(icon: ImageVector, title: Int, body: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
