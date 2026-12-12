package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationRulesTest {
    private val own = "io.github.namanwtf.engram"
    private val allowed = setOf("com.chat", "com.bank")

    private fun n(
        key: String = "0|com.chat|1|null|10", pkg: String = "com.chat", title: String? = "Asha", text: String? = "can you send the deck?",
        big: String? = null, messaging: Boolean = true,
    ) = PostedNotification(key, pkg, 1_000L, title, text, big, messaging = messaging)

    private fun decide(p: PostedNotification, sourceOn: Boolean = true, dedupe: NotificationDedupe = NotificationDedupe()) =
        NotificationRules.decide(p, own, sourceOn, { it in allowed }, dedupe)

    private fun skipped(p: PostedNotification, sourceOn: Boolean = true) = (decide(p, sourceOn) as NotificationDecision.Skip).why

    @Test fun aChatMessageFromAnAllowedAppIsKeptWithOnlyItsTitleTextAppAndTime() {
        val c = (decide(n()) as NotificationDecision.Keep).capture
        assertEquals(CaptureSource.NOTIFICATION, c.source)
        assertEquals(ItemKind.MESSAGE, c.kind)
        assertEquals("Asha", c.title)
        assertEquals("can you send the deck?", c.text)
        assertEquals("com.chat", c.app)
        assertEquals(1_000L, c.createdAt)
        assertEquals(Direction.INCOMING, c.direction)
        assertEquals("Asha", c.sender)
        assertEquals("com.chat|Asha", c.thread)
        assertTrue(c.attachments.isEmpty())
    }

    @Test fun nothingFromAnAppThatIsNotOnTheList() {
        assertEquals(SkipReason.APP_NOT_ALLOWED, skipped(n(pkg = "com.shop")))
    }

    @Test fun nothingWhileTheSourceIsOff() {
        assertEquals(SkipReason.SOURCE_OFF, skipped(n(), sourceOn = false))
    }

    @Test fun neverItsOwnNotificationsNorTheDebugBuilds() {
        assertEquals(SkipReason.OWN_APP, skipped(n(pkg = own)))
        assertEquals(SkipReason.OWN_APP, skipped(n(pkg = "$own.debug")))
    }

    @Test fun ongoingForegroundSummaryAndMediaAreSkipped() {
        assertEquals(SkipReason.ONGOING, skipped(n().copy(ongoing = true)))
        assertEquals(SkipReason.FOREGROUND_SERVICE, skipped(n().copy(foregroundService = true)))
        assertEquals(SkipReason.GROUP_SUMMARY, skipped(n().copy(groupSummary = true)))
        assertEquals(SkipReason.MEDIA, skipped(n().copy(media = true)))
    }

    @Test fun contentHiddenByAndroidIsDroppedWhole() {
        assertEquals(SkipReason.HIDDEN_BY_SYSTEM, skipped(n(pkg = "com.bank", title = "Bank", text = "123456 is your OTP").copy(secret = true)))
        assertEquals(SkipReason.HIDDEN_BY_SYSTEM, skipped(n(pkg = "com.bank", title = "Bank", text = "Sensitive notification content hidden").copy(redacted = true)))
    }

    @Test fun emptyNotificationsAreSkipped() {
        assertEquals(SkipReason.EMPTY, skipped(n(title = null, text = null)))
        assertEquals(SkipReason.EMPTY, skipped(n(title = "  ", text = "\u0000 \n ")))
    }

    @Test fun theSameContentUnderTheSameKeyIsKeptOnce() {
        val d = NotificationDedupe()
        assertIs<NotificationDecision.Keep>(decide(n(), dedupe = d))
        assertEquals(SkipReason.DUPLICATE, (decide(n(), dedupe = d) as NotificationDecision.Skip).why)
        // a new message in the same conversation is new content
        assertIs<NotificationDecision.Keep>(decide(n(text = "and the budget too"), dedupe = d))
        // the same words under another key are another notification
        assertIs<NotificationDecision.Keep>(decide(n(key = "0|com.chat|2|null|10", text = "and the budget too"), dedupe = d))
        // a notification that is skipped for another reason does not use up the key
        val e = NotificationDedupe()
        decide(n().copy(ongoing = true), dedupe = e)
        assertIs<NotificationDecision.Keep>(decide(n(), dedupe = e))
    }

    @Test fun dedupeIsBounded() {
        val d = NotificationDedupe(capacity = 2)
        assertTrue(!d.repeated("a", 1)); assertTrue(!d.repeated("b", 1)); assertTrue(!d.repeated("c", 1))
        assertTrue(!d.repeated("a", 1), "the oldest key was dropped")
        assertTrue(d.repeated("c", 1))
    }

    @Test fun bigTextIsUsedOnceAndShortTextKeptWhenItIsNotPartOfIt() {
        val c1 = (decide(n(text = "Your order", big = "Your order #123 has shipped and arrives Friday")) as NotificationDecision.Keep).capture
        assertEquals("Your order #123 has shipped and arrives Friday", c1.text)
        val c2 = (decide(n(text = "2 new messages", big = "Asha: lunch?\nRavi: yes")) as NotificationDecision.Keep).capture
        assertEquals("2 new messages\nAsha: lunch?\nRavi: yes", c2.text)
    }

    @Test fun aNonChatNotificationHasNoSenderSoItsTitleIsNotTakenForAPerson() {
        val c = (decide(n(pkg = "com.bank", title = "Account update", text = "Rs 500 debited", messaging = false)) as NotificationDecision.Keep).capture
        assertNull(c.sender)
        assertNull(c.thread)
        assertEquals("Account update", c.title)
    }

    @Test fun aConversationIdIsTheThread() {
        val c = (decide(n().copy(conversation = "chat-42")) as NotificationDecision.Keep).capture
        assertEquals("com.chat|chat-42", c.thread)
    }

    @Test fun longTextIsCutAndControlCharactersGo() {
        val c = (decide(n(text = "a\u0007b   c\n\n\n\nd" + "x".repeat(10_000))) as NotificationDecision.Keep).capture
        assertTrue(c.text.length <= NotificationRules.MAX_TEXT)
        assertTrue(c.text.startsWith("a b c\n\nd"))
    }
}
