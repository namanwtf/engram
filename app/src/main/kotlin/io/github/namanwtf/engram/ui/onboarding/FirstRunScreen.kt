package io.github.namanwtf.engram.ui.onboarding

import android.app.KeyguardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.state.OnboardingModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** The whole first run (D100): a title, one line and "Start". */
@Composable
fun FirstRunScreen(model: OnboardingModel) {
    val busy by model.busy.collectAsStateWithLifecycle()
    val failed by model.createFailed.collectAsStateWithLifecycle()
    val restoring by model.restoring.collectAsStateWithLifecycle()
    if (restoring) { RestoreScreen(model); return }
    val context = LocalContext.current
    // looked at again when the screen comes back, so a screen lock set in Android's settings removes the line
    var noLock by remember { mutableStateOf(!hasScreenLock(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { noLock = !hasScreenLock(context) }
    FirstRunContent(busy = busy, failed = failed, noScreenLock = noLock, onStart = model::start, onRestore = model::openRestore)
}

private fun hasScreenLock(context: Context): Boolean =
    runCatching { (context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure }.getOrDefault(true)

@Composable
fun FirstRunContent(busy: Boolean, failed: Boolean, noScreenLock: Boolean, onStart: () -> Unit, onRestore: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
            Text(
                stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(R.string.first_run_lead), style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(Spacing.l))
            Button(onClick = onStart, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.first_run_start), style = MaterialTheme.typography.titleMedium)
            }
            // a new phone: the memory comes back from an export file (its backup words are typed there, D106)
            TextButton(onClick = onRestore, enabled = !busy, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.first_run_restore))
            }
            if (failed) Text(stringResource(R.string.first_run_failed), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            // D20: honest about a phone without a screen lock, and Start still works
            if (noScreenLock) {
                Text(
                    stringResource(R.string.first_run_no_lock), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** The restore screen of the first run, laid out like it: one readable column. */
@Composable
private fun RestoreScreen(model: OnboardingModel) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(Spacing.m)) { RestoreStep(model) }
    }
}
