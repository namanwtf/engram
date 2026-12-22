package io.github.namanwtf.engram.ui.state

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.ui.lock.AuthAvailability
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
    private val model = LockModel(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), prefs, { opened.incrementAndGet(); fails?.let { throw it } }, { true })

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

    @Test fun aLostKeyStillLeadsToTheBackupWords() {
        fails = KeyLostException(RuntimeException("reset"))
        model.start(AuthAvailability.READY)
        settle()
        assertEquals(UnlockProblem.KEY_LOST, model.problem.value)
        assertTrue(model.showRecovery.value)
    }
}
