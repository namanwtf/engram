package io.github.namanwtf.engram.ui.lock

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.CalmPage
import io.github.namanwtf.engram.ui.common.CalmText
import io.github.namanwtf.engram.ui.common.CalmTitle
import io.github.namanwtf.engram.ui.common.MainButton
import io.github.namanwtf.engram.ui.common.QuietTextButton
import io.github.namanwtf.engram.ui.state.AppController
import io.github.namanwtf.engram.ui.state.AuthProblem
import io.github.namanwtf.engram.ui.state.LockModel
import io.github.namanwtf.engram.ui.state.UnlockProblem
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Nothing of the memory is on this screen. With "Ask to unlock Engram" off (the default, D436) it opens the memory by itself, without a
 * prompt, and "Unlock" (after a failure) does the same. On, the system prompt opens by itself; the one "Unlock" button shows only once
 * the person has closed the prompt (or it could not be shown).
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

    // read each time the lock screen appears (D436)
    val askToUnlock = remember { controller.prefs.askToUnlock }

    fun ask() { model.clearAuthProblem(); model.askingStarted(); auth.authenticate(promptTitle, promptSubtitle) }

    LaunchedEffect(Unit) {
        val start = lockStart(askToUnlock, firstTime = !model.autoPrompted, availability = availability)
        model.autoPrompted = true
        when (start) {
            LockStart.OPEN -> model.unlock()
            LockStart.PROMPT -> ask()
            LockStart.WAIT -> Unit
        }
    }

    LockContent(
        // with "Ask to unlock" off there is nobody to ask anyway: "Unlock" opens
        noScreenLock = askToUnlock && availability == AuthAvailability.NO_SCREEN_LOCK,
        asking = asking,
        busy = busy,
        waiting = waiting,
        failed = problem == UnlockProblem.FAILED,
        noSpace = problem == UnlockProblem.NO_SPACE,
        authProblem = authProblem,
        onUnlock = { if (askToUnlock) ask() else model.unlock() },
        // the one case with nobody to ask: the phone has no screen lock at all. Checked again here, at the moment of the tap (D20).
        onContinueWithoutLock = { if (auth.availability() == AuthAvailability.NO_SCREEN_LOCK) model.unlock() },
        onUseWords = model::openRecovery,
    )
}

/**
 * The lock screen in the miuix look (D204): a big title, the one line about captures waiting, and at the foot one accent "Unlock" and
 * "Use my backup words" as plain text. A real problem (the prompt failed, no space) is said in red, short, and read out by TalkBack.
 */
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
    val error = MiuixTheme.colorScheme.error
    CalmPage(
        badge = Icons.Outlined.Lock,
        top = {
            CalmTitle(stringResource(R.string.lock_title))
            if (waiting > 0) CalmText(pluralStringResource(R.plurals.lock_waiting, waiting, waiting))
            if (noScreenLock && !busy) CalmText(stringResource(R.string.lock_no_lock_body))
        },
        bottom = {
            authProblem.messageRes()?.let { CalmText(stringResource(it), color = error, live = true) }
            if (noSpace) CalmText(stringResource(R.string.unlock_no_space), color = error, live = true)
            if (failed) CalmText(stringResource(R.string.lock_failed), color = error, live = true)
            when {
                busy -> MainButton(stringResource(R.string.lock_unlock), onClick = {}, busy = true)
                // the one case with nobody to ask: no screen lock at all (D20); a grey button, not the way forward
                noScreenLock -> MainButton(stringResource(R.string.lock_continue_anyway), onContinueWithoutLock, primary = false)
                !asking -> MainButton(stringResource(R.string.lock_unlock), onUnlock)
            }
            if (!asking) QuietTextButton(stringResource(R.string.lock_use_phrase), onUseWords)
        },
    )
}

private fun AuthProblem.messageRes(): Int? = when (this) {
    AuthProblem.NONE -> null
    AuthProblem.LOCKED_OUT -> R.string.lock_auth_locked_out
    AuthProblem.UNAVAILABLE -> R.string.lock_auth_unavailable
    AuthProblem.OTHER -> R.string.lock_auth_other
}
