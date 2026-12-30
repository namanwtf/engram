package io.github.namanwtf.engram

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.nudge.ActStatus
import io.github.namanwtf.engram.core.nudge.AgentErrorKind
import io.github.namanwtf.engram.core.nudge.AgentOutcome
import io.github.namanwtf.engram.core.nudge.PrepAction
import io.github.namanwtf.engram.core.nudge.PrepStatus
import io.github.namanwtf.engram.core.nudge.TaskStatus
import io.github.namanwtf.engram.link.AgentClient
import io.github.namanwtf.engram.link.CallerIdentity
import io.github.namanwtf.engram.link.FakeAiProviderService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The worker-call client ([AgentClient]) over a real binder (spec section 5): the debug build's stand-in provider plays Atom.
 * The client must find Atom's provider by meta-data, check package and certificate, bind it explicitly for one call, and
 * unbind; a provider with another key is never bound. Mirrors AiClientInstrumentedTest.
 */
@RunWith(AndroidJUnit4::class)
class AgentClientInstrumentedTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val selfCerts get() = CallerIdentity.certs(ctx.packageManager, ctx.packageName)!!
    private fun pinned(certs: Set<String> = selfCerts) = PinnedApp("test provider", ctx.packageName, certs, emptySet())
    private fun client(vararg apps: PinnedApp) = AgentClient(ctx, { apps.toList() }, FakeAiProviderService.ACTION)

    private fun signal() = buildJsonObject {
        put("id", "sg_abc"); put("kind", "birthday"); put("at", 1_765_700_000_000L)
        put("people", buildJsonArray { add(buildJsonObject { put("name", "Asha"); put("app", "WhatsApp") }) })
    }

    private fun awaitUnbound() {
        val until = System.currentTimeMillis() + 10_000
        while (FakeAiProviderService.bound.get() > 0 && System.currentTimeMillis() < until) Thread.sleep(50)
        assertEquals("the client left a binding behind", 0, FakeAiProviderService.bound.get())
    }

    @Before fun setUp() { FakeAiProviderService.reset(); FakeAiProviderService.enabled = true }
    @After fun tearDown() { FakeAiProviderService.reset() }

    @Test fun locatesTheProviderWithoutBinding() = runBlocking {
        val found = (client(pinned()).locate() as AgentOutcome.Ok).value
        assertEquals(ctx.packageName, found.packageName)
        assertEquals(FakeAiProviderService::class.java.name, found.component.className)
        assertTrue("locating binds nothing", FakeAiProviderService.received.isEmpty())
    }

    @Test fun prepareBindsInitializesAsksAndUnbinds() = runBlocking {
        val r = client(pinned()).prepare("n_1", "birthday", "Asha's birthday", "Wish Asha.", signal())
        assertEquals("p-1", (r as AgentOutcome.Ok).value.preparedId)
        val got = FakeAiProviderService.received
        assertEquals(2, got.size)
        assertTrue(got[0].contains("\"initialize\""))
        assertTrue(got[1].contains("\"agent.prepare\""))
        awaitUnbound()
    }

    @Test fun preparedReadsTheReadyDraft() = runBlocking {
        val p = (client(pinned()).prepared("p-1") as AgentOutcome.Ok).value
        assertEquals(PrepStatus.READY, p.status)
        assertEquals(PrepAction.SEND, p.action)
        assertEquals("Happy birthday, Asha!", p.draft)
        awaitUnbound()
    }

    @Test fun actReturnsAStartedTask() = runBlocking {
        val a = (client(pinned()).act("n_1", "birthday", "t", "i", signal(), draft = "Happy birthday, Asha!", confirmed = true) as AgentOutcome.Ok).value
        assertEquals(ActStatus.STARTED, a.status)
        assertEquals("t-1", a.taskId)
        assertTrue(FakeAiProviderService.received.any { it.contains("\"agent.act\"") && it.contains("\"confirmed\":true") })
        awaitUnbound()
    }

    @Test fun statusReadsTheFinishedTask() = runBlocking {
        val s = (client(pinned()).status("t-1") as AgentOutcome.Ok).value
        assertEquals(TaskStatus.DONE, s.status)
        assertEquals("Sent to Asha on WhatsApp", s.message)
        awaitUnbound()
    }

    @Test fun aBusyErrorCarriesItsRetryAfter() = runBlocking {
        FakeAiProviderService.agentErrorCode = -32006
        FakeAiProviderService.agentRetryAfterMs = 900_000L
        val e = (client(pinned()).act("n_1", "birthday", "t", "i") as AgentOutcome.Err).error
        assertEquals(AgentErrorKind.BUSY, e.kind)
        assertEquals(900_000L, e.retryAfterMs)
        awaitUnbound()
    }

    @Test fun anApprovalErrorCarriesItsAction() = runBlocking {
        FakeAiProviderService.agentErrorCode = -32003
        FakeAiProviderService.agentApproveAction = "io.github.namanwtf.atom.ALLOW"
        val e = (client(pinned()).prepare("n_1", "birthday", "t", "i", signal()) as AgentOutcome.Err).error
        assertEquals(AgentErrorKind.APPROVAL_REQUIRED, e.kind)
        assertEquals("io.github.namanwtf.atom.ALLOW", e.approveAction)
        awaitUnbound()
    }

    @Test fun aProviderWithAnotherKeyIsNeverBound() = runBlocking {
        val impostor = pinned(setOf("0".repeat(64)))
        assertEquals(AgentErrorKind.CERT_MISMATCH, (client(impostor).locate() as AgentOutcome.Err).error.kind)
        assertEquals(AgentErrorKind.CERT_MISMATCH, (client(impostor).prepare("n", "birthday", "t", "i", signal()) as AgentOutcome.Err).error.kind)
        assertTrue(FakeAiProviderService.received.isEmpty())
    }

    @Test fun aBuildWithoutAFingerprintTrustsNothing() = runBlocking {
        assertEquals(AgentErrorKind.UNVERIFIED, (client(pinned(emptySet())).locate() as AgentOutcome.Err).error.kind)
        assertTrue(FakeAiProviderService.received.isEmpty())
    }

    @Test fun aMissingPackageIsNotInstalled() = runBlocking {
        val none = PinnedApp("none", "io.github.namanwtf.not.installed", selfCerts, emptySet())
        assertEquals(AgentErrorKind.NOT_INSTALLED, (client(none).locate() as AgentOutcome.Err).error.kind)
    }

    @Test fun beforeSendCanStopTheCallBeforeAnyBinding() = runBlocking {
        val e = (client(pinned()).prepare("n", "birthday", "t", "i", signal(), beforeSend = { AgentErrorKind.NOT_ALLOWED }) as AgentOutcome.Err).error
        assertEquals(AgentErrorKind.NOT_ALLOWED, e.kind)
        assertTrue("nothing is bound or sent when beforeSend refuses", FakeAiProviderService.received.isEmpty())
    }

    // ---- the deadline / abandon / unbind invariants (section 5: one short binding, never after Engram stops waiting) ----

    @Test fun stopsWaitingAtItsDeadlineAndUnbinds() = runBlocking {
        FakeAiProviderService.mode = FakeAiProviderService.Mode.SLOW // agent.act sleeps 8 s
        val started = System.currentTimeMillis()
        val r = client(pinned()).act("n", "birthday", "t", "i", holdMs = 500)
        assertEquals(AgentErrorKind.DEADLINE, (r as AgentOutcome.Err).error.kind)
        assertTrue("stopped near its own deadline, not the slow answer", System.currentTimeMillis() - started < 7_900)
        awaitUnbound()
    }

    /** Waits until the fake's slow `initialize` (8 s after [started]) has returned, so a late send would have happened by now. */
    private fun waitPastSlowInit(started: Long) {
        val left = started + 9_000 - System.currentTimeMillis()
        if (left > 0) Thread.sleep(left)
    }

    private fun onlyInitialize() {
        val got = FakeAiProviderService.received.toList()
        assertEquals("only initialize reached Atom: $got", 1, got.size)
        assertTrue(got.single().contains("\"initialize\""))
        assertTrue(got.none { it.contains("agent.") })
    }

    @Test fun nothingIsSentAfterTheDeadlineEvenIfInitializeAnswersLate() = runBlocking {
        FakeAiProviderService.mode = FakeAiProviderService.Mode.SLOW_INIT // initialize sleeps 8 s
        val started = System.currentTimeMillis()
        val r = client(pinned()).act("n", "birthday", "t", "i", signal(), holdMs = 500)
        assertEquals(AgentErrorKind.DEADLINE, (r as AgentOutcome.Err).error.kind)
        waitPastSlowInit(started)
        onlyInitialize() // the late initialize must not let the agent.act go out after abandon
        awaitUnbound()
    }

    @Test fun nothingIsSentAfterTheRequestIsCancelled() = runBlocking {
        FakeAiProviderService.mode = FakeAiProviderService.Mode.SLOW_INIT
        val started = System.currentTimeMillis()
        val job = launch(Dispatchers.Default) { client(pinned()).act("n", "birthday", "t", "i", signal()) }
        val until = System.currentTimeMillis() + 5_000
        while (FakeAiProviderService.received.isEmpty() && System.currentTimeMillis() < until) delay(20)
        job.cancelAndJoin()
        waitPastSlowInit(started)
        onlyInitialize()
        awaitUnbound()
    }

    @Test fun aBindFailureIsReportedAndBindsNothing() = runBlocking {
        FakeAiProviderService.enabled = false // onBind returns null
        val r = client(pinned()).prepare("n", "birthday", "t", "i", signal())
        assertEquals(AgentErrorKind.BIND_FAILED, (r as AgentOutcome.Err).error.kind)
        assertTrue(FakeAiProviderService.received.isEmpty())
        awaitUnbound()
    }

    @Test fun aProviderThatThrowsIsFailed() = runBlocking {
        FakeAiProviderService.agentThrows = true
        assertEquals(AgentErrorKind.FAILED, (client(pinned()).status("t-1") as AgentOutcome.Err).error.kind)
        awaitUnbound()
    }
}
