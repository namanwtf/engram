package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.TranscriptWrite
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.core.voice.Wav
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A voice note's transcript goes through the same update path as typed text, and forgetting the note removes all of it. */
class TranscriptTest {
    private val wav = Wav.encode(ShortArray(16_000) { (it % 300).toShort() })

    private fun voice(f: StoreFixture): String =
        f.note("", source = CaptureSource.VOICE, kind = ItemKind.VOICE, attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, wav)))

    @Test fun aVoiceNoteWaitsForTranscriptionAndKeepsItsAudio() {
        val f = StoreFixture()
        val id = voice(f)
        assertEquals(listOf(id to "transcribe"), f.store.pendingJobs("transcribe"))
        assertEquals("pending", f.store.jobState(id, "transcribe"))
        val att = f.store.getItem(id)!!.attachments.single()
        assertEquals("audio", att.kind); assertEquals("audio/wav", att.mime)
        assertContentEquals(wav, f.store.readAttachment(att.id))
        assertNull(f.store.transcriptOf(id))
    }

    @Test fun theTranscriptIsIndexedExtractedClassifiedAndRecorded() {
        val f = StoreFixture()
        val id = voice(f)
        val att = f.store.getItem(id)!!.attachments.single().id
        assertEquals(TranscriptWrite.STORED, f.store.setTranscript(id, att, "I will send the rent receipt to Asha tomorrow. My OTP is 482913.", "speech-whisper-base", "en", 0.83f))
        val item = f.store.getItem(id)!!
        assertTrue(item.text.startsWith("I will send the rent receipt"))
        assertEquals(Sensitivity.SENSITIVE, item.sensitivity) // reclassified from the words
        assertTrue(f.store.search.search("receipt").any { it.item.id == id }, "full text")
        assertTrue(f.store.vectors.contains(id), "vector")
        assertTrue(f.store.graph.extractionsOf(id).any { it.kind == "date" }, "extraction")
        assertTrue(f.store.pendingJobs("transcribe").isEmpty())
        assertEquals("done", f.store.jobState(id, "transcribe"))
        val t = f.store.transcriptOf(id)!!
        assertEquals("speech-whisper-base", t.modelId); assertEquals("en", t.language); assertEquals(0.83f, t.confidence, 1e-6f)
        assertEquals(UserState.AUTO, t.userState); assertEquals(att, t.attachmentId)
    }

    @Test fun hinglishAndDevanagariTranscriptsAreSearchable() {
        val f = StoreFixture()
        val a = voice(f); val b = voice(f)
        f.store.setTranscript(a, f.store.getItem(a)!!.attachments.single().id, "kal mummy ko call karna hai", "m", "hi", 0.7f)
        f.store.setTranscript(b, f.store.getItem(b)!!.attachments.single().id, "कल मम्मी को फ़ोन करना है", "m", "hi", 0.7f)
        assertEquals(a, f.store.search.search("mummy").first().item.id)
        assertEquals(b, f.store.search.search("मम्मी").first().item.id)
        // no transliteration: the Latin spelling does not find the Devanagari one (see docs/decisions.md)
        assertTrue(f.store.search.search("mummy").none { it.item.id == b && "words match" in it.reasons })
    }

    @Test fun aCorrectionIsKeptAndALaterRunDoesNotOverwriteIt() {
        val f = StoreFixture()
        val id = voice(f)
        val att = f.store.getItem(id)!!.attachments.single().id
        f.store.setTranscript(id, att, "pick up the parcel on saturday", "m", "en", 0.6f)
        f.store.correctTranscript(id, "Pick up the parcel on Sunday from Kiran")
        assertEquals(UserState.CORRECTED, f.store.transcriptOf(id)!!.userState)
        assertTrue(f.store.search.search("Kiran").any { it.item.id == id })
        f.store.requeueJob(id, "transcribe")
        assertEquals("pending", f.store.jobState(id, "transcribe"))
        assertEquals(TranscriptWrite.KEPT_CORRECTION, f.store.setTranscript(id, att, "something else entirely", "m", "en", 0.9f))
        assertEquals("Pick up the parcel on Sunday from Kiran", f.store.getItem(id)!!.text)
        assertEquals("done", f.store.jobState(id, "transcribe"))
    }

    @Test fun aSecondRunReplacesTheAutomaticTranscript() {
        val f = StoreFixture()
        val id = voice(f)
        val att = f.store.getItem(id)!!.attachments.single().id
        f.store.setTranscript(id, att, "first try", "speech-whisper-tiny", "en", 0.4f)
        f.store.setTranscript(id, att, "second try", "speech-whisper-base", "en", 0.9f)
        assertEquals("second try", f.store.getItem(id)!!.text)
        assertEquals("speech-whisper-base", f.store.transcriptOf(id)!!.modelId)
        assertTrue(f.store.search.search("first").none { it.item.id == id && "words match" in it.reasons })
    }

    @Test fun aTranscriptForAGoneItemOrAWrongAttachmentIsRefused() {
        val f = StoreFixture()
        val id = voice(f)
        assertEquals(TranscriptWrite.GONE, f.store.setTranscript(id, "not-an-attachment", "x", "m", "en", 0.5f))
        assertEquals(TranscriptWrite.GONE, f.store.setTranscript("gone", "x", "x", "m", "en", 0.5f))
        assertNull(f.store.transcriptOf(id))
    }

    /** Forgetting a voice note removes the audio file, its key, the transcript and everything derived, also from the database file. */
    @Test fun forgetRemovesAudioTranscriptAndEverythingDerived() {
        val file = Files.createTempFile("engram-voice", ".db").toFile()
        val secret = "marmalade-quasar-7731"
        try {
            val f = StoreFixture(file)
            val keep = f.note("a typed note about gardening")
            val id = voice(f)
            val att = f.store.getItem(id)!!.attachments.single().id
            f.store.setTranscript(id, att, "I will send $secret to Asha tomorrow", "speech-whisper-base", "en", 0.8f)
            f.store.cards.refresh()
            assertTrue(String(dbBytes(file), Charsets.ISO_8859_1).contains(secret))
            assertEquals(1, f.blobs.blobs.size)

            f.store.forgetter.forgetItem(id)

            assertNull(f.store.getItem(id)); assertNull(f.store.transcriptOf(id))
            for (t in listOf("items", "attachments", "transcripts", "jobs", "extractions", "embeddings", "commitments", "cards", "events")) {
                val col = if (t == "items") "id" else "item_id"
                assertEquals(0, f.db.count("SELECT COUNT(*) FROM $t WHERE $col = ?", listOf(id)), t)
            }
            assertTrue(f.blobs.blobs.isEmpty(), "the encrypted audio file is deleted")
            assertFalse(f.store.vectors.contains(id))
            assertTrue(f.store.search.search(secret).none { it.item.id == id })
            assertFalse(String(dbBytes(file), Charsets.ISO_8859_1).contains(secret), "transcript text left in the database file")
            assertNotNull(f.store.getItem(keep))

            // and "forget everything" empties the table too
            val again = voice(f)
            f.store.setTranscript(again, f.store.getItem(again)!!.attachments.single().id, "x", "m", "en", 0.5f)
            f.store.forgetter.forgetAll()
            assertEquals(0, f.db.count("SELECT COUNT(*) FROM transcripts"))
        } finally { file.delete() }
    }

    /** Text the person writes on a voice note before the model got to it is theirs: no later run replaces it, and the job is dropped. */
    @Test fun aCorrectionBeforeTheFirstTranscriptIsKept() {
        val f = StoreFixture()
        val id = voice(f)
        val att = f.store.getItem(id)!!.attachments.single().id
        f.store.correctTranscript(id, "Buy rice and dal on the way home")
        val t = assertNotNull(f.store.transcriptOf(id))
        assertEquals(UserState.CORRECTED, t.userState); assertEquals("", t.modelId); assertEquals(att, t.attachmentId)
        assertEquals("done", f.store.jobState(id, "transcribe"))
        assertTrue(f.store.pendingJobs("transcribe").isEmpty(), "no model run is wasted on it")
        // even a run that was already under way when the person typed does not overwrite it
        assertEquals(TranscriptWrite.KEPT_CORRECTION, f.store.setTranscript(id, att, "by rice and doll", "m", "en", 0.4f))
        assertEquals("Buy rice and dal on the way home", f.store.getItem(id)!!.text)
        assertEquals(UserState.CORRECTED, f.store.transcriptOf(id)!!.userState)
        // and an ordinary note gets no transcript record from an edit
        val note = f.note("typed")
        f.store.updateItem(note, text = "typed, edited")
        assertNull(f.store.transcriptOf(note))
    }

    @Test fun textOnAVoiceNoteWithoutARecordIsNotOverwritten() {
        val f = StoreFixture()
        val id = voice(f)
        val att = f.store.getItem(id)!!.attachments.single().id
        f.db.execute("UPDATE items SET text = 'written elsewhere' WHERE id = ?", listOf(id)) // e.g. an older version wrote it
        assertEquals(TranscriptWrite.KEPT_CORRECTION, f.store.setTranscript(id, att, "model text", "m", "en", 0.9f))
        assertEquals("written elsewhere", f.store.getItem(id)!!.text)
    }

    /** The edit dialog saves the title and the text together: a new title alone is not a correction of the words. */
    @Test fun aTitleOnlyEditKeepsTheTranscriptionWaiting() {
        val f = StoreFixture()
        val id = voice(f)
        f.store.updateItem(id, title = "Groceries", text = "") // what the dialog sends when only the title changed
        assertEquals("Groceries", f.store.getItem(id)!!.title)
        assertNull(f.store.transcriptOf(id), "no 'written by you' record")
        assertEquals("pending", f.store.jobState(id, "transcribe")); assertEquals(listOf(id to "transcribe"), f.store.pendingJobs("transcribe"))
        // blank text typed before the first transcript is not a correction either
        f.store.updateItem(id, text = "   ")
        assertNull(f.store.transcriptOf(id)); assertEquals("pending", f.store.jobState(id, "transcribe"))
        f.store.updateItem(id, text = "")
        val att = f.store.getItem(id)!!.attachments.single().id
        assertEquals(TranscriptWrite.STORED, f.store.setTranscript(id, att, "buy rice and dal", "m", "en", 0.8f))
    }

    @Test fun aTitleOnlyEditDoesNotRelabelATranscriptAsCorrected() {
        val f = StoreFixture()
        val id = voice(f)
        val att = f.store.getItem(id)!!.attachments.single().id
        f.store.setTranscript(id, att, "buy rice and dal", "m", "en", 0.8f)
        f.store.updateItem(id, title = "Groceries", text = "buy rice and dal")
        assertEquals(UserState.AUTO, f.store.transcriptOf(id)!!.userState)
        assertEquals("m", f.store.transcriptOf(id)!!.modelId)
        // a real change to the words is a correction
        f.store.updateItem(id, title = "Groceries", text = "buy rice and dal, and atta")
        assertEquals(UserState.CORRECTED, f.store.transcriptOf(id)!!.userState)
    }

    @Test fun triesAreCountedBeforeTheWorkAndCapped() {
        val f = StoreFixture()
        val id = voice(f)
        assertEquals(1, f.store.beginJob(id, "transcribe", 3))
        f.store.refundJobAttempt(id, "transcribe")
        assertEquals(0, f.store.jobAttempts(id, "transcribe"))
        assertEquals(1, f.store.beginJob(id, "transcribe", 3))
        assertEquals(2, f.store.beginJob(id, "transcribe", 3))
        assertEquals(3, f.store.beginJob(id, "transcribe", 3))
        assertNull(f.store.beginJob(id, "transcribe", 3))
        assertEquals("failed", f.store.jobState(id, "transcribe"))
        f.store.requeueJob(id, "transcribe") // "Transcribe now": one more go, asked for
        assertEquals("pending", f.store.jobState(id, "transcribe")); assertEquals(0, f.store.jobAttempts(id, "transcribe"))
    }

    private fun dbBytes(f: File): ByteArray = f.readBytes() + (File(f.path + "-journal").takeIf { it.exists() }?.readBytes() ?: ByteArray(0)) +
        (File(f.path + "-wal").takeIf { it.exists() }?.readBytes() ?: ByteArray(0))
}
