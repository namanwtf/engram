package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.inbox.Filed
import io.github.namanwtf.engram.core.inbox.SealedInbox
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.TranscriptWrite
import io.github.namanwtf.engram.core.shots.ShotFiles
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A note or a voice note written for one screenshot joins it, whichever is filed first, and is kept on its own when it cannot (D320). */
class ShotNotesTest {
    private val f = StoreFixture().also { it.store.consents.set(CaptureSource.SCREENSHOT.wire, true, "test") }
    private val kp = SealedBox.generateKeyPair()
    private val dir: File = Files.createTempDirectory("inbox").toFile()
    private var n = 0

    private fun shot(key: String) = NewCapture(
        CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = f.clock, actor = "screenshot", sourceKey = key,
        attachments = listOf(NewAttachment(ShotFiles.IMAGE, "image/png", ByteArray(64) { 7 })),
    )

    private fun note(words: String, key: String) = NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, words, createdAt = f.clock, actor = "shot_followup", attachTo = key)

    private fun voice(title: String, key: String) = NewCapture(
        CaptureSource.VOICE, ItemKind.VOICE, "", title, createdAt = f.clock, actor = "shot_followup", attachTo = key,
        attachments = listOf(NewAttachment("audio", "audio/wav", ByteArray(32) { 1 })),
    )

    /** Seals [c] into the inbox as the next envelope (names sort by the time they were written). */
    private fun put(c: NewCapture): File = File(dir, "%04d.env".format(n++)).also { out -> out.outputStream().use { Envelope.sealTo(kp.public.encoded, c, it) } }

    /** Files these envelopes, oldest first, as the vault's drain does. */
    private fun drain(vararg envelopes: File) = envelopes.sortedBy { it.name }.map { e ->
        SealedInbox.fileOne(e, kp.private.encoded, kp.public.encoded, Envelope.MAX_SEALED_BYTES) { c -> f.store.capture(c) is CaptureResult.Stored }
    }

    private fun items(source: CaptureSource) = f.db.query("SELECT id FROM items WHERE source = ?", listOf(source.wire)) { it.getString(0) }
    private fun textOf(id: String) = f.db.queryOne("SELECT text FROM items WHERE id = ?", listOf(id)) { it.getString(0) }
    private fun found(word: String) = f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf(word))
    private fun waits() = f.db.count("SELECT COUNT(*) FROM meta WHERE key LIKE 'shot_wait:%'")
    private fun audits(action: String) = f.db.count("SELECT COUNT(*) FROM audit WHERE action = ?", listOf(action))

    @Test fun aNoteFiledAfterItsScreenshotJoinsIt() {
        var forgets = 0
        f.store.forgetter.onAnyForget = { forgets++ }
        val shotEnv = put(shot("k1"))
        val noteEnv = put(note("Refund the cab fare", "k1"))
        assertEquals(listOf(Filed.STORED, Filed.STORED), drain(shotEnv, noteEnv))
        val s = items(CaptureSource.SCREENSHOT).single()
        assertEquals("Refund the cab fare", textOf(s))
        assertTrue(items(CaptureSource.MANUAL).isEmpty(), "no second item for the note")
        assertEquals(1L, found("fare"), "the words are found on the screenshot")
        assertEquals(0L, waits())
        // the screenshot's log says a typed note came in; the join is in the audit, and it is not a forget
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM events WHERE item_id = ? AND source = 'manual' AND kind = 'update'", listOf(s)))
        assertEquals(1L, audits(ShotNotes.JOINED))
        assertEquals(0L, audits("forget"))
        assertEquals(0, forgets, "a join is not a forget: the brief's digest is left alone")
        // a second note goes under the first
        drain(put(note("and the hotel", "k1")))
        assertEquals("Refund the cab fare\n\nand the hotel", textOf(s))
    }

    @Test fun aNoteFiledBeforeItsScreenshotWaitsAndJoinsWhenTheScreenshotComes() {
        // the screenshot's envelope failed once and is filed at the next drain, after the note
        assertEquals(listOf(Filed.STORED), drain(put(note("Ask Asha about this", "k2"))))
        val alone = items(CaptureSource.MANUAL).single()
        assertEquals("Ask Asha about this", textOf(alone))
        assertEquals(1L, waits())
        assertEquals(listOf(Filed.STORED), drain(put(shot("k2"))))
        val s = items(CaptureSource.SCREENSHOT).single()
        assertEquals("Ask Asha about this", textOf(s))
        assertTrue(items(CaptureSource.MANUAL).isEmpty())
        assertEquals(0L, waits())
        assertEquals(1L, found("asha"))
    }

    @Test fun aVoiceNoteJoinsWithItsRecordingAndItsTranscriptBecomesTheScreenshotsText() {
        drain(put(shot("k3")), put(voice("about the fare", "k3")))
        val s = items(CaptureSource.SCREENSHOT).single()
        assertTrue(items(CaptureSource.VOICE).isEmpty())
        val audio = f.db.queryOne("SELECT id FROM attachments WHERE item_id = ? AND kind = 'audio'", listOf(s)) { it.getString(0) }
        assertNotNull(audio)
        assertEquals("about the fare", f.db.queryOne("SELECT title FROM items WHERE id = ?", listOf(s)) { it.getString(0) })
        assertEquals("pending", f.store.jobState(s, "transcribe"))
        assertEquals(TranscriptWrite.STORED, f.store.setTranscript(s, audio, "the fare was 420", "m", "en", 0.9f))
        assertEquals("the fare was 420", textOf(s))
        // one recording per screenshot, and typed words never sit next to one: both are kept on their own
        drain(put(voice("again", "k3")), put(note("typed", "k3")))
        assertEquals(1, items(CaptureSource.VOICE).size)
        assertEquals(1, items(CaptureSource.MANUAL).size)
        assertEquals("the fare was 420", textOf(s))
    }

    @Test fun aNoteForAScreenshotThatIsNeverKeptIsKeptOnItsOwn() {
        // the screenshot was forgotten before the note was filed
        drain(put(shot("gone")))
        f.store.forgetter.forgetItem(items(CaptureSource.SCREENSHOT).single())
        drain(put(note("still mine", "gone")))
        assertEquals("still mine", textOf(items(CaptureSource.MANUAL).single()))
        assertEquals(0L, waits(), "a forgotten screenshot never comes back: nothing waits")
        // the screenshots source is off: the screenshot will be refused, the note stays
        f.store.consents.set(CaptureSource.SCREENSHOT.wire, false)
        drain(put(note("off but kept", "k4")))
        assertEquals(2, items(CaptureSource.MANUAL).size)
        assertEquals(0L, waits())
        assertEquals(listOf(Filed.REFUSED), drain(put(shot("k4"))))
        assertEquals(2, items(CaptureSource.MANUAL).size)
    }

    @Test fun forgettingTheJoinedScreenshotTakesTheWordsAndTheRecordingAndAWaitGoesWithItsNote() {
        val blobsBefore = f.blobs.names().size
        drain(put(shot("k5")), put(voice("secret plan", "k5")))
        val s = items(CaptureSource.SCREENSHOT).single()
        assertEquals(blobsBefore + 2, f.blobs.names().size, "the picture and the recording")
        f.store.forgetter.forgetItem(s)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM items"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM attachments"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM events"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM jobs"))
        assertEquals(0L, found("secret"))
        assertEquals(blobsBefore, f.blobs.names().size)
        // a note waiting for its screenshot: forgetting it removes the wait, and the screenshot then comes alone
        drain(put(note("waiting words", "k6")))
        assertEquals(1L, waits())
        f.store.forgetter.forgetItem(items(CaptureSource.MANUAL).single())
        assertEquals(0L, waits())
        drain(put(shot("k6")))
        assertEquals("", textOf(items(CaptureSource.SCREENSHOT).single()))
        // and forgetting everything leaves no wait behind
        drain(put(note("one more", "k7")))
        f.store.forgetter.forgetAll()
        assertEquals(0L, waits())
    }

    @Test fun aNoteThePersonChangedWhileItWaitedStaysOnItsOwn() {
        // a to-do written on it while its screenshot had not come yet
        drain(put(note("Pay the electricity bill", "w1")))
        val withTodo = items(CaptureSource.MANUAL).single()
        assertNotNull(Todos.add(f.store, withTodo, "Ask for the receipt"))
        // a reminder set on another one
        drain(put(note("Call the bank", "w2")))
        val withReminder = items(CaptureSource.MANUAL).single { it != withTodo }
        f.store.hasReminder = { it == withReminder }
        drain(put(shot("w1")), put(shot("w2")))
        assertEquals(2, items(CaptureSource.MANUAL).size, "both stay as the person left them")
        for (s in items(CaptureSource.SCREENSHOT)) assertEquals("", textOf(s))
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM commitments WHERE item_id = ? AND user_state = 'kept'", listOf(withTodo)))
        assertEquals(0L, waits())
    }

    @Test fun aJoinAnswersWithTheScreenshotAndItsOwnUpdate() {
        drain(put(shot("j1")))
        val s = items(CaptureSource.SCREENSHOT).single()
        val r = f.store.capture(note("joined words", "j1")) as CaptureResult.Stored
        assertEquals(s, r.itemId)
        assertEquals(CaptureResult.Change.UPDATED, r.change)
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM events WHERE id = ? AND item_id = ? AND kind = 'update'", listOf(r.eventId, s)))
    }

    @Test fun aReminderCheckThatFailsKeepsTheNoteOnItsOwnAndStoredOnce() {
        drain(put(shot("x1")))
        f.store.hasReminder = { error("the reminders could not be read") }
        // the check fails safe (the note stays on its own), and the capture is still stored once
        assertEquals(listOf(Filed.STORED), drain(put(note("kept once", "x1"))))
        assertEquals(1, items(CaptureSource.MANUAL).size)
    }

    @Test fun aNoteWithAPictureOfItsOwnIsNotJoined() {
        drain(put(shot("k8")))
        val c = note("look", "k8").copy(source = CaptureSource.CAMERA, kind = ItemKind.PHOTO, attachments = listOf(NewAttachment("image", "image/jpeg", ByteArray(9))))
        drain(put(c))
        assertEquals(1, items(CaptureSource.CAMERA).size)
        assertEquals("", textOf(items(CaptureSource.SCREENSHOT).single()))
        assertNull(f.db.queryOne("SELECT value FROM meta WHERE key LIKE 'shot_wait:%'") { it.getString(0) })
    }
}
