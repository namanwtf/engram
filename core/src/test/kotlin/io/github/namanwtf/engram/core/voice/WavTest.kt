package io.github.namanwtf.engram.core.voice

import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WavTest {
    @Test fun headerIsTheCanonical44Bytes() {
        val w = Wav.encode(shortArrayOf(0, 1, -1, Short.MAX_VALUE, Short.MIN_VALUE))
        assertEquals(44 + 10, w.size)
        val b = ByteBuffer.wrap(w).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(w, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + 10, b.getInt(4))
        assertEquals("WAVE", String(w, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(w, 12, 4, Charsets.US_ASCII))
        assertEquals(16, b.getInt(16))
        assertEquals(1, b.getShort(20).toInt()) // PCM
        assertEquals(1, b.getShort(22).toInt()) // mono
        assertEquals(16_000, b.getInt(24))
        assertEquals(32_000, b.getInt(28))
        assertEquals(2, b.getShort(32).toInt())
        assertEquals(16, b.getShort(34).toInt())
        assertEquals("data", String(w, 36, 4, Charsets.US_ASCII))
        assertEquals(10, b.getInt(40))
        assertEquals(Short.MAX_VALUE, b.getShort(50))
    }

    @Test fun roundTripToFloats() {
        val pcm = ShortArray(1000) { ((it - 500) * 60).toShort() }
        val back = Wav.decode(Wav.encode(pcm))
        assertEquals(16_000, back.sampleRate)
        assertEquals(1000, back.samples.size)
        for (i in pcm.indices) assertEquals(pcm[i] / 32768f, back.samples[i], 1e-7f)
        assertEquals(Short.MIN_VALUE / 32768f, Wav.decode(Wav.encode(shortArrayOf(Short.MIN_VALUE))).samples[0])
        assertEquals(62L, Wav.durationMs(Wav.encode(pcm)))
    }

    @Test fun onlyTheRecordedPartIsWritten() {
        val buf = ShortArray(100) { 5 }
        assertEquals(44 + 20, Wav.encode(buf, count = 10).size)
    }

    @Test fun readsStereoAndSkipsOtherChunks() {
        // a LIST chunk (odd length, padded) before fmt, and two channels that average to mono
        val b = ByteBuffer.allocate(12 + 8 + 3 + 1 + 24 + 8 + 8).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(0).put("WAVE".toByteArray())
        b.put("LIST".toByteArray()).putInt(3).put(byteArrayOf(1, 2, 3, 0))
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(8000).putInt(32000).putShort(4).putShort(16)
        b.put("data".toByteArray()).putInt(8).putShort(1000).putShort(3000).putShort(-2000).putShort(0)
        val p = Wav.decode(b.array())
        assertEquals(8000, p.sampleRate)
        assertEquals(2, p.samples.size)
        assertEquals(2000 / 32768f, p.samples[0], 1e-7f)
        assertEquals(-1000 / 32768f, p.samples[1], 1e-7f)
    }

    @Test fun rejectsWhatIsNotPcm16() {
        assertFailsWith<IllegalArgumentException> { Wav.decode(ByteArray(10)) }
        assertFailsWith<IllegalArgumentException> { Wav.decode("RIFF\u0000\u0000\u0000\u0000WAVEjunk".toByteArray()) }
        val w = Wav.encode(shortArrayOf(1, 2))
        ByteBuffer.wrap(w).order(ByteOrder.LITTLE_ENDIAN).putShort(34, 8) // 8-bit
        assertFailsWith<IllegalArgumentException> { Wav.decode(w) }
    }

    /** The longest voice note goes through the sealed inbox as one envelope: no chunking is needed, and it comes back intact. */
    @Test fun tenMinutesFitInOneSealedEnvelope() {
        assertEquals(19_200_044, VoiceFormat.MAX_WAV_BYTES)
        assertTrue(VoiceFormat.MAX_WAV_BYTES <= Envelope.MAX_ATTACHMENT)
        val pcm = ShortArray(VoiceFormat.MAX_SAMPLES) { (it % 2000 - 1000).toShort() }
        val wav = Wav.encode(pcm)
        assertEquals(VoiceFormat.MAX_WAV_BYTES, wav.size)
        val kp = SealedBox.generateKeyPair()
        val c = NewCapture(CaptureSource.VOICE, ItemKind.VOICE, "", createdAt = 1L, attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, wav)))
        val sealed = Envelope.seal(kp.public.encoded, c)
        assertTrue(sealed.size < Envelope.MAX_SEALED_BYTES, "sealed size ${sealed.size}")
        val back = Envelope.open(kp.private.encoded, kp.public.encoded, sealed)
        assertContentEquals(wav, back.attachments.single().bytes)
        assertEquals(600_000L, Wav.durationMs(back.attachments.single().bytes))
    }

    @Test fun chunksAreWrittenIntoOneArrayAndZeroed() {
        val chunks = mutableListOf(shortArrayOf(1, 2, 3), shortArrayOf(4, 5), shortArrayOf(6, 7, 8, 9))
        val kept = chunks.toList()
        val w = Wav.encode(chunks, 8)
        assertContentEquals(Wav.encode(shortArrayOf(1, 2, 3, 4, 5, 6, 7, 8)), w)
        assertTrue(kept.all { c -> c.all { it == 0.toShort() } }, "every chunk is zeroed")
        assertTrue(chunks.all { it.isEmpty() }, "and let go")
        assertEquals(8, Wav.sampleCount(w))
    }

    @Test fun durationReadsOnlyTheHeader() {
        assertEquals(1_000L, Wav.durationMs(Wav.encode(ShortArray(16_000))))
        // a header that claims ten minutes over a file that holds one second counts what is there
        val w = Wav.encode(ShortArray(16_000))
        ByteBuffer.wrap(w).order(ByteOrder.LITTLE_ENDIAN).putInt(40, VoiceFormat.MAX_SAMPLES * 2)
        assertEquals(1_000L, Wav.durationMs(w))
        assertEquals(null, Wav.durationMs(ByteArray(30)))
        val eight = Wav.encode(shortArrayOf(1, 2)).also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putShort(34, 8) }
        assertEquals(null, Wav.durationMs(eight))
    }
}
