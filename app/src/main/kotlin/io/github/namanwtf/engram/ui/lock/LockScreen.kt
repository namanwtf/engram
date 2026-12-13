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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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

/**
 * Nothing of the memory is on this screen. The system prompt opens by itself; the one "Unlock" button shows only once the person has
 * closed the prompt (or it could not be shown).
 */
@Composable
fun LockScreen(activity: FragmentActivity, controller: AppController, model: LockModel) {
    val auth = rememberDeviceAuth(activity) { outcome ->
        model.askingEnded()
        when (outcome) {
            AuthOutcome.Success -> model.unlock()
            AuthOutcome.Cancelled -> Unit
            is AuthOutcome.Failed -> model.authFailed(outcome.problem)
        }
    }
    val problem by model.problem.collectAsStateWithLifecycle()
    val authProblem by model.authProblem.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val asking by model.asking.collectAsStateWithLifecycle()
    val waiting by controller.pendingInbox.collectAsStateWithLifecycle()
    // looked at again each time the screen comes back, so setting a screen lock in Settings and returning works
    var availability by remember(auth) { mutableStateOf(auth.availability()) }
    var wasStopped by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { wasStopped = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        availability = auth.availability()
        // back after the app was left: a prompt that went away without an answer must not hide "Unlock" for good (an answer of the
        // screen-lock confirmation arrives before this)
        if (wasStopped) { wasStopped = false; model.askingEnded() }
    }
    val promptTitle = stringResource(R.string.prompt_title)
    val promptSubtitle = stringResource(R.string.prompt_subtitle)

    fun ask() { model.clearAuthProblem(); model.askingStarted(); auth.authenticate(promptTitle, promptSubtitle) }

    LaunchedEffect(Unit) {
        if (!model.autoPrompted && availability == AuthAvailability.READY) { model.autoPrompted = true; ask() }
    }

    LockContent(
        noScreenLock = availability == AuthAvailability.NO_SCREEN_LOCK,
        asking = asking,
        busy = busy,
        waiting = waiting,
        failed = problem == UnlockProblem.FAILED,
        noSpace = problem == UnlockProblem.NO_SPACE,
        authProblem = authProblem,
        onUnlock = ::ask,
        // the one case with nobody to ask: the phone has no screen lock at all. Checked again here, at the moment of the tap (D20).
        onContinueWithoutLock = { if (auth.availability() == AuthAvailability.NO_SCREEN_LOCK) model.unlock() },
        onUseWords = model::openRecovery,
    )
}

@Composable
fun LockContent(
    noScreenLock: Boolean,
    asking: Boolean,
    busy: Boolean,
    waiting: Int,
    failed: Boolean,
    authProblem: AuthProblem,
    onUnlock: () -> Unit,
    onContinueWithoutLock: () -> Unit,
    onUseWords: () -> Unit,
    /** A change of key left unfinished needs free storage before the memory can open (D139). */
    noSpace: Boolean = false,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(R.string.lock_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            if (waiting > 0) {
                Text(
                    pluralStringResource(R.plurals.lock_waiting, waiting, waiting), style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(Spacing.s))
            when {
                busy -> CircularProgressIndicator(Modifier.size(32.dp))
                noScreenLock -> {
                    Text(stringResource(R.string.lock_no_lock_body), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onContinueWithoutLock, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                        Text(stringResource(R.string.lock_continue_anyway))
                    }
                }
                !asking -> Button(onClick = onUnlock, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.lock_unlock), style = MaterialTheme.typography.titleMedium)
                }
            }
            authProblem.messageRes()?.let {
                Text(stringResource(it), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (noSpace) {
                Text(stringResource(R.string.unlock_no_space), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (failed) {
                Text(stringResource(R.string.lock_failed), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (!asking) {
                TextButton(onClick = onUseWords, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.lock_use_phrase))
                }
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
