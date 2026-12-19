package io.github.namanwtf.engram.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Open link" finds a web address by Latin edges, the same on the JVM and on the phone (D410). */
class LinkInTest {
    @Test fun aLinkWithSpaceAroundIt() = assertEquals("https://example.in/a", linkIn("see https://example.in/a."))

    @Test fun aLinkGluedToHindiIsStillALink() {
        assertEquals("https://example.in/a", linkIn("देखेंhttps://example.in/a"))
        assertEquals("https://example.in/a", linkIn("यहाँhttps://example.in/a"))
    }

    @Test fun aLinkGluedToALatinWordIsNot() = assertNull(linkIn("xhttps://example.in/a"))
}
