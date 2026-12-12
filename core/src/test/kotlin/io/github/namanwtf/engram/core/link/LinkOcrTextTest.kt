package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Text read from a picture is part of the item's text: a linked app sees it only with the grant for the item's class (D76). */
class LinkOcrTextTest {
    private val cert = "cd".repeat(32)
    private val app = Caller(10002, listOf(CallerPackage("com.example.reader", setOf(cert))))

    private class Host(val f: StoreFixture) : LinkHost {
        override fun store(): MemoryStore = f.store
        override fun enqueue(capture: NewCapture) {}
        override fun now() = f.clock
    }

    private fun setUp(): Pair<StoreFixture, SampleClient> {
        val f = StoreFixture()
        val handler = LinkHandler(Host(f), TrustPolicy(emptyList()), "0.1.0")
        return f to SampleClient("t") { handler.handle(it, app) }
    }

    private fun screenshot(f: StoreFixture): String {
        f.store.consents.set(CaptureSource.SCREENSHOT.wire, true)
        return f.note("", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT, attachments = listOf(NewAttachment("image", "image/png", ByteArray(500) { 1 })))
    }

    private fun everything(found: List<kotlinx.serialization.json.JsonObject>) = found.joinToString("\n") { it.toString() }

    @Test fun anAppWithoutTheClassGetsNoTextReadFromAPicture() {
        val (f, c) = setUp()
        val id = screenshot(f)
        f.store.setImageText(id, null, "zebrapass Your OTP is 482913. Do not share it.", 0.9f, "ppocr-test")
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(id)!!.sensitivity)

        val consents = LinkConsents(f.db) { f.clock }
        consents.grant("com.example.reader", cert, DataClass.READ_PERSONAL) // general and personal, not sensitive
        for (q in listOf("zebrapass", "482913", "otp", "")) {
            val found = c.searchAll(q)
            assertFalse("482913" in everything(found) || "zebrapass" in everything(found), "query '$q' leaked read text: ${everything(found)}")
        }

        consents.grant("com.example.reader", cert, DataClass.READ_SENSITIVE)
        val hit = c.searchAll("zebrapass").single()
        assertEquals(id, hit["id"].toString().trim('"'))
        assertTrue("zebrapass" in hit["snippet"].toString(), hit.toString())
    }

    @Test fun aPersonalScreenshotsTextNeedsThePersonalClass() {
        val (f, c) = setUp()
        val id = screenshot(f)
        f.store.setImageText(id, null, "quokkameeting with Asha on Friday", 0.9f, "ppocr-test")
        assertEquals(Sensitivity.PERSONAL, f.store.getItem(id)!!.sensitivity)

        val consents = LinkConsents(f.db) { f.clock }
        consents.grant("com.example.reader", cert, DataClass.READ_GENERAL)
        assertTrue(c.searchAll("quokkameeting").isEmpty())
        assertFalse("quokkameeting" in everything(c.searchAll("")))

        consents.grant("com.example.reader", cert, DataClass.READ_PERSONAL)
        val hit = c.searchAll("quokkameeting").single()
        assertTrue("quokkameeting" in hit["snippet"].toString(), hit.toString())
    }
}
