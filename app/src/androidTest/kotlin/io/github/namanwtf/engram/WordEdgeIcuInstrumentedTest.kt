package io.github.namanwtf.engram

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.namanwtf.engram.core.extract.WordEdgeCases
import io.github.namanwtf.engram.ui.common.linkIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The word-edge cases run on the phone's regex engine (ICU), with the expectations the JVM tests hold (`WordEdgeTest`), so the two
 * engines are seen to agree on what is sensitive, a promise and a deadline next to Hindi (D410). No setup: pure functions.
 */
@RunWith(AndroidJUnit4::class)
class WordEdgeIcuInstrumentedTest {
    @Test fun everyCaseReadsAsOnTheJvm() {
        assertEquals(emptyList<String>(), WordEdgeCases.failures())
    }

    @Test fun aLinkGluedToHindiIsALinkHereToo() {
        assertEquals("https://example.in/a", linkIn("देखेंhttps://example.in/a"))
        assertNull(linkIn("xhttps://example.in/a"))
    }
}
