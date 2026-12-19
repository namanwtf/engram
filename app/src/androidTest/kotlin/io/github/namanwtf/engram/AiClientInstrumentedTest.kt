package io.github.namanwtf.engram

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiFlow
import io.github.namanwtf.engram.core.ai.AiOutcome
import io.github.namanwtf.engram.core.ai.AiPlan
import io.github.namanwtf.engram.core.ai.AiPrivacy
import io.github.namanwtf.engram.core.ai.AiProtocol
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.core.ai.AiTask
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.link.AiClient
import io.github.namanwtf.engram.link.CallerIdentity
import io.github.namanwtf.engram.link.FakeAiProviderService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The AI provider client over a real binder (D117): the stand-in provider of the debug build plays Atom. The client must find the
 * service by its meta-data, check package and certificate, bind it explicitly, ask, and unbind; a provider with another key is never
 * bound.
 */
@RunWith(AndroidJUnit4::class)
class AiClientInstrumentedTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val selfCerts get() = CallerIdentity.certs(ctx.packageManager, ctx.packageName)!!
    private fun pinned(certs: Set<String> = selfCerts) = PinnedApp("test provider", ctx.packageName, certs, emptySet())
    private fun client(vararg apps: PinnedApp) = AiClient(ctx, { apps.toList() }, FakeAiProviderService.ACTION)

    private fun item(id: String, text: String, s: Sensitivity = Sensitivity.GENERAL, kind: ItemKind = ItemKind.NOTE, source: CaptureSource = CaptureSource.MANUAL) =
        Item(id, kind, source, 1L, 1L, "", text, null, s, Direction.SELF, null, null, null, "active")

    private val items = listOf(item("A1", "Flight to Pune on Friday at 9:40"), item("S1", "OTP 482913 for your bank", Sensitivity.SENSITIVE), item("B2", "Hotel near the station"))

    /** A request of the items above with "Use Atom's AI" on: always `on_device_only` (D370). */
    private fun plan(of: List<Item> = items): AiPlan =
        (AiFlow.plan(AiTask.ANSWER, of, AiSettings(on = true), "when is my flight?") as AiOutcome.Ok).value

    /** The `ai.generate` requests the fake received. */
    private fun generates() = FakeAiProviderService.received.filter { it.contains("\"ai.generate\"") }

    private fun awaitUnbound() {
        val until = System.currentTimeMillis() + 10_000
        while (FakeAiProviderService.bound.get() > 0 && System.currentTimeMillis() < until) Thread.sleep(50)
        assertEquals("the client left a binding behind", 0, FakeAiProviderService.bound.get())
    }

    @Before fun setUp() { FakeAiProviderService.reset(); FakeAiProviderService.enabled = true }

    @After fun tearDown() { FakeAiProviderService.reset() }

    @Test fun findsTheServiceThatOffersTheAiRole() = runBlocking {
        // the fake has its own action (Engram keeps exactly one Cosmos Link service); the client finds it by that action and meta-data
        val found = (client(pinned()).locate() as AiOutcome.Ok).value
        assertEquals(ctx.packageName, found.packageName)
        assertEquals(FakeAiProviderService::class.java.name, found.component.className)
        assertTrue("locating binds nothing", FakeAiProviderService.received.isEmpty())
    }

    @Test fun infoBindsAsksAndUnbinds() = runBlocking {
        val r = client(pinned()).info()
        val info = (r.outcome as AiOutcome.Ok).value
        assertEquals(listOf("fake-local", "fake-cloud"), info.models.map { it.id })
        assertEquals("Example AI", info.cloud.single().provider)
        awaitUnbound()
    }

    @Test fun generateSendsOnlyWhatIsAllowedAndChecksTheAnswer() = runBlocking {
        val p = plan()
        val sent = client(pinned()).generate(p)
        val a = (sent.outcome as AiOutcome.Ok).value
        assertTrue(sent.handedOver)
        assertEquals("Fake answer from 2 items", a.text)
        assertEquals(AiWhere.ON_DEVICE, a.where)
        assertEquals(listOf("A1"), a.citations) // the id the provider made up is dropped
        assertEquals(1, a.dropped)
        val requests = FakeAiProviderService.received
        assertEquals(2, requests.size)
        assertTrue(requests[0].contains("\"initialize\""))
        assertTrue(requests[1].contains("\"ai.generate\""))
        assertFalse("a sensitive item never leaves Engram", requests.any { it.contains("482913") })
        awaitUnbound()
    }

    @Test fun aProviderWithAnotherKeyIsNeverBound() = runBlocking {
        val impostor = pinned(setOf("0".repeat(64)))
        assertEquals(AiErrorKind.CERT_MISMATCH, (client(impostor).locate() as AiOutcome.Err).error.kind)
        val sent = client(impostor).generate(plan())
        assertEquals(AiErrorKind.CERT_MISMATCH, (sent.outcome as AiOutcome.Err).error.kind)
        assertFalse(sent.handedOver)
        assertTrue(FakeAiProviderService.received.isEmpty())
        assertNull("nor offered for Open in Atom", client(impostor).shareTarget())
    }

    @Test fun aBuildWithoutAFingerprintTrustsNothing() = runBlocking {
        assertEquals(AiErrorKind.UNVERIFIED, (client(pinned(emptySet())).locate() as AiOutcome.Err).error.kind)
        assertTrue(FakeAiProviderService.received.isEmpty())
    }

    @Test fun aMissingPackageIsNotInstalled() = runBlocking {
        val none = PinnedApp("none", "io.github.namanwtf.not.installed", selfCerts, emptySet())
        assertEquals(AiErrorKind.NOT_INSTALLED, (client(none).locate() as AiOutcome.Err).error.kind)
    }

    @Test fun everyRequestAsksForOnDeviceOnly() = runBlocking {
        // the person's notes, a message someone sent and a notification: all on the device, never allow_cloud (D370, D371)
        val message = item("M1", "Dinner at ours on Saturday?", Sensitivity.PERSONAL, ItemKind.MESSAGE, CaptureSource.SHARE).copy(direction = Direction.INCOMING, sender = "Asha")
        val notification = item("N1", "Your parcel is out for delivery", Sensitivity.PERSONAL, ItemKind.MESSAGE, CaptureSource.NOTIFICATION)
        val p = plan(items + message + notification)
        assertEquals(AiPrivacy.ON_DEVICE_ONLY, p.privacy)
        assertTrue((client(pinned()).generate(p).outcome) is AiOutcome.Ok)
        val sent = generates().single()
        assertTrue(sent.contains("\"privacy\":\"on_device_only\""))
        assertFalse(sent.contains("allow_cloud"))
        assertTrue("a message someone sent may go on the device", sent.contains("Dinner at ours"))
        awaitUnbound()
    }

    @Test fun aCloudAnswerIsRefused() = runBlocking {
        FakeAiProviderService.mode = FakeAiProviderService.Mode.CLOUD_ANSWER
        val r = client(pinned()).generate(plan())
        val e = (r.outcome as AiOutcome.Err).error
        assertEquals(AiErrorKind.PRIVACY_BROKEN, e.kind)
        assertEquals(AiWhere.CLOUD, e.where)
        awaitUnbound()
    }

    @Test fun cloudRefusedIsAtomNotSetUp() = runBlocking {
        // an Atom with no on-device model refuses the on_device_only request: shown as not set up, nothing else is tried
        FakeAiProviderService.mode = FakeAiProviderService.Mode.CLOUD_REFUSED
        assertEquals(AiErrorKind.CLOUD_REFUSED, (client(pinned()).generate(plan()).outcome as AiOutcome.Err).error.kind)
        assertEquals(1, generates().size)
        awaitUnbound()
    }

    @Test fun aSensitiveItemIsNeverSent() = runBlocking {
        val p = plan()
        assertFalse("S1" in p.packed.ids)
        client(pinned()).generate(p)
        assertTrue(generates().isNotEmpty())
        assertFalse(FakeAiProviderService.received.any { it.contains("482913") || it.contains("\"S1\"") })
        awaitUnbound()
    }

    @Test fun aCallOrAStayIsNeverSent() = runBlocking {
        val call = item("C1", "Call with Priya Rao, 12 minutes", Sensitivity.PERSONAL, ItemKind.CALL, CaptureSource.CALL_LOG)
        val stay = item("P1", "Stayed at Koramangala office", Sensitivity.PERSONAL, ItemKind.STAY, CaptureSource.PLACES)
        assertEquals(AiErrorKind.NOTHING_TO_SEND, (AiFlow.plan(AiTask.ANSWER, listOf(call, stay), AiSettings(on = true), "who?") as AiOutcome.Err).error.kind)
        val p = plan(items + call + stay)
        assertEquals(setOf("A1", "B2"), p.packed.ids.toSet())
        client(pinned()).generate(p)
        assertFalse(FakeAiProviderService.received.any { it.contains("Priya Rao") || it.contains("Koramangala") })
        awaitUnbound()
    }

    @Test fun providerErrorsAreMapped() = runBlocking {
        FakeAiProviderService.mode = FakeAiProviderService.Mode.BUSY
        assertEquals(AiErrorKind.BUSY, (client(pinned()).generate(plan()).outcome as AiOutcome.Err).error.kind)
        awaitUnbound()
    }

    @Test fun theClientStopsWaitingAtItsDeadlineAndUnbinds() = runBlocking {
        FakeAiProviderService.mode = FakeAiProviderService.Mode.SLOW
        val started = System.currentTimeMillis()
        val sent = client(pinned()).generate(plan(), deadlineMs = 500)
        assertEquals(AiErrorKind.DEADLINE, (sent.outcome as AiOutcome.Err).error.kind)
        assertTrue(System.currentTimeMillis() - started < 7_900)
        awaitUnbound()
    }

    /** Waits until the fake's slow `initialize` (8 s after [started]) has returned, so a late send would have happened by now. */
    private fun waitPastSlowInit(started: Long) {
        val left = started + 9_000 - System.currentTimeMillis()
        if (left > 0) Thread.sleep(left)
    }

    private fun onlyInitialize() {
        val got = FakeAiProviderService.received.toList()
        assertEquals("only initialize reached the provider: $got", 1, got.size)
        assertTrue(got.single().contains("\"initialize\""))
        assertTrue(got.none { it.contains("ai.generate") || it.contains("Flight to Pune") })
    }

    @Test fun nothingIsSentAfterTheDeadlineEvenIfInitializeAnswersLate() = runBlocking {
        FakeAiProviderService.mode = FakeAiProviderService.Mode.SLOW_INIT
        val started = System.currentTimeMillis()
        val handed = java.util.concurrent.atomic.AtomicBoolean(false)
        val sent = client(pinned()).generate(plan(), deadlineMs = 500, onHandedOver = { handed.set(true) })
        assertEquals(AiErrorKind.DEADLINE, (sent.outcome as AiOutcome.Err).error.kind)
        assertFalse(sent.handedOver)
        waitPastSlowInit(started)
        onlyInitialize()
        assertFalse("the late initialize must not report a hand-over", handed.get())
        awaitUnbound()
    }

    @Test fun nothingIsSentAfterTheRequestIsCancelled() = runBlocking {
        FakeAiProviderService.mode = FakeAiProviderService.Mode.SLOW_INIT
        val started = System.currentTimeMillis()
        val handed = java.util.concurrent.atomic.AtomicBoolean(false)
        val job = launch(Dispatchers.Default) { client(pinned()).generate(plan(), onHandedOver = { handed.set(true) }) }
        val until = System.currentTimeMillis() + 5_000
        while (FakeAiProviderService.received.isEmpty() && System.currentTimeMillis() < until) delay(20)
        job.cancelAndJoin()
        waitPastSlowInit(started)
        onlyInitialize()
        assertFalse(handed.get())
        awaitUnbound()
    }

    @Test fun nothingIsBoundWhenTheAuditRowCannotBeWritten() = runBlocking {
        for (kind in listOf(AiErrorKind.NOT_LOGGED, AiErrorKind.LOCKED, AiErrorKind.FORGOTTEN)) {
            val sent = client(pinned()).generate(plan(), beforeSend = { kind })
            assertEquals(kind, (sent.outcome as AiOutcome.Err).error.kind)
            assertFalse(sent.handedOver)
        }
        assertTrue(FakeAiProviderService.received.isEmpty())
    }

    @Test fun nothingIsSentWhenAnItemIsForgottenBeforeTheHandOver() = runBlocking {
        val handed = java.util.concurrent.atomic.AtomicBoolean(false)
        val sent = client(pinned()).generate(plan(), mayHandOver = { false }, onHandedOver = { handed.set(true) })
        assertEquals(AiErrorKind.FORGOTTEN, (sent.outcome as AiOutcome.Err).error.kind)
        assertFalse(sent.handedOver)
        assertFalse(handed.get())
        onlyInitialize()
        awaitUnbound()
    }

    @Test fun engramHasExactlyOneCosmosLinkService() {
        val link = ctx.packageManager.queryIntentServices(android.content.Intent(AiProtocol.ACTION).setPackage(ctx.packageName), 0)
        assertEquals(1, link.size)
        assertNull("the real provider offers no AI role", AiClient.aiService(ctx.packageManager, ctx.packageName))
    }

    @Test fun openInAtomNeedsTheSameCheck() = runBlocking {
        // Engram's own share screen takes text, so the test package stands in for Atom's
        assertEquals(ctx.packageName, client(pinned()).shareTarget())
        assertNull(client(pinned(emptySet())).shareTarget())
    }
}
