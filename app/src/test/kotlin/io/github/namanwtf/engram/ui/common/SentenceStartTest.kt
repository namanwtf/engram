package io.github.namanwtf.engram.ui.common

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** A TASKS row starts with a capital (D276); only its first letter changes, and only on screen. */
class SentenceStartTest {
    private val en = Locale.ENGLISH

    @Test fun aLowerCaseStartIsCapitalised() = assertEquals("Send the deck, for Riya", sentenceStart("send the deck, for Riya", en))

    @Test fun theRestKeepsItsCase() = assertEquals("Ask iPhone support about PNR ABX12K", sentenceStart("ask iPhone support about PNR ABX12K", en))

    @Test fun aCapitalStartIsLeftAlone() = assertEquals("Riya asked about Friday", sentenceStart("Riya asked about Friday", en))

    @Test fun devanagariIsLeftAlone() = assertEquals("डॉक्टर से मिलना है", sentenceStart("डॉक्टर से मिलना है", en))

    @Test fun aQuoteOrDigitFirstIsLeftAlone() {
        assertEquals("\"are we on?\"", sentenceStart("\"are we on?\"", en))
        assertEquals("3 bills to pay", sentenceStart("3 bills to pay", en))
    }

    @Test fun emptyStaysEmpty() = assertEquals("", sentenceStart("", en))
}
