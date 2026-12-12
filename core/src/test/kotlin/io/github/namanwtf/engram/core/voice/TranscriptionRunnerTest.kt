package io.github.namanwtf.engram.core.voice

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranscriptionRunnerTest {
    private val f = StoreFixture()
    @Volatile private var current: MemoryStore? = f.store
    private var opened = 0
    private var model: FakeWhisper = says(1, 2)

    private fun says(vararg text: Int, during: (step: Int) -> Unit = {}) = FakeWhisper { _, step, _ ->
        during(step)
        if (step == 0) FakeWhisper.prefer(12) else FakeWhisper.prefer(text.getOrElse(step - 1) { 10 })
    }

    private val runner = TranscriptionRunner(
        currentStore = { current },
        openEngine = { opened++; SpeechEngine(SpeechModels.tiny, model, TestVocab.tokenizer) },
    )

    private fun voice(): String {
        val pcm = ShortArray(16_000) { (8_000 * sin(2 * PI * 300 * it / 16_000)).toInt().toShort() }
        return f.note("", source = CaptureSource.VOICE, kind = ItemKind.VOICE, attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, Wav.encode(pcm))))
    }

    @Test fun aNoteIsTranscribedAndItsTryCounted() {
        val id = voice()
        assertEquals(TranscribeOutcome.DONE, runner.transcribe(id))
        assertEquals("call mom", f.store.getItem(id)!!.text)
        assertEquals("done", f.store.jobState(id, "transcribe")); assertEquals(1, f.store.jobAttempts(id, "transcribe"))
        assertEquals(SpeechModels.TINY, f.store.transcriptOf(id)!!.modelId)
    }

    @Test fun theModelIsOpenedOncePerRunAndOnlyWhenNeeded() {
        assertEquals(0, runner.transcribePending()); assertEquals(0, opened, "nothing waits: the model is not loaded")
        val a = voice(); val b = voice(); val c = voice()
        assertEquals(0, runner.transcribePending())
        assertEquals(1, opened)
        assertEquals(3, model.encodes)
        listOf(a, b, c).forEach { assertEquals("call mom", f.store.getItem(it)!!.text) }
    }

    @Test fun aLockInTheMiddleStopsWritesNothingAndDoesNotCountTheTry() {
        val id = voice()
        model = says(1, 2) { step -> if (step == 2) current = null } // locked while decoding
        assertEquals(TranscribeOutcome.LOCKED, runner.transcribe(id))
        assertEquals("", f.store.getItem(id)!!.text); assertNull(f.store.transcriptOf(id))
        assertEquals("pending", f.store.jobState(id, "transcribe"))
        // unlocked again: the try is taken back before the next one is counted
        current = f.store
        model = says(1, 2)
        assertEquals(0, runner.transcribePending())
        assertEquals(1, f.store.jobAttempts(id, "transcribe"))
        assertEquals("call mom", f.store.getItem(id)!!.text)
    }

    @Test fun aStopFromOutsideTakesTheTryBackAtOnce() {
        val id = voice()
        var stop = false
        model = says(1, 2) { step -> if (step == 2) stop = true }
        assertEquals(TranscribeOutcome.STOPPED, runner.transcribe(id) { stop })
        assertEquals(0, f.store.jobAttempts(id, "transcribe")); assertEquals("pending", f.store.jobState(id, "transcribe"))
    }

    @Test fun aCorrectionMadeWhileTheModelRunsIsKept() {
        val id = voice()
        model = says(1, 2) { step -> if (step == 2) f.store.correctTranscript(id, "Call Maa at 5") }
        assertEquals(TranscribeOutcome.KEPT_CORRECTION, runner.transcribe(id))
        assertEquals("Call Maa at 5", f.store.getItem(id)!!.text)
        assertEquals(UserState.CORRECTED, f.store.transcriptOf(id)!!.userState)
        // and a corrected note is not run again at all
        val before = model.encodes
        assertEquals(TranscribeOutcome.KEPT_CORRECTION, runner.transcribe(id))
        assertEquals(before, model.encodes)
    }

    @Test fun aNoteForgottenWhileTheModelRunsIsADistinctOutcome() {
        val id = voice()
        model = says(1, 2) { step -> if (step == 2) f.store.forgetter.forgetItem(id) }
        assertEquals(TranscribeOutcome.FORGOTTEN, runner.transcribe(id))
        assertNull(f.store.getItem(id)); assertNull(f.store.transcriptOf(id))
        assertEquals(TranscribeOutcome.FORGOTTEN, runner.transcribe(id))
    }

    @Test fun aFailureIsTriedAgainUntilTheCapAndOutOfMemoryDoesNotEscape() {
        val a = voice(); val b = voice()
        model = FakeWhisper { _, step, _ -> if (step == 1) throw IllegalStateException("bad export") else FakeWhisper.prefer(12) }
        assertEquals(TranscribeOutcome.FAILED, runner.transcribe(a))
        assertEquals("pending", f.store.jobState(a, "transcribe"), "one failed try: tried again later")
        assertEquals(1, f.store.jobAttempts(a, "transcribe"), "counted once, not twice")
        repeat(TranscriptionRunner.MAX_ATTEMPTS - 1) { assertEquals(TranscribeOutcome.FAILED, runner.transcribe(a)) }
        assertEquals("failed", f.store.jobState(a, "transcribe")); assertEquals(TranscriptionRunner.MAX_ATTEMPTS, f.store.jobAttempts(a, "transcribe"))
        assertEquals(TranscribeOutcome.GAVE_UP, runner.transcribe(a))
        model = FakeWhisper { _, _, _ -> throw OutOfMemoryError("test") }
        assertEquals(TranscribeOutcome.FAILED, runner.transcribe(b))
        assertEquals("pending", f.store.jobState(b, "transcribe"))
    }

    @Test fun aNoteForgottenWhileTheModelLoadsLeavesNoJob() {
        val id = voice()
        val r = TranscriptionRunner(currentStore = { current }, openEngine = {
            f.store.forgetter.forgetItem(id)
            SpeechEngine(SpeechModels.tiny, model, TestVocab.tokenizer)
        })
        assertEquals(TranscribeOutcome.FORGOTTEN, r.transcribe(id))
        assertNull(f.store.jobState(id, "transcribe")); assertEquals(0, f.store.pendingJobs("transcribe").size)
        assertNull(f.store.beginJob(id, "transcribe", TranscriptionRunner.MAX_ATTEMPTS)); assertNull(f.store.jobState(id, "transcribe"))
    }

    @Test fun keptCorrectionAndNothingToDoCloseTheJob() {
        val id = voice()
        f.store.correctTranscript(id, "Call Maa at 5")
        f.store.requeueJob(id, "transcribe")
        assertEquals(TranscribeOutcome.KEPT_CORRECTION, runner.transcribe(id))
        assertEquals("done", f.store.jobState(id, "transcribe"))
        val plain = f.note("no audio here")
        f.store.requeueJob(plain, "transcribe")
        assertEquals(TranscribeOutcome.NOTHING_TO_DO, runner.transcribe(plain))
        assertEquals("done", f.store.jobState(plain, "transcribe"))
        assertEquals(0, runner.transcribePending())
        assertEquals(0, opened)
    }

    /** Three tries that each killed the process (counted before the model ran, never finished): the note is not tried a fourth time. */
    @Test fun aNoteThatKeepsKillingTheProcessIsGivenUp() {
        val id = voice(); val next = voice()
        repeat(TranscriptionRunner.MAX_ATTEMPTS) { f.store.beginJob(id, "transcribe", TranscriptionRunner.MAX_ATTEMPTS) }
        assertEquals(0, runner.transcribePending())
        assertEquals("failed", f.store.jobState(id, "transcribe"))
        assertEquals("", f.store.getItem(id)!!.text)
        assertEquals(1, model.encodes, "only the next note ran the model")
        assertEquals("call mom", f.store.getItem(next)!!.text)
        // "Transcribe now" gives it one more go
        f.store.requeueJob(id, "transcribe")
        assertEquals(TranscribeOutcome.DONE, runner.transcribe(id))
    }

    @Test fun withoutAModelNothingIsCountedAndTheNoteWaits() {
        val id = voice()
        val none = TranscriptionRunner(currentStore = { current }, openEngine = { null })
        assertEquals(TranscribeOutcome.NO_MODEL, none.transcribe(id))
        assertEquals(1, none.transcribePending())
        assertEquals("pending", f.store.jobState(id, "transcribe")); assertEquals(0, f.store.jobAttempts(id, "transcribe"))
        current = null
        assertEquals(TranscribeOutcome.LOCKED, runner.transcribe(id)); assertEquals(-1, runner.transcribePending())
        assertTrue(opened == 0)
    }
}
