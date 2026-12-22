package io.github.namanwtf.engram.ui.lock

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.R

/**
 * "Confirm it's you" before a change that gives lasting access (D436): letting another app read the memory (its approval, or turning
 * a refused app back on) and letting Atom use online AI. With "Ask to unlock Engram" off, anyone holding the phone can open Engram,
 * so these would outlive the borrow; they ask for the screen lock first. When the open memory was opened through a check (the switch
 * was on when it opened), they do not ask twice ([covered], [openedThroughACheck]). On a phone with no screen lock there is nobody to
 * ask (D20).
 *
 * [check] runs `checkOwner`: it calls its first argument when the check passes at once (no screen lock), its second when it cannot
 * be done, and otherwise shows the prompt, whose answer comes back through [answered].
 */
class OwnerGate(private val covered: () -> Boolean, private val check: (proceed: () -> Unit, fail: () -> Unit) -> Unit) {
    private var pending: (() -> Unit)? = null

    /** A change waits for the prompt's answer (the answer is this gate's, not the screen's other use of the prompt). */
    val waiting: Boolean get() = pending != null

    /** Runs [action] now when the person was already checked, else once the check passes; never after a cancel or a failure. */
    fun run(action: () -> Unit) {
        if (!needsOwnerCheck(covered())) { action(); return }
        pending = action
        check({ take()?.invoke() }, { pending = null })
    }

    /** The prompt answered: only [AuthOutcome.Success] runs what waited. */
    fun answered(outcome: AuthOutcome) {
        val p = take()
        if (passed(outcome)) p?.invoke()
    }

    /** A switch that gives access: on goes through [run], off (taking access away) never asks. */
    fun grant(on: Boolean, set: (Boolean) -> Unit) {
        if (on) run { set(true) } else set(false)
    }

    private fun take(): (() -> Unit)? = pending.also { pending = null }
}

/** The prompt's answer goes to [gate] while a change waits for it, else to the screen's [other] use of the prompt. */
fun answerTo(gate: OwnerGate?, outcome: AuthOutcome, other: (AuthOutcome) -> Unit) {
    if (gate != null && gate.waiting) gate.answered(outcome) else other(outcome)
}

/** Whether a change that gives lasting access needs a fresh check: when the person was not already checked to get here. */
fun needsOwnerCheck(covered: Boolean): Boolean = !covered

/** Allow on another app's approval: covered when the open memory was opened through a check, or this screen just checked the person. */
fun allowCovered(openedThroughACheck: Boolean, checkedHere: Boolean): Boolean = openedThroughACheck || checkedHere

/** Only a check that succeeded counts: backing out or a failure never lets the change through. */
fun passed(outcome: AuthOutcome): Boolean = outcome == AuthOutcome.Success

/**
 * What a gate counts as a check already made, unless the screen says otherwise: that the open memory was opened through a check of
 * the owner ([CheckedSession]). Never the switch itself: turning "Ask to unlock Engram" on needs no check.
 */
fun openedThroughACheck(session: CheckedSession<*>?): Boolean = session?.covered() == true

/** An [OwnerGate] and the prompt it uses, for a screen that also asks for other reasons ([rememberGatedAuth]). */
class GatedAuth(val gate: OwnerGate, val auth: DeviceAuth?)

/**
 * A screen's gate and the screen's other use of the same prompt ([other]): Android's biometric prompt answers only the last one made in
 * an activity, so a screen makes one, and its answer goes to the gate while a change waits for it ([OwnerGate.waiting]), else to
 * [other]. [check] is handed the prompt of the moment, set with [prompt].
 */
class PromptRouter(covered: () -> Boolean, check: (DeviceAuth?, proceed: () -> Unit, fail: () -> Unit) -> Unit, private val other: (AuthOutcome) -> Unit) {
    var prompt: DeviceAuth? = null
    val gate = OwnerGate(covered) { proceed, fail -> check(prompt, proceed, fail) }

    /** The prompt answered. True when the answer was the gate's. */
    fun answered(outcome: AuthOutcome): Boolean {
        val gates = gate.waiting
        answerTo(gate, outcome, other)
        return gates
    }
}

/**
 * An [OwnerGate] for this screen. [covered] is read at the moment of the change; by default, whether the open memory was opened
 * through a check ([openedThroughACheck]).
 */
@Composable
fun rememberOwnerGate(title: String, covered: (() -> Boolean)? = null): OwnerGate =
    rememberGatedAuth(LocalActivity.current as? FragmentActivity, title, covered).gate

/** The one prompt of a screen, shared by its [OwnerGate] and its own use ([otherwise], e.g. unlocking): see [PromptRouter]. */
@Composable
fun rememberGatedAuth(
    activity: FragmentActivity?,
    title: String,
    covered: (() -> Boolean)? = null,
    otherwise: (AuthOutcome) -> Unit = {},
): GatedAuth {
    val context = LocalContext.current
    val subtitle = stringResource(R.string.prompt_subtitle)
    val app = context.applicationContext as? EngramApp
    val isCovered by rememberUpdatedState(covered ?: { openedThroughACheck(app?.checkedSession) })
    val other by rememberUpdatedState(otherwise)
    val router = remember {
        PromptRouter({ isCovered() }, { auth, proceed, fail ->
            auth.checkOwner(context, title, subtitle, beforeSystemScreen = { app?.allowSystemScreen() }, proceed = proceed, fail = fail)
        }) { other(it) }
    }
    val auth = activity?.let { rememberDeviceAuth(it) { o -> if (router.answered(o)) app?.systemScreenClosed() } }
    router.prompt = auth
    return remember(router, auth) { GatedAuth(router.gate, auth) }
}
