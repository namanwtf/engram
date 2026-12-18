package io.github.namanwtf.engram.core.crypto

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventDetails
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EnvelopeTest {
    @Test fun roundTripThroughSealedBox() {
        val kp = SealedBox.generateKeyPair()
        val c = NewCapture(CaptureSource.SHARE, ItemKind.WEB, "https://example.org/a — नमस्ते", "Title", 1234L, Sensitivity.GENERAL, Direction.INCOMING, "Asha", "com.chat", "t1", 99L, listOf("Asha"),
            listOf(NewAttachment("image", "image/png", ByteArray(70_000) { it.toByte() }), NewAttachment("audio", "audio/wav", ByteArray(3) { 1 })), "share")
        val sealed = Envelope.seal(kp.public.encoded, c)
        val back = Envelope.open(kp.private.encoded, kp.public.encoded, sealed)
        assertEquals(c.copy(attachments = emptyList()), back.copy(attachments = emptyList()))
        assertEquals(2, back.attachments.size)
        assertContentEquals(c.attachments[0].bytes, back.attachments[0].bytes)
        assertEquals("audio/wav", back.attachments[1].mime)
    }

    @Test fun aCalendarCaptureKeepsItsKeyAndEventFacts() {
        val kp = SealedBox.generateKeyPair()
        val c = NewCapture(
            CaptureSource.CALENDAR, ItemKind.EVENT, "Room 4", "Design review", 10L, dueAt = 20L, sourceKey = "calendar:1:7:20",
            event = EventDetails("1", 7, 20L, 30L, false, "Room 4", listOf("Asha Sharma")),
        )
        assertEquals(c, Envelope.open(kp.private.encoded, kp.public.encoded, Envelope.seal(kp.public.encoded, c)))
    }

    @Test fun aNoteForAScreenshotKeepsTheScreenshotsKeyAndAnOlderEnvelopeReadsAsNone() {
        val kp = SealedBox.generateKeyPair()
        val c = NewCapture(CaptureSource.VOICE, ItemKind.VOICE, "", "ask about the fare", 10L, attachTo = "shot:01J9ZQ",
            attachments = listOf(NewAttachment("audio", "audio/wav", ByteArray(8) { 3 })))
        val back = Envelope.open(kp.private.encoded, kp.public.encoded, Envelope.seal(kp.public.encoded, c))
        assertEquals("shot:01J9ZQ", back.attachTo)
        assertEquals(c.copy(attachments = emptyList()), back.copy(attachments = emptyList()))
        // an envelope written before the field existed has no key: the note is kept on its own
        val json = "{\"source\":\"manual\",\"kind\":\"note\",\"text\":\"hi\",\"createdAt\":5}".toByteArray()
        val old = java.nio.ByteBuffer.allocate(4).putInt(json.size).array() + json
        assertEquals(null, Envelope.decode(old).attachTo)
        // and a screenshot carries its own key, not one to join
        val shot = NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = 1L, sourceKey = "shot:01J9ZQ")
        assertEquals(shot, Envelope.decode(Envelope.encode(shot)))
    }

    @Test fun malformedPayloadsAreRejectedNotCrashed() {
        assertFailsWith<CryptoException> { Envelope.decode(ByteArray(2)) }
        assertFailsWith<CryptoException> { Envelope.decode(byteArrayOf(0, 0, 0, 99, 1, 2)) }
        assertFailsWith<CryptoException> { Envelope.decode(byteArrayOf(0, 0, 0, 2, '{'.code.toByte(), '}'.code.toByte())) }
    }
}
