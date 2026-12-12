package io.github.namanwtf.engram.core.ocr

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** One item's pictures through [OcrItem] and a whole run through [OcrBatch], with a real store and fake networks. */
class OcrItemTest {
    private val f = StoreFixture().also { it.store.consents.set(CaptureSource.SCREENSHOT.wire, true) }
    private val access = object : OcrItem.StoreAccess {
        override fun <T> on(block: MemoryStore.() -> T): T? = synchronized(f.store.lock) { f.store.block() }
    }
    private val jobs = object : OcrBatch.Jobs {
        override fun pending() = f.store.pendingJobs(MemoryStore.JOB_OCR).map { it.first }
        override fun stillPending(itemId: String) = f.store.isJobPending(itemId, MemoryStore.JOB_OCR)
        override fun retry(itemId: String, why: String, maxAttempts: Int) = f.store.retryJob(itemId, MemoryStore.JOB_OCR, why, maxAttempts)
    }

    private fun screenshot(): String =
        f.note("", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT, attachments = listOf(NewAttachment("image", "image/png", ByteArray(2000) { 7 })))

    private fun blobOf(id: String): String = f.db.query("SELECT blob_name FROM attachments WHERE item_id = ?", listOf(id)) { it.getString(0) }.single()

    private fun text(s: String) = OcrResult(listOf(OcrLine(s, 0.9f, emptyList(), OcrScript.LATIN)), 1, false)

    private fun pending() = f.store.pendingJobs(MemoryStore.JOB_OCR).map { it.first }

    private fun run(recognise: (ByteArray, () -> Boolean) -> OcrResult?) =
        OcrBatch.run(jobs, { false }) { id -> OcrItem.read(access, id, "fake", { false }, recognise) }

    @Test fun onlyAKindWithWorkWaitingHasPendingJobs() {
        assertFalse(f.store.hasPendingJobs(MemoryStore.JOB_OCR))
        val a = screenshot()
        assertTrue(f.store.hasPendingJobs(MemoryStore.JOB_OCR))
        assertFalse(f.store.hasPendingJobs("transcribe"), "a queued picture arms nothing for voice notes")
        run { _, _ -> text("done") }
        assertFalse(f.store.hasPendingJobs(MemoryStore.JOB_OCR))
        assertFalse(f.store.isJobPending(a, MemoryStore.JOB_OCR))
    }

    @Test fun aDamagedOrMissingPictureFileDoesNotStopTheItemsBehindIt() {
        val damaged = screenshot(); val missing = screenshot(); val good = screenshot()
        f.blobs.blobs[blobOf(damaged)]!!.let { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x55).toByte() } // fails authentication
        f.blobs.blobs.remove(blobOf(missing))
        assertIs<OcrOutcome.Failed>(OcrItem.read(access, damaged, "fake", { false }) { _, _ -> text("never") })
        assertIs<OcrOutcome.Failed>(OcrItem.read(access, missing, "fake", { false }) { _, _ -> text("never") })

        val first = run { _, _ -> text("quokkapass") }
        assertEquals(1, first.read); assertEquals(2, first.retried)
        assertEquals("quokkapass", f.store.recognizedText(good).single().text, "the picture behind the broken ones is read")
        assertEquals(listOf(damaged, missing), pending(), "the broken ones count a try and stay queued")
        repeat(OcrBatch.MAX_ATTEMPTS - 1) { run { _, _ -> text("x") } }
        assertTrue(pending().isEmpty(), "after its tries a broken picture no longer comes back")
    }

    @Test fun aNetworkThatFailsWhileRunningEndsTheRunAndFailsNoJob() {
        val a = screenshot(); val b = screenshot()
        var calls = 0
        val r = run { _, _ -> calls++; throw ModelRunFailure(null, "Got invalid dimensions for input") }
        assertEquals(OcrOutcome.ModelFailed(null, "Got invalid dimensions for input"), r.stoppedBy)
        assertEquals(1, calls)
        assertEquals(listOf(a, b), pending())
        assertEquals(0L, f.db.query("SELECT attempts FROM jobs WHERE item_id = ?", listOf(a)) { it.getLong(0) }.single(), "no try is counted against the picture")
    }

    @Test fun aRecogniserWithTheWrongOutputShapeIsAModelFailure() {
        val bad = object : RecognitionModel {
            override val script = OcrScript.DEVANAGARI
            override val dictionary = CtcDictionary(listOf("a"))
            override fun run(input: Chw) = RecOutput(FloatArray(2), 0, 3)
        }
        val pipeline = OcrPipeline({ input -> FloatArray(input.width * input.height) { i -> if (input.data[i] < 0f) 0.95f else 0.01f } }, listOf(bad), detMinSide = 32, detMaxSide = 4096)
        val page = RgbImage(128, 64, IntArray(128 * 64) { i -> if (i % 128 in 20..100 && i / 128 in 20..40) 0xFF000000.toInt() else -1 })
        val e = kotlin.test.assertFailsWith<ModelRunFailure> { pipeline.read(page) }
        assertEquals(OcrScript.DEVANAGARI, e.script)
        val detectorWrong = OcrPipeline({ FloatArray(3) }, listOf(bad), detMinSide = 32, detMaxSide = 4096)
        assertEquals(null, kotlin.test.assertFailsWith<ModelRunFailure> { detectorWrong.read(page) }.script)
    }

    @Test fun memoryProblemsAreRetriedAndAnUndecodablePictureIsDone() {
        val a = screenshot()
        assertIs<OcrOutcome.TooLarge>(OcrItem.read(access, a, "fake", { false }) { _, _ -> throw OutOfMemoryError() })
        assertIs<OcrOutcome.TooLarge>(OcrItem.read(access, a, "fake", { false }) { _, _ -> throw ModelRunFailure(null, "std::bad_alloc") })
        assertIs<OcrOutcome.Mismatch>(OcrItem.read(access, a, "fake", { false }) { _, _ -> throw DictionaryMismatch(OcrScript.LATIN, 5, 4) })
        assertEquals(listOf(a), pending())
        // Android could not decode it: read as holding no text, and the job is done
        assertEquals(OcrOutcome.NothingFound, OcrItem.read(access, a, "fake", { false }) { _, _ -> null })
        assertTrue(pending().isEmpty())
    }

    @Test fun anItemReadOnDemandDuringARunIsSkipped() {
        val a = screenshot(); val b = screenshot()
        val read = ArrayList<String>()
        OcrBatch.run(jobs, { false }) { id ->
            if (id == a) OcrItem.read(access, b, "fake", { false }) { _, _ -> text("on demand") } // "Read text now" on b meanwhile
            read += id
            OcrItem.read(access, id, "fake", { false }) { _, _ -> text("batch") }
        }
        assertEquals(listOf(a), read)
        assertEquals("on demand", f.store.recognizedText(b).single().text)
    }
}
