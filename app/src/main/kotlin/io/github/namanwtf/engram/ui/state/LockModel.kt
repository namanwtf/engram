package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.core.vault.NotEnoughSpaceException
import io.github.namanwtf.engram.ui.lock.AuthAvailability
import io.github.namanwtf.engram.ui.lock.LockStart
import io.github.namanwtf.engram.ui.lock.lockStart
import io.github.namanwtf.engram.vault.KeyLostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [NO_SPACE]: a change of key that must finish first (D139) needs free storage. */
enum class UnlockProblem { NONE, KEY_LOST, FAILED, NO_SPACE }

/** Why the check of who is holding the phone did not finish (a person backing out is not a problem and is not reported). */
enum class AuthProblem { NONE, LOCKED_OUT, UNAVAILABLE, OTHER }

/**
 * The lock screen's state: asking the person who they are is the Activity's job, opening the memory is this one's, and so is whether
 * to ask at all ("Ask to unlock Engram", D436). [openVault] and [recoverVault] are the vault's unlock and recover.
 */
class LockModel internal constructor(
    private val scope: CoroutineScope,
    private val prefs: AppPrefs,
    private val openVault: () -> Unit,
    private val recoverVault: (String) -> Boolean,
    private val openedViaCheck: () -> Unit,
) {
    constructor(c: AppController) : this(c.scope, c.prefs, { c.vault.unlock() }, { c.vault.recover(it) }, { c.app.checkedSession.openedViaCheck() })
    private val _problem = MutableStateFlow(UnlockProblem.NONE)
    val problem: StateFlow<UnlockProblem> = _problem

    private val _authProblem = MutableStateFlow(AuthProblem.NONE)
    val authProblem: StateFlow<AuthProblem> = _authProblem

    fun authFailed(p: AuthProblem) { _authProblem.value = p }

    fun clearAuthProblem() { _authProblem.value = AuthProblem.NONE }

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _showRecovery = MutableStateFlow(false)
    val showRecovery: StateFlow<Boolean> = _showRecovery

    private val _recoveryWrong = MutableStateFlow(false)
    val recoveryWrong: StateFlow<Boolean> = _recoveryWrong

    /** The prompt is shown (or, with "Ask to unlock" off, the memory opened) by itself once per lock; after that the person taps. */
    var autoPrompted = false

    /** Whether opening Engram asks who is holding the phone (D436), read each time. */
    val asks: Boolean get() = prefs.askToUnlock

    /**
     * The lock screen appeared ([availability]: whether the phone can be asked). Off, the memory opens now, without a prompt; on, the
     * screen shows the prompt when this returns [LockStart.PROMPT]. Only the first time per lock: after that the screen waits for a tap.
     */
    fun start(availability: AuthAvailability): LockStart {
        val s = lockStart(prefs.askToUnlock, firstTime = !autoPrompted, availability = availability)
        autoPrompted = true
        if (s == LockStart.OPEN) unlock(checked = false)
        return s
    }

    /** "Unlock" tapped: true when the screen must show the prompt; with "Ask to unlock" off the memory opens instead. */
    fun tap(): Boolean {
        if (prefs.askToUnlock) return true
        unlock(checked = false)
        return false
    }

    private val _asking = MutableStateFlow(false)
    /** The system prompt (or the screen-lock confirmation) is up: the screen shows no button behind it. */
    val asking: StateFlow<Boolean> = _asking

    fun askingStarted() { _asking.value = true }

    fun askingEnded() { _asking.value = false }

    /**
     * Open the memory. [checked]: the person has been checked (biometric, screen lock, or they chose to go on without one on a phone with
     * no screen lock, D20); false when "Ask to unlock Engram" is off (D436). Only a checked opening counts as a check for the changes
     * that give lasting access ([io.github.namanwtf.engram.ui.lock.CheckedSession]). The key comes out of the Keystore either way.
     */
    fun unlock(checked: Boolean = false) {
        if (_busy.value) return
        _busy.value = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try { openVault(); if (checked) openedViaCheck(); UnlockProblem.NONE } catch (e: KeyLostException) { UnlockProblem.KEY_LOST } catch (e: NotEnoughSpaceException) { UnlockProblem.NO_SPACE } catch (e: Exception) { UnlockProblem.FAILED }
            }
            _busy.value = false
            _problem.value = result
            if (result == UnlockProblem.KEY_LOST) _showRecovery.value = true
        }
    }

    fun openRecovery() { _recoveryWrong.value = false; _showRecovery.value = true }

    fun closeRecovery() { _showRecovery.value = false; _recoveryWrong.value = false }

    fun recover(phrase: String) {
        if (_busy.value) return
        _busy.value = true; _recoveryWrong.value = false
        scope.launch {
            var noSpace = false
            val ok = withContext(Dispatchers.IO) { try { recoverVault(phrase) } catch (e: NotEnoughSpaceException) { noSpace = true; false } catch (e: Exception) { false } }
            _busy.value = false
            when {
                ok -> { _problem.value = UnlockProblem.NONE; _showRecovery.value = false }
                noSpace -> _problem.value = UnlockProblem.NO_SPACE // the words were right
                else -> _recoveryWrong.value = true
            }
        }
    }

    /** Back to a fresh lock screen (called when the memory locks). */
    fun reset() { autoPrompted = false; _asking.value = false; _problem.value = UnlockProblem.NONE; _authProblem.value = AuthProblem.NONE; _showRecovery.value = false; _recoveryWrong.value = false }
}
