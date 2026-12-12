package io.github.namanwtf.engram.core.inbox

import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.crypto.StreamAead
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.StoreFixture
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.core.voice.Wav
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SealedInboxTest {
    private val kp = SealedBox.generateKeyPair()
    private val pub = kp.public.encoded
    private val priv = kp.private.encoded
    private val dir: File = Files.createTempDirectory("inbox").toFile()
    private var n = 0

    private fun voice(seconds: Int = 1) = NewCapture(CaptureSource.VOICE, ItemKind.VOICE, "", createdAt = 1L, actor = "test",
        attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, Wav.encode(ShortArray(16_000 * seconds) { (it % 500).toShort() }))))

    private fun put(c: NewCapture): File = File(dir, "%04d.env".format(n++)).also { f -> f.outputStream().use { Envelope.sealTo(pub, c, it) } }

    @Test fun streamingSealAndOpenRoundTripAndTheSizeIsKnownBeforehand() {
        for (len in listOf(0, 1, StreamAead.CHUNK - 30, StreamAead.CHUNK, StreamAead.CHUNK * 3 + 7)) {
            val c = NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "x", createdAt = 1L, attachments = listOf(NewAttachment("image", "image/png", ByteArray(len) { it.toByte() })))
            val out = ByteArrayOutputStream()
            Envelope.sealTo(pub, c, out)
            assertEquals(Envelope.sealedSize(c), out.size().toLong(), "length $len")
            val back = Envelope.open(priv, pub, ByteArrayInputStream(out.toByteArray()))
            assertContentEquals(c.attachments.single().bytes, back.attachments.single().bytes)
            assertEquals(CaptureSource.SHARE, Envelope.peekSource(priv, pub, ByteArrayInputStream(out.toByteArray())))
        }
        // the old in-memory form and the streaming form are the same wire format
        val c = voice()
        assertContentEquals(Envelope.encode(c), Envelope.encodeStream(c).readBytes())
        assertContentEquals(c.attachments.single().bytes, Envelope.open(priv, pub, Envelope.seal(pub, c)).attachments.single().bytes)
    }

    @Test fun anEnvelopeIsStoredAndItsPlaintextZeroed() {
        val f = put(voice())
        var got: NewCapture? = null
        assertEquals(Filed.STORED, SealedInbox.fileOne(f, priv, pub, Envelope.MAX_SEALED_BYTES) { got = it; true })
        assertFalse(f.exists()); assertFalse(File(dir, f.name + ".try").exists())
        assertTrue(got!!.attachments.single().bytes.all { it == 0.toByte() }, "the decrypted audio is zeroed after it was stored")
    }

    @Test fun outOfMemoryIsCountedAndTheEnvelopeIsSetAsideAfterThreeTries() {
        val big = put(voice(2)); val next = put(voice())
        repeat(2) { assertEquals(Filed.RETRY, SealedInbox.fileOne(big, priv, pub, Envelope.MAX_SEALED_BYTES) { throw OutOfMemoryError("test") }) }
        assertEquals(2, SealedInbox.triesOf(big))
        assertEquals(Filed.SET_ASIDE, SealedInbox.fileOne(big, priv, pub, Envelope.MAX_SEALED_BYTES) { throw OutOfMemoryError("test") })
        assertFalse(big.exists()); assertTrue(File(dir, big.name + ".failed").exists())
        assertEquals(listOf(next), SealedInbox.envelopes(dir), "the one behind it is not blocked")
        assertEquals(Filed.STORED, SealedInbox.fileOne(next, priv, pub, Envelope.MAX_SEALED_BYTES) { true })
    }

    @Test fun aTryIsCountedBeforeTheWorkSoAProcessKillStillCounts() {
        val f = put(voice())
        // the count is on disk while the capture is being stored (a kill here leaves it behind)
        SealedInbox.fileOne(f, priv, pub, Envelope.MAX_SEALED_BYTES) { assertEquals(1, SealedInbox.triesOf(f)); throw IllegalStateException("disk full") }
        assertEquals(1, SealedInbox.triesOf(f))
        // two more kills: the counter says 3 and the envelope is set aside without being opened again
        File(dir, f.name + ".try").writeText("3")
        var opened = false
        assertEquals(Filed.SET_ASIDE, SealedInbox.fileOne(f, priv, pub, Envelope.MAX_SEALED_BYTES) { opened = true; true })
        assertFalse(opened)
        assertTrue(File(dir, f.name + ".failed").exists())
    }

    @Test fun damagedOrForeignEnvelopesAreRejectedAndALockLeavesTheEnvelopeAsItWas() {
        val junk = File(dir, "0000.env").apply { writeBytes(ByteArray(300) { 7 }) }
        assertEquals(Filed.REJECTED, SealedInbox.fileOne(junk, priv, pub, Envelope.MAX_SEALED_BYTES) { true })
        assertFalse(junk.exists())
        val other = SealedBox.generateKeyPair()
        val foreign = File(dir, "0001.env").apply { writeBytes(Envelope.seal(other.public.encoded, voice())) }
        assertEquals(Filed.REJECTED, SealedInbox.fileOne(foreign, priv, pub, Envelope.MAX_SEALED_BYTES) { true })
        val tooBig = put(voice(2))
        assertEquals(Filed.REJECTED, SealedInbox.fileOne(tooBig, priv, pub, 1_000) { true })

        val f = put(voice())
        assertEquals(Filed.LOCKED, SealedInbox.fileOne(f, priv, pub, Envelope.MAX_SEALED_BYTES) { null })
        assertTrue(f.exists()); assertEquals(0, SealedInbox.triesOf(f))
        assertEquals(Filed.REFUSED, SealedInbox.fileOne(f, priv, pub, Envelope.MAX_SEALED_BYTES) { false })
        assertFalse(f.exists())
    }

    /** "Forget voice notes" reaches the notes in the memory and the ones still sealed in the inbox, set-aside ones included. */
    @Test fun forgetSourceVoiceIncludesEnvelopesStillInTheInbox() {
        val s = StoreFixture()
        val filedVoice = (s.store.capture(voice()) as CaptureResult.Stored).itemId
        s.store.setTranscript(filedVoice, s.store.getItem(filedVoice)!!.attachments.single().id, "call the plumber", "m", "en", 0.8f)
        val typed = s.note("a typed note")
        val waitingVoice = put(voice())
        val failedVoice = put(voice()).let { f -> File(dir, f.name + ".failed").also { f.renameTo(it) } }
        val waitingNote = put(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "milk", createdAt = 1L))
        File(dir, waitingVoice.name + ".try").writeText("1")

        assertEquals(2, SealedInbox.purgeSource(dir, priv, pub, Envelope.MAX_SEALED_BYTES, CaptureSource.VOICE))
        s.store.forgetter.forgetSource(CaptureSource.VOICE)

        assertFalse(waitingVoice.exists()); assertFalse(failedVoice.exists()); assertFalse(File(dir, waitingVoice.name + ".try").exists())
        assertEquals(listOf(waitingNote), SealedInbox.envelopes(dir, withFailed = true))
        assertEquals(null, s.store.getItem(filedVoice))
        assertEquals(0, s.db.count("SELECT COUNT(*) FROM transcripts"))
        assertTrue(s.blobs.blobs.isEmpty(), "the encrypted audio is deleted")
        assertTrue(s.store.getItem(typed) != null)

        assertEquals(1, SealedInbox.purgeAll(dir))
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
}
