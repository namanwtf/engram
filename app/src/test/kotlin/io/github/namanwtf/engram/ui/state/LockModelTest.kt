package io.github.namanwtf.engram.ui.state

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.ui.lock.AuthAvailability
import io.github.namanwtf.engram.ui.lock.CheckedSession
import io.github.namanwtf.engram.ui.lock.OwnerGate
import io.github.namanwtf.engram.ui.lock.openedThroughACheck
import io.github.namanwtf.engram.ui.lock.LockStart
import io.github.namanwtf.engram.vault.KeyLostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The lock screen's decisions (D436), with the stored "Ask to unlock Engram" and a vault that only counts its unlocks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LockModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = AppPrefs(app)
    private val opened = AtomicInteger()
    private var fails: Exception? = null
    /** The vault's open session: a new object at every opening, none while locked. */
    private var session: Any? = null
    private val checked = CheckedSession { session }
    private val model = LockModel(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), prefs,
        openVault = { opened.incrementAndGet(); fails?.let { throw it }; session = Any() },
        recoverVault = { session = Any(); true },
        openedViaCheck = checked::openedViaCheck,
    )
    private fun lock() { session = null; model.reset() }

    private fun settle() = runBlocking { withTimeout(5_000) { model.busy.first { !it } } }

    @Test fun byDefaultTheMemoryOpensWithoutAPrompt() {
        assertFalse(model.asks)
        assertEquals(LockStart.OPEN, model.start(AuthAvailability.READY))
        settle()
        assertEquals(1, opened.get())
        // the screen shows again (a recomposition): no second opening, no loop
        assertEquals(LockStart.WAIT, model.start(AuthAvailability.READY))
        settle()
        assertEquals(1, opened.get())
    }

    @Test fun turnedOnItAsksAndOpensNothingByItself() {
        prefs.askToUnlock = true
        assertTrue(model.asks)
        assertEquals(LockStart.PROMPT, model.start(AuthAvailability.READY))
        assertEquals(LockStart.WAIT, model.start(AuthAvailability.READY), "the prompt shows by itself once")
        assertTrue(model.tap(), "Unlock shows the prompt")
        settle()
        assertEquals(0, opened.get())
    }

    @Test fun turnedOnWithNoScreenLockWaitsForTheTap() {
        prefs.askToUnlock = true
        assertEquals(LockStart.WAIT, model.start(AuthAvailability.NO_SCREEN_LOCK))
        assertEquals(0, opened.get())
    }

    @Test fun offUnlockOpensAndANewLockStartsAgain() {
        assertFalse(model.tap())
        settle()
        assertEquals(1, opened.get())
        model.start(AuthAvailability.READY); settle()
        model.reset() // the memory locked again
        assertEquals(LockStart.OPEN, model.start(AuthAvailability.READY))
        settle()
        assertEquals(3, opened.get())
    }

    /** The changes that give lasting access, behind the gate every screen gets by default (rememberGatedAuth). */
    private var checks = 0
    private val granted = mutableListOf<String>()
    private val gate = OwnerGate({ openedThroughACheck(checked) }) { _, _ -> checks++ } // a prompt: no answer yet

    private fun grantAll() {
        gate.grant(true) { granted += "an app turned back on" }
        gate.grant(true) { granted += "online AI" }
        gate.run { granted += "Allow" }
    }

    /**
     * The borrower: Engram opened without a check (the switch off), then the switch turned on, which needs no check. The three changes
     * must still ask: the open memory was not opened through a check, whatever the switch says now.
     */
    @Test fun turningTheSwitchOnAfterAnUncheckedOpeningGivesNothing() {
        assertEquals(LockStart.OPEN, model.start(AuthAvailability.READY)); settle()
        assertFalse(checked.covered(), "opened without a check")
        prefs.askToUnlock = true // the switch on: no check
        assertTrue(model.asks)
        grantAll()
        assertEquals(3, checks, "each asks for the screen lock")
        assertEquals(emptyList(), granted, "and nothing is given before the answer")
        // the same with Unlock tapped while off
        lock(); prefs.askToUnlock = false
        model.start(AuthAvailability.NO_SCREEN_LOCK); settle()
        assertFalse(model.tap()); settle()
        assertFalse(checked.covered())
    }

    @Test fun aCheckedOpeningCoversThisSessionOnly() {
        prefs.askToUnlock = true
        assertEquals(LockStart.PROMPT, model.start(AuthAvailability.READY))
        model.unlock(checked = true); settle() // the prompt said yes
        assertTrue(checked.covered())
        grantAll()
        assertEquals(0, checks, "no second prompt")
        assertEquals(listOf("an app turned back on", "online AI", "Allow"), granted)
        lock()
        assertFalse(checked.covered(), "gone at lock")
        // opened again, now without a check (the switch turned off meanwhile)
        prefs.askToUnlock = false
        model.start(AuthAvailability.READY); settle()
        assertFalse(checked.covered(), "a new session is not the checked one")
        grantAll()
        assertEquals(3, checks)
    }

    @Test fun recoveringWithTheWordsIsNotTakenAsACheck() {
        model.recover("alpha bravo"); settle()
        assertFalse(checked.covered())
    }

    @Test fun aLostKeyStillLeadsToTheBackupWords() {
        fails = KeyLostException(RuntimeException("reset"))
        model.start(AuthAvailability.READY)
        settle()
        assertEquals(UnlockProblem.KEY_LOST, model.problem.value)
        assertTrue(model.showRecovery.value)
    }
}
