package io.github.namanwtf.engram

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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

    @Test fun itShowsAtomsDraftToSendAndHidesTheMetaSummary() {
        // a "send" action: the draft is a message the person could send, under the send heading; the summary is meta and not shown (D477)
        FakeAiProviderService.agentPreparedAction = "send"
        FakeAiProviderService.agentPreparedSummary = "meta: a one-line description of the draft"
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_000_000L)
        val agent = agent()
        compose.setContent { EngramTheme { NudgeScreen(nudgeId, onBack = {}, onGone = {}, agent = agent) } }
        // wait for the draft to actually appear on screen, not merely for the request to go out: the prepare/prepared round trip and the
        // recomposition that shows it happen on their own threads, so polling the node avoids a race on a slow emulator
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Happy birthday, Asha!", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Happy birthday, Asha!", substring = true).assertIsDisplayed()
        // the heading is a SectionLabel: its visible text is upper-cased, but it carries the original-case string as its contentDescription
        compose.onNodeWithContentDescription("A note you could send", substring = true).assertIsDisplayed()
        assertTrue("the meta summary is not shown on a successful draft", compose.onAllNodesWithText("meta: a one-line", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun aBriefForReadingIsLabelledAsABriefNotAMessage() {
        // a "read" action: the draft is a brief to read, not a message to send, so the heading is the brief heading, not the send one (D477)
        FakeAiProviderService.agentPreparedAction = "read"
        FakeAiProviderService.agentPreparedSummary = "meta: a one-line description of the brief"
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_000_000L)
        val agent = agent()
        compose.setContent { EngramTheme { NudgeScreen(nudgeId, onBack = {}, onGone = {}, agent = agent) } }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Happy birthday, Asha!", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("What's coming up", substring = true).assertIsDisplayed()
        assertTrue("a brief is not labelled as a message to send", compose.onAllNodesWithContentDescription("A note you could send", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue("the meta summary is not shown on a brief either", compose.onAllNodesWithText("meta: a one-line", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun aSendWithNoDraftFallsBackToTheBriefHeadingNotTheSendOne() {
        // a malformed "send" with no draft at all: we show the summary rather than an empty card, but a meta line is never labelled as
        // something to send, so the heading falls back to the brief one (D477)
        FakeAiProviderService.agentPreparedAction = "send"
        FakeAiProviderService.agentPreparedDraft = ""
        FakeAiProviderService.agentPreparedSummary = "Your dinner with Asha is at 6."
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_000_000L)
        val agent = agent()
        compose.setContent { EngramTheme { NudgeScreen(nudgeId, onBack = {}, onGone = {}, agent = agent) } }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Your dinner with Asha", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("What's coming up", substring = true).assertIsDisplayed()
        assertTrue("a draft-less send is not labelled as a message to send", compose.onAllNodesWithContentDescription("A note you could send", substring = true).fetchSemanticsNodes().isEmpty())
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

    @Test fun aNoOnDeviceModelRefusalOffersOnlineAiAndThenPreparesWhenAllowed() {
        // Atom refuses agent.prepare with cloud_refused (-32011): no on-device model, and the person allows on-device only (D475)
        FakeAiProviderService.agentErrorCode = -32011
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_000_000L)
        val agent = agent()
        val allowed = AtomicBoolean(false)
        compose.setContent {
            EngramTheme {
                NudgeScreen(
                    nudgeId, onBack = {}, onGone = {},
                    // the covered case (no owner prompt): the grant succeeds at once, so it flips the pref, clears the refusal, and re-asks
                    onAllowCloud = { reAsk -> app.prefs.aiAllowCloud = true; FakeAiProviderService.agentErrorCode = null; allowed.set(true); reAsk() },
                    agent = agent,
                )
            }
        }
        // the screen explains and offers the choice in plain words, right at the moment
        compose.waitUntil(15_000) { compose.onAllNodesWithText("can't do this on the phone", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Allow online AI", substring = true).assertIsDisplayed()
        // allowing it turns on the setting and re-asks; Atom (now unblocked) returns its brief
        compose.onNodeWithText("Allow online AI", substring = true).performClick()
        compose.waitUntil(5_000) { allowed.get() }
        assertTrue("allowing online AI turns the setting on", app.prefs.aiAllowCloud)
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Happy birthday, Asha!", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Happy birthday, Asha!", substring = true).assertIsDisplayed()
    }

    @Test fun theOptInReAsksOnlyAfterTheGrantSucceeds() {
        // the owner check can be an async prompt (the default config): the re-ask must wait for the grant, never race ahead with the old
        // on-device-only value, and a cancelled check must not re-ask at all (D475)
        FakeAiProviderService.agentErrorCode = -32011
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_000_000L)
        val agent = agent()
        val captured = AtomicReference<(() -> Unit)?>(null)
        compose.setContent {
            // simulate the gate as a pending prompt: hold the re-ask instead of running it now
            EngramTheme { NudgeScreen(nudgeId, onBack = {}, onGone = {}, onAllowCloud = { reAsk -> captured.set(reAsk) }, agent = agent) }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("can't do this on the phone", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Allow online AI", substring = true).performClick()
        // the prompt has not resolved: nothing re-prepares, no brief, still on the cloud screen
        compose.waitUntil(5_000) { captured.get() != null }
        compose.waitForIdle()
        compose.onNodeWithText("Allow online AI", substring = true).assertIsDisplayed()
        assertTrue("no re-prepare before the grant resolves", compose.onAllNodesWithText("Happy birthday, Asha!", substring = true).fetchSemanticsNodes().isEmpty())
        // the grant succeeds: cloud is on, Atom is unblocked, and only now does the held re-ask run and bring the brief back
        app.prefs.aiAllowCloud = true
        FakeAiProviderService.agentErrorCode = null
        compose.runOnUiThread { captured.get()!!.invoke() }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Happy birthday, Asha!", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Happy birthday, Asha!", substring = true).assertIsDisplayed()
    }

    @Test fun aFailedPreparationShowsAtomsOwnReason() {
        // Atom accepts the prepare but agent.prepared comes back failed with its own explanation (D475, ask #1)
        FakeAiProviderService.agentPreparedStatus = "failed"
        FakeAiProviderService.agentPreparedSummary = "No on-device model is ready in Atom."
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_000_000L)
        val agent = agent()
        compose.setContent { EngramTheme { NudgeScreen(nudgeId, onBack = {}, onGone = {}, agent = agent) } }
        // the failure is named, and Atom's own reason is shown in place of the generic line
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Couldn't get it ready", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("No on-device model is ready in Atom.", substring = true).assertIsDisplayed()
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
