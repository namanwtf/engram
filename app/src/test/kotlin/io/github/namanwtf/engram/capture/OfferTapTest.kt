package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.capture.QuickCaptureActivity.Companion.offerTapped
import kotlin.test.Test
import kotlin.test.assertEquals

/** An offer after a screenshot tapped while a pill is open (D325): what the pill holds is never re-aimed at another screenshot. */
class OfferTapTest {
    private val a = "shot:01JAAAAAAAAAAAAAAAAAAAAAAA"
    private val b = "shot:01JBBBBBBBBBBBBBBBBBBBBBBB"

    @Test fun anotherScreenshotStartsAFreshPill() {
        assertEquals(OfferTap.FRESH, offerTapped(target = a, offered = b, holdsPicture = false))
    }

    @Test fun aTileOrShortcutPillStartsAFreshPillToo() {
        // its words are kept as a note of their own first; they never become the screenshot's
        assertEquals(OfferTap.FRESH, offerTapped(target = null, offered = b, holdsPicture = false))
    }

    @Test fun theSameScreenshotAgainKeepsThePill() {
        assertEquals(OfferTap.SAME, offerTapped(target = a, offered = a, holdsPicture = false))
    }

    @Test fun aPillWithAPictureOfItsOwnIsLeftAlone() {
        assertEquals(OfferTap.IGNORE, offerTapped(target = null, offered = b, holdsPicture = true))
    }
}
