package io.github.namanwtf.engram

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiFlow
import io.github.namanwtf.engram.core.ai.AiMode
import io.github.namanwtf.engram.core.ai.AiOutcome
import io.github.namanwtf.engram.core.ai.AiPlan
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
    private fun client(vararg apps: PinnedApp) = AiClient(ctx) { apps.toList() }

    private fun item(id: String, text: String, s: Sensitivity = Sensitivity.GENERAL) =
        Item(id, ItemKind.NOTE, CaptureSource.MANUAL, 1L, 1L, "", text, null, s, Direction.SELF, null, null, null, "active")

    private fun plan(mode: AiMode = AiMode.ON_DEVICE): AiPlan {
        val items = listOf(item("A1", "Flight to Pune on Friday at 9:40"), item("S1", "OTP 482913 for your bank", Sensitivity.SENSITIVE), item("B2", "Hotel near the station"))
        return (AiFlow.plan(AiTask.ANSWER, items, AiSettings(mode), "when is my flight?") as AiOutcome.Ok).value
    }

    private fun awaitUnbound() {
        val until = System.currentTimeMillis() + 10_000
        while (FakeAiProviderService.bound.get() > 0 && System.currentTimeMillis() < until) Thread.sleep(50)
        assertEquals("the client left a binding behind", 0, FakeAiProviderService.bound.get())
    }

    @Before fun setUp() { FakeAiProviderService.reset(); FakeAiProviderService.enabled = true }

    @After fun tearDown() { FakeAiProviderService.reset() }

    @Test fun findsTheServiceThatOffersTheAiRole() = runBlocking {
        // the package also has the Cosmos Link provider service, which has no AI meta-data: it must not be picked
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

    @Test fun aCloudAnswerToAnOnDeviceRequestIsRefused() = runBlocking {
        FakeAiProviderService.mode = FakeAiProviderService.Mode.CLOUD_ANSWER
        assertEquals(AiErrorKind.PRIVACY_BROKEN, (client(pinned()).generate(plan(AiMode.ON_DEVICE)).outcome as AiOutcome.Err).error.kind)
        assertEquals(AiWhere.CLOUD, (client(pinned()).generate(plan(AiMode.CLOUD)).outcome as AiOutcome.Ok).value.where)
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

    @Test fun openInAtomNeedsTheSameCheck() = runBlocking {
        // Engram's own share screen takes text, so the test package stands in for Atom's
        assertEquals(ctx.packageName, client(pinned()).shareTarget())
        assertNull(client(pinned(emptySet())).shareTarget())
    }
}
