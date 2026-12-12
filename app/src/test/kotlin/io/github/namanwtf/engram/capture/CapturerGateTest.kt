package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The door every outside capture passes: the plain copy of the switches, per source and, for notifications, per app. */
class CapturerGateTest {
    private fun flags(vararg on: String): (String, Boolean) -> Boolean = { key, default -> if (key in on) true else if (key.contains(':')) false else default && key !in setOf("notification", "calendar", "screenshot") }

    private fun notification(app: String?) = NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "hi", "Asha", 1L, direction = Direction.INCOMING, app = app)

    @Test fun aNotificationNeedsTheSourceAndItsAppSwitchedOn() {
        assertTrue(Capturer.allowed(notification("com.chat"), flags("notification", "notification:com.chat")))
        assertFalse(Capturer.allowed(notification("com.mail"), flags("notification", "notification:com.chat")), "another app")
        assertFalse(Capturer.allowed(notification("com.chat"), flags("notification:com.chat")), "the source is off")
        assertFalse(Capturer.allowed(notification(null), flags("notification")), "no app: cannot be checked")
        assertFalse(Capturer.allowed(notification(" "), flags("notification", "notification: ")))
    }

    @Test fun aShareOrTileCaptureNeedsOnlyItsSource() {
        val share = NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "a link", createdAt = 1L)
        assertTrue(Capturer.allowed(share, flags()), "on by default")
        assertFalse(Capturer.allowed(share) { key, _ -> key != "share" }, "switched off")
    }
}
