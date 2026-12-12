package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Notification text reaches another app only through the read class of its sensitivity, the same rule as every other source: an app
 * without that grant gets no notification item, no snippet and no text, and one-time codes and bank messages need the sensitive class.
 */
class NotificationLinkTest {
    private val cert = "cd".repeat(32)
    private val app = Caller(10002, listOf(CallerPackage("com.example.reader", setOf(cert))))

    private class Host(val f: StoreFixture) : LinkHost {
        override fun store(): MemoryStore = f.store
        override fun enqueue(capture: NewCapture) = Unit
        override fun now() = f.clock
    }

    private fun post(f: StoreFixture, app: String, text: String, title: String): String =
        (f.store.capture(NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, text, title, f.clock, direction = Direction.INCOMING, app = app, actor = "notification")) as CaptureResult.Stored).itemId

    @Test fun anAppWithoutTheGrantGetsNoNotificationText() {
        val f = StoreFixture()
        f.store.consents.set("notification", true)
        f.store.consents.set("notification:com.chat", true)
        f.store.consents.set("notification:com.bank", true)
        val chat = post(f, "com.chat", "the quokkaplan for Friday is ready", "Asha")
        val otp = post(f, "com.bank", "482913 is your quokkaplan OTP", "Bank")
        assertEquals(Sensitivity.PERSONAL, f.store.getItem(chat)!!.sensitivity, "a notification is never general by default")
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(otp)!!.sensitivity)
        val general = f.note("quokkaplan general note").also { f.store.updateItem(it, sensitivity = Sensitivity.GENERAL) }

        val handler = LinkHandler(Host(f), TrustPolicy(emptyList()), "0.1.0")
        val c = SampleClient("t") { handler.handle(it, app) }
        val consents = LinkConsents(f.db) { f.clock }

        // no grant at all: nothing, not even whether something matched
        assertFailsWith<LinkException> { c.searchAll("quokkaplan") }
        assertFailsWith<LinkException> { c.get(chat) }

        // general only: the general note, no notification, and no notification words in what comes back
        consents.grant(app.label, cert, DataClass.READ_GENERAL)
        val seen = c.searchAll("quokkaplan")
        assertEquals(listOf(general), seen.map { it["id"]!!.jsonPrimitive.content })
        assertTrue(seen.none { it.toString().contains("Friday") || it.toString().contains("482913") || it["source"]!!.jsonPrimitive.content == "notification" })
        assertEquals(DataClass.READ_PERSONAL, assertFailsWith<LinkException> { c.get(chat) }.dataClass)

        // personal: the chat message, never the one-time code
        consents.grant(app.label, cert, DataClass.READ_PERSONAL)
        val personal = c.searchAll("quokkaplan").map { it["id"]!!.jsonPrimitive.content }.toSet()
        assertEquals(setOf(general, chat), personal)
        assertEquals(DataClass.READ_SENSITIVE, assertFailsWith<LinkException> { c.get(otp) }.dataClass)

        // switched off again: the notification text is gone for that app
        consents.revoke(app.label, DataClass.READ_PERSONAL)
        assertEquals(listOf(general), c.searchAll("quokkaplan").map { it["id"]!!.jsonPrimitive.content })
    }
}
