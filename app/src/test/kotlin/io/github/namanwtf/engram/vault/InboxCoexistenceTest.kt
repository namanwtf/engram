package io.github.namanwtf.engram.vault

import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.inbox.Filed
import io.github.namanwtf.engram.core.inbox.SealedInbox
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.core.voice.Wav
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A large voice envelope and notification envelopes share the inbox: the quota only ever drops notifications, and both kinds drain. */
class InboxCoexistenceTest {
    private val kp = SealedBox.generateKeyPair()
    private val pub = kp.public.encoded
    private val priv = kp.private.encoded
    private val dir: File = Files.createTempDirectory("inbox").toFile()
    private var n = 0

    private fun write(c: NewCapture): File {
        val notification = c.source == CaptureSource.NOTIFICATION
        val f = File(dir, "%08d".format(n++) + if (notification) InboxQuota.NOTIFICATION_SUFFIX else InboxQuota.SUFFIX)
        f.outputStream().use { Envelope.sealTo(pub, c, it) }
        return f
    }

    private fun notification(i: Int) = NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "message $i", createdAt = 1L, app = "com.example.chat")

    @Test fun theQuotaDropsOnlyNotificationsAndBothKindsDrain() {
        val pcm = ShortArray(VoiceFormat.SAMPLE_RATE * 60) { (it % 700).toShort() } // a minute, about 1.9 MB
        val voiceWav = Wav.encode(pcm)
        val voice = write(NewCapture(CaptureSource.VOICE, ItemKind.VOICE, "", createdAt = 1L,
            attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, voiceWav.copyOf()))))
        assertTrue(voice.length() > 1_900_000)
        val notes = (1..InboxQuota.MAX_NOTIFICATION_FILES).map { write(notification(it)) }
        File(dir, notes[0].name + SealedInbox.TRIES).writeText("1") // the oldest notification had a try that died

        // a new notification: the oldest notification goes (with its try count), never the voice note, which is older than all of them
        assertEquals(1, InboxQuota.makeRoom(dir, Envelope.sealedSize(notification(0)), notification = true))
        assertFalse(notes[0].exists()); assertFalse(File(dir, notes[0].name + SealedInbox.TRIES).exists())
        assertTrue(voice.exists())
        // a large capture of the person's own that does not fit in the bytes left takes notifications, never another capture
        val bytes = dir.listFiles().orEmpty().sumOf { it.length() }
        val dropped = InboxQuota.makeRoom(dir, InboxQuota.MAX_BYTES - bytes + 50_000, notification = false)!!
        assertTrue(dropped > 0); assertTrue(voice.exists())
        // a capture that would not fit even with every notification gone is refused, and nothing is dropped for it
        val before = dir.listFiles().orEmpty().size
        assertEquals(null, InboxQuota.makeRoom(dir, InboxQuota.MAX_BYTES, notification = false))
        assertEquals(before, dir.listFiles().orEmpty().size); assertTrue(voice.exists())

        // the try count and setting aside work for a notification envelope; the quota does not count a set-aside one
        val failing = SealedInbox.envelopes(dir).first { InboxQuota.isNotification(it.name) }
        repeat(SealedInbox.MAX_TRIES) { SealedInbox.fileOne(failing, priv, pub, Envelope.MAX_SEALED_BYTES) { throw IllegalStateException("disk full") } }
        assertTrue(File(dir, failing.name + SealedInbox.FAILED).exists())
        val waiting = dir.listFiles { x -> x.name.endsWith(InboxQuota.SUFFIX) }.orEmpty().map { it.name }
        assertFalse(waiting.any { it.startsWith(failing.name) }, "set aside: not waiting, not counted")
        // stale files of both kinds are cleaned
        File(dir, "99999998" + InboxQuota.NOTIFICATION_SUFFIX + ".tmp").writeBytes(ByteArray(5))
        File(dir, "99999999" + InboxQuota.SUFFIX + ".tmp").writeBytes(ByteArray(5))
        File(dir, "99999997" + InboxQuota.NOTIFICATION_SUFFIX + SealedInbox.TRIES).writeText("2")
        assertEquals(3, SealedInbox.cleanStale(dir))

        // a drain files every waiting envelope, oldest first: the voice note first, with its audio intact
        val got = ArrayList<NewCapture>()
        val order = SealedInbox.envelopes(dir)
        assertEquals(voice, order.first())
        var audio: ByteArray? = null
        for (f in order) {
            assertEquals(Filed.STORED, SealedInbox.fileOne(f, priv, pub, Envelope.MAX_SEALED_BYTES) { c ->
                if (c.source == CaptureSource.VOICE) audio = c.attachments.single().bytes.copyOf()
                got += c; true
            })
        }
        assertContentEquals(voiceWav, audio)
        assertEquals(1, got.count { it.source == CaptureSource.VOICE })
        assertEquals(order.size - 1, got.count { it.source == CaptureSource.NOTIFICATION && it.app == "com.example.chat" })
        assertEquals(listOf(failing.name + SealedInbox.FAILED), dir.listFiles().orEmpty().map { it.name })
    }
}
