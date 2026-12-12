package io.github.namanwtf.engram

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.cosmos.ICosmosProvider
import io.github.namanwtf.engram.core.link.LinkException
import io.github.namanwtf.engram.core.link.SampleClient
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The provider over a real Binder: the sample client binds the service the way another Cosmos app would, a debug build trusts itself,
 * and the same calls are made as in the contract (spec/cosmos-link-v1.md).
 */
@RunWith(AndroidJUnit4::class)
class CosmosLinkInstrumentedTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = ctx.applicationContext as EngramApp
    private var conn: ServiceConnection? = null
    private lateinit var provider: ICosmosProvider

    @Before fun setUp() {
        app.vault.destroy()
        app.vault.create()
        val latch = CountDownLatch(1)
        // the way a client binds: the action, then an explicit component of the package it verified
        val intent = Intent("io.github.namanwtf.cosmos.action.LINK").setPackage(ctx.packageName)
        val found = ctx.packageManager.queryIntentServices(intent, 0).single()
        intent.setComponent(ComponentName(found.serviceInfo.packageName, found.serviceInfo.name))
        val c = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName, b: IBinder) { provider = ICosmosProvider.Stub.asInterface(b); latch.countDown() }
            override fun onServiceDisconnected(n: ComponentName) {}
        }
        conn = c
        assertTrue(ctx.bindService(intent, c, Context.BIND_AUTO_CREATE))
        assertTrue(latch.await(10, TimeUnit.SECONDS))
    }

    @After fun tearDown() { conn?.let { ctx.unbindService(it) }; app.vault.destroy() }

    private fun client() = SampleClient("instrumented") { provider.call(it) }

    @Test fun captureSearchGetAndForgetOverBinder() {
        val c = client()
        assertEquals("engram", c.initialize()["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        val id = c.capture("Book the dentist for Monday, ask for Dr. Rao", title = "Dentist")["id"]!!.jsonPrimitive.content
        val hits = c.searchAll("dentist")
        assertEquals(listOf(id), hits.map { it["id"]!!.jsonPrimitive.content })
        assertEquals("Dentist", c.get(id)["title"]!!.jsonPrimitive.content)
        assertEquals("pending_confirmation", c.forget(id)["status"]!!.jsonPrimitive.content)
        assertEquals(1, c.searchAll("dentist").size) // nothing is deleted until the user taps
    }

    @Test fun lockedMemoryQueuesCapturesAndRefusesReads() {
        val c = client()
        app.vault.lock()
        try { c.searchAll("x"); fail("a locked memory must not answer") } catch (e: LinkException) { assertEquals(-32001, e.code) }
        assertEquals("queued", c.capture("Left while locked")["status"]!!.jsonPrimitive.content)
        app.vault.unlock()
        app.vault.drain()
        assertEquals(1, c.searchAll("locked").size)
    }

    @Test fun cardsAreProducedWithoutAnyOtherApp() {
        val store = app.vault.session!!.store
        store.capture(
            NewCapture(CaptureSource.MANUAL, ItemKind.MESSAGE, "Hi! Can you send me the deck by tomorrow?", createdAt = System.currentTimeMillis() - 3 * 86_400_000L,
                direction = io.github.namanwtf.engram.core.extract.Direction.INCOMING, sender = "Asha", thread = "chat-1"),
        )
        val cards = client().cardsAll()
        assertTrue("expected a reply-owed card, got $cards", cards.any { it["kind"]!!.jsonPrimitive.content == "reply_owed" && it["reason"]!!.jsonPrimitive.content.isNotBlank() })
    }

    @Test fun filesAreOpenedDecryptedThroughAPipe() {
        val store = app.vault.session!!.store
        val bytes = ByteArray(5000) { (it * 7).toByte() }
        store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.PHOTO, "a photo of a receipt", createdAt = System.currentTimeMillis(), attachments = listOf(NewAttachment("image", "image/png", bytes))))
        val item = client().searchAll("receipt").single()
        val uri = item["attachments"]!!.jsonArray[0].jsonObject["uri"]!!.jsonPrimitive.content
        val pfd = provider.open(uri)!!
        val got = android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        assertArrayEquals(bytes, got)
        assertEquals(null, provider.open("engram://file/does-not-exist"))
        assertEquals(null, provider.open("file:///etc/passwd"))
    }
}
