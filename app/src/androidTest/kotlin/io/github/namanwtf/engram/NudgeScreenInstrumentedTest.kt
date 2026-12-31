package io.github.namanwtf.engram

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.nudge.EventSignal
import io.github.namanwtf.engram.core.nudge.NudgeId
import io.github.namanwtf.engram.core.nudge.Signals
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.link.AgentClient
import io.github.namanwtf.engram.link.CallerIdentity
import io.github.namanwtf.engram.link.FakeAiProviderService
import io.github.namanwtf.engram.nudge.NudgeAgent
import io.github.namanwtf.engram.ui.nudge.NudgeScreen
import io.github.namanwtf.engram.ui.theme.EngramTheme
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The reminder screen a notification tap opens (D469), over a real binder with the debug stand-in Atom: it asks Atom to get the reminder
 * ready and shows the brief it made as plain text; a reminder that is gone closes the screen.
 */
class NudgeScreenInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = ctx.applicationContext as EngramApp
    private val store: MemoryStore get() = app.vault.session!!.store
    private val selfCerts get() = CallerIdentity.certs(ctx.packageManager, ctx.packageName)!!
    private fun agent() = NudgeAgent(app, AgentClient(ctx, { listOf(PinnedApp("test provider", ctx.packageName, selfCerts, emptySet())) }, FakeAiProviderService.ACTION))

    @Before fun setUp() {
        app.vault.destroy(); app.vault.create(); app.vault.unlock()
        app.prefs.aiAllowCloud = false
        FakeAiProviderService.reset(); FakeAiProviderService.enabled = true
    }

    @After fun tearDown() { FakeAiProviderService.reset(); app.vault.destroy() }

    private fun postEvent(title: String, at: Long): String {
        val id = (store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.EVENT, text = title, title = title, createdAt = 1_000L, dueAt = at, people = listOf("Asha"))) as CaptureResult.Stored).itemId
        val sig = store.eventsBetween(at, at + 1, 8).first { it.id == id }.let { EventSignal.of(it) }
        val day = Signals.dayOf(at)
        val nudgeId = NudgeId.of(sig.id, "event", day, null)
        store.nudges.record(nudgeId, sig.id, "event", day, at)
        store.nudges.markPosted(nudgeId, 1_000L)
        return nudgeId
    }

    @Test fun itShowsAtomsBrief() {
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_000_000L)
        val agent = agent()
        compose.setContent { EngramTheme { NudgeScreen(nudgeId, onBack = {}, onGone = {}, agent = agent) } }
        // wait for the brief to actually appear on screen, not merely for the request to go out: the prepare/prepared round trip and the
        // recomposition that shows it happen on their own threads, so polling the node avoids a race on a slow emulator
        compose.waitUntil(15_000) { compose.onAllNodesWithText("A warm note", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("A warm note", substring = true).assertIsDisplayed()
    }

    @Test fun itPointsToAtomsOneTimeApproval() {
        // Atom answers the first agent.* call with approval_required (-32003) and names its own approval action
        FakeAiProviderService.agentErrorCode = -32003
        FakeAiProviderService.agentApproveAction = "io.github.namanwtf.atom.action.APPROVE_LINK"
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_000_000L)
        val agent = agent()
        val approvedAction = AtomicReference<String?>(null)
        val approvedPkg = AtomicReference<String?>("unset")
        compose.setContent { EngramTheme { NudgeScreen(nudgeId, onBack = {}, onGone = {}, onApprove = { pkg, action -> approvedPkg.set(pkg); approvedAction.set(action) }, agent = agent) } }
        // the screen says plainly that Atom needs a one-time OK, and offers the way to it
        compose.waitUntil(15_000) { compose.onAllNodesWithText("needs your OK", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Open Atom", substring = true).assertIsDisplayed()
        // tapping it opens Atom's own approval action (passed straight through, nothing invented here)
        compose.onNodeWithText("Open Atom", substring = true).performClick()
        compose.waitUntil(5_000) { approvedAction.get() != null }
        assertTrue("Open Atom routes to Atom's own approval action", approvedAction.get() == "io.github.namanwtf.atom.action.APPROVE_LINK")
        // ...in the exact package Engram bound (here the test provider), not a fixed name that may not be the installed Atom build
        assertTrue("Open Atom targets the bound provider package", approvedPkg.get() == ctx.packageName)
    }

    @Test fun aReminderThatIsGoneClosesTheScreen() {
        val gone = AtomicBoolean(false)
        val agent = agent()
        // a reminder whose event is not there: nothing to prepare
        compose.setContent { EngramTheme { NudgeScreen("nd_missing", onBack = {}, onGone = { gone.set(true) }, agent = agent) } }
        compose.waitUntil(10_000) { gone.get() }
        assertTrue("a gone reminder closes the screen and binds nothing", FakeAiProviderService.received.isEmpty())
    }
}
