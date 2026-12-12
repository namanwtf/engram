package io.github.namanwtf.engram.ui.lock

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
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.state.AppController
import io.github.namanwtf.engram.ui.state.AuthProblem
import io.github.namanwtf.engram.ui.state.LockModel
import io.github.namanwtf.engram.ui.state.UnlockProblem
import io.github.namanwtf.engram.ui.theme.Spacing

/** Nothing of the memory is on this screen: only that it is locked, and how many captures are waiting to be filed. */
@Composable
fun LockScreen(activity: FragmentActivity, controller: AppController, model: LockModel) {
    val auth = rememberDeviceAuth(activity) { outcome ->
        when (outcome) {
            AuthOutcome.Success -> model.unlock()
            AuthOutcome.Cancelled -> Unit
            is AuthOutcome.Failed -> model.authFailed(outcome.problem)
        }
    }
    val problem by model.problem.collectAsStateWithLifecycle()
    val authProblem by model.authProblem.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val waiting by controller.pendingInbox.collectAsStateWithLifecycle()
    // looked at again each time the screen comes back, so setting a screen lock in Settings and returning works
    var availability by remember(auth) { mutableStateOf(auth.availability()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { availability = auth.availability() }
    val promptTitle = stringResource(R.string.prompt_title)
    val promptSubtitle = stringResource(R.string.prompt_subtitle)

    fun ask() { model.clearAuthProblem(); auth.authenticate(promptTitle, promptSubtitle) }

    LaunchedEffect(Unit) {
        if (!model.autoPrompted && availability == AuthAvailability.READY) { model.autoPrompted = true; ask() }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(stringResource(R.string.lock_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            if (waiting > 0) {
                Text(pluralStringResource(R.plurals.lock_waiting, waiting, waiting), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(Spacing.s))

            when (availability) {
                AuthAvailability.READY -> Button(onClick = ::ask, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.lock_unlock))
                }
                // the one case with nobody to ask: the phone has no screen lock at all. Checked again here, at the moment of the tap.
                AuthAvailability.NO_SCREEN_LOCK -> NoLockCard(busy) { if (auth.availability() == AuthAvailability.NO_SCREEN_LOCK) model.unlock() }
            }
            authProblem.messageRes()?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            if (busy) CircularProgressIndicator(Modifier.size(28.dp))
            if (problem == UnlockProblem.FAILED) {
                Text(stringResource(R.string.lock_failed), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            TextButton(onClick = model::openRecovery, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.lock_use_phrase))
            }
        }
    }
}

@Composable
private fun NoLockCard(busy: Boolean, onContinue: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.lock_no_lock_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.lock_no_lock_body))
            OutlinedButton(onClick = onContinue, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.lock_continue_anyway))
            }
        }
    }
}

private fun AuthProblem.messageRes(): Int? = when (this) {
    AuthProblem.NONE -> null
    AuthProblem.LOCKED_OUT -> R.string.lock_auth_locked_out
    AuthProblem.UNAVAILABLE -> R.string.lock_auth_unavailable
    AuthProblem.OTHER -> R.string.lock_auth_other
}
