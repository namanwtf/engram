package io.github.namanwtf.engram.core.extract

import kotlin.test.Test
import kotlin.test.assertEquals

class WordEdgeTest {
    @Test fun everyCaseReadsAsExpectedOnTheJvm() {
        assertEquals(emptyList(), WordEdgeCases.failures(), "the cases the phone's engine runs too (D410)")
    }
}
