package io.github.namanwtf.engram

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.nudge.AgentErrorKind
import io.github.namanwtf.engram.core.nudge.AgentOutcome
import io.github.namanwtf.engram.core.nudge.EventSignal
import io.github.namanwtf.engram.core.nudge.NudgeId
import io.github.namanwtf.engram.core.nudge.PrepStatus
import io.github.namanwtf.engram.core.nudge.Signals
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.link.AgentClient
import io.github.namanwtf.engram.link.CallerIdentity
import io.github.namanwtf.engram.link.FakeAiProviderService
import io.github.namanwtf.engram.nudge.NudgeAgent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The on-tap prepare orchestration ([NudgeAgent]) over a real binder: it rebuilds the reminder's signal and fixed wording from the live
 * memory, asks the debug stand-in Atom to prepare, writes down the `preparedId`, and reads the result back (spec 5.1, 5.2).
 */
@RunWith(AndroidJUnit4::class)
class NudgeAgentInstrumentedTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = ctx.applicationContext as EngramApp
    private val store: MemoryStore get() = app.vault.session!!.store
    private val selfCerts get() = CallerIdentity.certs(ctx.packageManager, ctx.packageName)!!
    private fun pinned() = PinnedApp("test provider", ctx.packageName, selfCerts, emptySet())
    private fun agent() = NudgeAgent(app, AgentClient(ctx, { listOf(pinned()) }, FakeAiProviderService.ACTION))

    @Before fun setUp() {
        app.vault.destroy(); app.vault.create(); app.vault.unlock()
        app.prefs.aiAllowCloud = false
        FakeAiProviderService.reset(); FakeAiProviderService.enabled = true
    }

    @After fun tearDown() { FakeAiProviderService.reset(); app.vault.destroy() }

    /** Stores an event, then records and posts the reminder for it; returns the nudge id. (A manual capture, so no source consent is needed; the nudge worker is source-agnostic — it keys off the signal id and the `event` kind.) */
    private fun postEvent(title: String, at: Long): String {
        val id = (store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.EVENT, text = title, title = title, createdAt = 1_000L, dueAt = at, people = listOf("Asha"))) as CaptureResult.Stored).itemId
        val sig = store.eventsBetween(at, at + 1, 8).first { it.id == id }.let { EventSignal.of(it) }
        val day = Signals.dayOf(at)
        val nudgeId = NudgeId.of(sig.id, "event", day, null)
        store.nudges.record(nudgeId, sig.id, "event", day, at)
        store.nudges.markPosted(nudgeId, 1_000L)
        return nudgeId
    }

    private fun awaitUnbound() {
        val until = System.currentTimeMillis() + 10_000
        while (FakeAiProviderService.bound.get() > 0 && System.currentTimeMillis() < until) Thread.sleep(50)
        assertEquals("a binding was left behind", 0, FakeAiProviderService.bound.get())
    }

    @Test fun prepareAsksAtomAndWritesThePreparedId() = runBlocking {
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_000_000L)
        val out = agent().prepare(nudgeId)
        assertEquals("p-1", (out as AgentOutcome.Ok).value.preparedId)
        assertEquals("p-1", store.nudges.get(nudgeId)!!.preparedId)
        awaitUnbound()
    }

    /** The `arguments` object of the one `agent.prepare` request the fake received. */
    private fun prepareArgs(): JsonObject {
        val req = FakeAiProviderService.received.first { it.contains("agent.prepare") }
        return Json.parseToJsonElement(req).jsonObject["params"]!!.jsonObject["arguments"]!!.jsonObject
    }

    @Test fun capturedTextStaysInTheSignalAndTheTitleIsFixed() = runBlocking {
        // §6.8: the person's words (the event title) may appear only inside the signal, never in the fixed title/instruction
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_100_000L)
        agent().prepare(nudgeId)
        val args = prepareArgs()
        assertEquals("the fixed per-kind title, not the event's words", "Your event is coming up", args["title"]!!.jsonPrimitive.content)
        assertFalse("no captured text in the title", args["title"]!!.jsonPrimitive.content.contains("Dinner with Asha"))
        assertFalse("no captured text in the instruction", args["instruction"]!!.jsonPrimitive.content.contains("Dinner with Asha"))
        assertEquals("the words live only in the signal", "Dinner with Asha", args["signal"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        awaitUnbound()
    }

    @Test fun theDefaultPrivacyIsOnDeviceOnly() = runBlocking {
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_150_000L)
        agent().prepare(nudgeId)
        assertEquals("on_device_only", prepareArgs()["privacy"]!!.jsonPrimitive.content)
        awaitUnbound()
    }

    @Test fun onlineAiOnSendsAllowCloud() = runBlocking {
        app.prefs.aiAllowCloud = true
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_200_000L)
        agent().prepare(nudgeId)
        assertEquals("allow_cloud", prepareArgs()["privacy"]!!.jsonPrimitive.content)
        awaitUnbound()
    }

    @Test fun aReminderWhoseEventIsGoneIsGone() = runBlocking {
        // a posted reminder, but no event matches its signal id any more (forgotten or changed)
        val at = 1_765_700_600_000L
        val day = Signals.dayOf(at)
        val signalId = "sg_" + "0".repeat(26)
        val nudgeId = NudgeId.of(signalId, "event", day, null)
        store.nudges.record(nudgeId, signalId, "event", day, at); store.nudges.markPosted(nudgeId, 1_000L)
        val out = agent().prepare(nudgeId)
        assertEquals(AgentErrorKind.GONE, (out as AgentOutcome.Err).error.kind)
        assertTrue("never prepares an event that is not there", FakeAiProviderService.received.isEmpty())
    }

    @Test fun twoEventsAtTheSameStartPickTheRightOne() = runBlocking {
        // two events share the exact start; the nudge is for the second, matched by signal id, never the other
        val at = 1_765_700_700_000L
        store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.EVENT, text = "Standup", title = "Standup", createdAt = 1_000L, dueAt = at))
        val nudgeId = postEvent("Dentist", at)
        agent().prepare(nudgeId)
        assertEquals("the matched event's own title, in the signal", "Dentist", prepareArgs()["signal"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        awaitUnbound()
    }

    @Test fun aPreparedButEndedReminderIsGone() = runBlocking {
        // §5.2 contract: once a prepared reminder ends, reading it back is GONE, not Atom's draft
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_800_000L)
        agent().prepare(nudgeId)
        store.nudges.markEnded(nudgeId, io.github.namanwtf.engram.core.nudge.NudgeOutcome.SWIPE, 3_000L)
        val out = agent().prepared(nudgeId)
        assertEquals(AgentErrorKind.GONE, (out as AgentOutcome.Err).error.kind)
    }

    @Test fun preparedReadsBackWhatAtomMade() = runBlocking {
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_300_000L)
        agent().prepare(nudgeId)
        val p = (agent().prepared(nudgeId) as AgentOutcome.Ok).value
        assertEquals(PrepStatus.READY, p.status)
        assertEquals("A warm note", p.summary)
        assertEquals("Happy birthday, Asha!", p.draft)
        awaitUnbound()
    }

    @Test fun aMissingReminderIsGoneAndBindsNothing() = runBlocking {
        val out = agent().prepare("n_does_not_exist")
        assertEquals(AgentErrorKind.GONE, (out as AgentOutcome.Err).error.kind)
        assertTrue("nothing was sent for a reminder that is not there", FakeAiProviderService.received.isEmpty())
    }

    @Test fun preparedBeforePrepareIsGone() = runBlocking {
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_400_000L)
        val out = agent().prepared(nudgeId) // never prepared
        assertEquals(AgentErrorKind.GONE, (out as AgentOutcome.Err).error.kind)
        assertTrue(FakeAiProviderService.received.isEmpty())
    }

    @Test fun anEndedReminderIsNotPrepared() = runBlocking {
        val nudgeId = postEvent("Dinner with Asha", 1_765_700_500_000L)
        store.nudges.markEnded(nudgeId, io.github.namanwtf.engram.core.nudge.NudgeOutcome.TAP, 2_000L)
        val out = agent().prepare(nudgeId)
        assertEquals(AgentErrorKind.GONE, (out as AgentOutcome.Err).error.kind)
        assertTrue(FakeAiProviderService.received.isEmpty())
    }
}
