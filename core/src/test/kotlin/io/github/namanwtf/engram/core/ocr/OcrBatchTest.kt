package io.github.namanwtf.engram.core.ocr

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OcrBatchTest {
    /** The jobs of a real store, as the runner on the phone uses them. */
    private class StoreJobs(val s: MemoryStore) : OcrBatch.Jobs {
        override fun pending() = s.pendingJobs(MemoryStore.JOB_OCR).map { it.first }
        override fun fail(itemId: String, why: String) { s.failJob(itemId, MemoryStore.JOB_OCR, why) }
        override fun retry(itemId: String, why: String, maxAttempts: Int) = s.retryJob(itemId, MemoryStore.JOB_OCR, why, maxAttempts)
    }

    private fun withPictures(n: Int): Pair<StoreFixture, List<String>> {
        val f = StoreFixture()
        f.store.consents.set(CaptureSource.SCREENSHOT.wire, true)
        val ids = (1..n).map { f.note("", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT, attachments = listOf(NewAttachment("image", "image/png", ByteArray(100) { 1 }))) }
        return f to ids
    }

    private fun pending(f: StoreFixture) = f.store.pendingJobs(MemoryStore.JOB_OCR).map { it.first }

    @Test fun anEngineThatCannotLoadLeavesEveryJobQueuedAndStopsAtOnce() {
        val (f, ids) = withPictures(3)
        var tries = 0
        val r = OcrBatch.run(StoreJobs(f.store), { false }) { tries++; OcrOutcome.NotReady }
        assertEquals(1, tries, "the models are loaded once per run, not once per item")
        assertEquals(OcrOutcome.NotReady, r.stoppedBy)
        assertEquals(ids, pending(f), "nothing is marked failed")
    }

    @Test fun aMismatchedDictionaryStoresNothingAndKeepsTheJobs() {
        val (f, ids) = withPictures(2)
        val r = OcrBatch.run(StoreJobs(f.store), { false }) { OcrOutcome.Mismatch(OcrScript.LATIN) }
        assertEquals(OcrOutcome.Mismatch(OcrScript.LATIN), r.stoppedBy)
        assertEquals(ids, pending(f))
        assertTrue(f.store.recognizedText(ids[0]).isEmpty())
    }

    @Test fun aTooLargePictureIsTriedAFewTimesThenFailedAndRequeuedWhenAModelChanges() {
        val (f, ids) = withPictures(2)
        val big = ids[0]
        repeat(OcrBatch.MAX_ATTEMPTS - 1) {
            OcrBatch.run(StoreJobs(f.store), { false }) { if (it == big) OcrOutcome.TooLarge("OutOfMemoryError") else OcrOutcome.NotReady }
            assertTrue(big in pending(f), "still queued after a too-large try")
        }
        val last = OcrBatch.run(StoreJobs(f.store), { false }) { if (it == big) OcrOutcome.TooLarge("OutOfMemoryError") else OcrOutcome.NotReady }
        assertEquals(1, last.failed)
        assertEquals(listOf(ids[1]), pending(f), "after its last try it no longer loops")

        // a broken picture fails at once
        OcrBatch.run(StoreJobs(f.store), { false }) { OcrOutcome.Failed("decode") }
        assertTrue(pending(f).isEmpty())

        // a new or replaced model: everything that failed is tried again, from zero tries
        f.store.requeueFailedJobs(MemoryStore.JOB_OCR)
        assertEquals(ids.toSet(), pending(f).toSet())
        assertTrue(f.store.retryJob(big, MemoryStore.JOB_OCR, "again", OcrBatch.MAX_ATTEMPTS), "the count started again")
    }

    @Test fun eachItemIsReadOnceAndAStopIsHonoured() {
        val jobs = object : OcrBatch.Jobs {
            override fun pending() = listOf("a", "b", "a", "c")
            override fun fail(itemId: String, why: String) = error("not expected")
            override fun retry(itemId: String, why: String, maxAttempts: Int) = error("not expected")
        }
        val read = ArrayList<String>()
        assertEquals(3, OcrBatch.run(jobs, { false }) { read += it; OcrOutcome.NothingFound }.read)
        assertEquals(listOf("a", "b", "c"), read)
        read.clear()
        val r = OcrBatch.run(jobs, { read.size >= 1 }) { read += it; OcrOutcome.Read(3, 0.9f) }
        assertEquals(listOf("a"), read); assertEquals(OcrOutcome.Locked, r.stoppedBy)
        val locked = object : OcrBatch.Jobs by jobs { override fun pending(): List<String>? = null }
        assertEquals(OcrOutcome.Locked, OcrBatch.run(locked, { false }) { error("no reading while locked") }.stoppedBy)
    }

    private fun readiness(det: Boolean = true, detProbe: ModelProbe? = ModelProbe(true), vararg recs: RecognizerFacts) =
        OcrReadiness.of(det, detProbe, recs.toList(), "det", { "rec-" + it.wire }, { "dict-" + it.wire })

    @Test fun readyNeedsADictionaryThatFitsTheModel() {
        val latin = OcrScript.LATIN; val deva = OcrScript.DEVANAGARI
        // an imported dictionary, model not opened yet: ready (the class count is checked at the first run)
        assertEquals(OcrReadiness.Ready(listOf(latin)), readiness(recs = arrayOf(RecognizerFacts(latin, true, 95, null))))
        // no dictionary file and no list inside the model: the dictionary is missing, not ready
        assertEquals(OcrReadiness.Missing(listOf("dict-latin")), readiness(recs = arrayOf(RecognizerFacts(latin, true, null, ModelProbe(true, null, 97)))))
        // not opened yet and no file: not ready either (nothing says the model carries a list)
        assertEquals(OcrReadiness.Missing(listOf("dict-latin")), readiness(recs = arrayOf(RecognizerFacts(latin, true, null, null))))
        // the list inside the model counts
        assertEquals(OcrReadiness.Ready(listOf(latin)), readiness(recs = arrayOf(RecognizerFacts(latin, true, null, ModelProbe(true, 95, 97)))))
        // 95 tokens + blank + space = 97 classes; a model with 98 does not fit
        assertEquals(OcrReadiness.Mismatch(listOf(latin)), readiness(recs = arrayOf(RecognizerFacts(latin, true, 95, ModelProbe(true, null, 98)))))
        // one script fits, the other does not: ready for the one, the other is reported
        assertEquals(
            OcrReadiness.Ready(listOf(latin), listOf(deva)),
            readiness(recs = arrayOf(RecognizerFacts(latin, true, 95, null), RecognizerFacts(deva, true, 100, ModelProbe(true, null, 7)))),
        )
        // a file ONNX Runtime refused
        assertEquals(OcrReadiness.Broken(listOf("rec-latin")), readiness(recs = arrayOf(RecognizerFacts(latin, true, 95, ModelProbe(false)))))
        assertEquals(OcrReadiness.Broken(listOf("det")), readiness(detProbe = ModelProbe(false), recs = arrayOf(RecognizerFacts(latin, true, 95, null))))
        // nothing installed
        assertEquals(OcrReadiness.Missing(listOf("det", "rec-latin")), readiness(det = false, recs = arrayOf(RecognizerFacts(latin, false, null, null))))
        assertEquals(OcrReadiness.Missing(listOf("det")), readiness(det = false, recs = arrayOf(RecognizerFacts(latin, true, 95, null))))
    }
}
