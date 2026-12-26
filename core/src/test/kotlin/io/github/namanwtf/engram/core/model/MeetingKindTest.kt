package io.github.namanwtf.engram.core.model

import io.github.namanwtf.engram.core.voice.VoiceFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A meeting (D451) is its own kind, but it is handled like a voice note: not local-only, so Atom may read and summarise it. */
class MeetingKindTest {
    @Test fun itParsesByWire() {
        assertEquals(ItemKind.MEETING, ItemKind.parse("meeting"))
        assertEquals("meeting", ItemKind.MEETING.wire)
    }

    @Test fun aMeetingIsNotLocalOnly() {
        // not in the local-only kinds, and its source (voice) is not a local-only source: so it is eligible for the Atom digest
        assertFalse(LocalOnly.isLocalOnly(ItemKind.MEETING, CaptureSource.VOICE))
    }

    @Test fun theMeetingCapIsHalfAnHour() {
        assertEquals(1_800, VoiceFormat.MEETING_MAX_SECONDS)
        assertEquals(VoiceFormat.SAMPLE_RATE * 1_800, VoiceFormat.MEETING_MAX_SAMPLES)
    }
}
