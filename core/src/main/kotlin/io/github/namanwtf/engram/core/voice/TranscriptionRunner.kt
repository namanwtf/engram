package io.github.namanwtf.engram.core.voice

import io.github.namanwtf.engram.core.model.TranscriptWrite
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.MemoryStore

/** How a transcription ended. */
enum class TranscribeOutcome {
    DONE,
    /** No speech model is usable on this phone. */
    NO_MODEL,
    /** The memory locked: the try is taken back and the note waits for the next run. */
    LOCKED,
    /** Stopped from outside (Android stopped the job): the try is taken back. */
    STOPPED,
    FAILED,
    /** Not a voice note, or nothing waits. */
    NOTHING_TO_DO,
    /** The person's own text was kept. */
    KEPT_CORRECTION,
    /** It was tried [TranscriptionRunner.MAX_ATTEMPTS] times (or the process died that often while trying): not tried again until asked. */
    GAVE_UP,
    /** The note was forgotten while the model ran: nothing was written. */
    FORGOTTEN,
}

/** A model ready to run: opened once per run and shared by every note of that run. */
class SpeechEngine(val config: WhisperConfig, val model: WhisperModel, val tokenizer: WhisperTokenizer, val suppress: Suppress = Suppress(emptySet(), emptySet())) : AutoCloseable {
    override fun close() = model.close()
}

/**
 * Turns voice notes into text, against whichever memory is open. [currentStore] is the open store or null when locked; a run notices a
 * lock when the store it started with is no longer the current one, between decoding steps. [openEngine] opens the model (null when no
 * model is usable); it is called at most once per run, and only when a note really needs it.
 *
 * Each note's try is counted and committed before the model runs ([MemoryStore.beginJob]), so a note that crashes the process is tried
 * at most [MAX_ATTEMPTS] times. A try that was stopped from outside (a lock, the end of charging) is taken back: at once when the memory
 * is still open, else at the start of the next run (the process usually outlives a lock).
 *
 * The decrypted audio exists only in memory, as a byte array and then floats; both are zeroed when done.
 */
class TranscriptionRunner(
    private val currentStore: () -> MemoryStore?,
    private val openEngine: () -> SpeechEngine?,
    private val onProgress: (itemId: String, done: Int, total: Int) -> Unit = { _, _, _ -> },
    private val onEnd: (itemId: String) -> Unit = {},
) {
    /** One transcription at a time: the model needs hundreds of megabytes. */
    private val running = Any()
    private val refunds = LinkedHashSet<String>()

    /** Every voice note waiting for text, oldest first, until [shouldStop] or the memory locks. Returns how many still wait (-1: locked). */
    fun transcribePending(shouldStop: () -> Boolean = { false }): Int = synchronized(running) {
        val store = currentStore() ?: return -1
        applyRefunds(store)
        val ids = synchronized(store.lock) { if (currentStore() !== store) return -1 else store.pendingJobs(JOB).map { it.first } }
        var left = ids.size
        Engine().use { engine ->
            for (id in ids) {
                if (shouldStop() || currentStore() !== store) break
                when (one(store, id, engine, shouldStop)) {
                    TranscribeOutcome.LOCKED, TranscribeOutcome.STOPPED, TranscribeOutcome.NO_MODEL -> break
                    else -> left--
                }
            }
        }
        left
    }

    /** One note, now ("Transcribe now"). */
    fun transcribe(itemId: String, shouldStop: () -> Boolean = { false }): TranscribeOutcome = synchronized(running) {
        val store = currentStore() ?: return TranscribeOutcome.LOCKED
        applyRefunds(store)
        Engine().use { one(store, itemId, it, shouldStop) }
    }

    /** The model of one run, opened when the first note needs it. */
    private inner class Engine : AutoCloseable {
        private var opened = false
        private var engine: SpeechEngine? = null
        fun get(): SpeechEngine? { if (!opened) { opened = true; engine = openEngine() }; return engine }
        override fun close() { runCatching { engine?.close() }; engine = null }
    }

    private fun applyRefunds(store: MemoryStore) {
        if (refunds.isEmpty()) return
        val ids = refunds.toList()
        runCatching { synchronized(store.lock) { if (currentStore() === store) { ids.forEach { store.refundJobAttempt(it, JOB) }; refunds.removeAll(ids.toSet()) } } }
    }

    /** Takes the try back now if the memory is still open, else at the next run. */
    private fun refund(store: MemoryStore, itemId: String) {
        val done = runCatching { synchronized(store.lock) { if (currentStore() === store) { store.refundJobAttempt(itemId, JOB); true } else false } }.getOrDefault(false)
        if (!done) refunds += itemId
    }

    private fun one(store: MemoryStore, itemId: String, engine: Engine, shouldStop: () -> Boolean): TranscribeOutcome {
        val gone = { shouldStop() || currentStore() !== store }
        val attachmentId: String = synchronized(store.lock) {
            if (currentStore() !== store) return TranscribeOutcome.LOCKED
            val item = store.getItem(itemId) ?: return TranscribeOutcome.FORGOTTEN
            // both close the job: a job left pending here would be picked up again on every run
            val att = item.attachments.firstOrNull { it.kind == VoiceFormat.ATTACHMENT_KIND }
                ?: run { store.closeJob(itemId, JOB); return TranscribeOutcome.NOTHING_TO_DO }
            if (store.transcriptOf(itemId)?.userState == UserState.CORRECTED) { store.closeJob(itemId, JOB); return TranscribeOutcome.KEPT_CORRECTION }
            att.id
        }
        // the model is opened before the try is counted: a model that cannot be opened is not this note's fault
        val e = try { engine.get() } catch (t: Throwable) { null } ?: return TranscribeOutcome.NO_MODEL
        synchronized(store.lock) {
            if (currentStore() !== store) return TranscribeOutcome.LOCKED
            store.beginJob(itemId, JOB, MAX_ATTEMPTS)
                ?: return if (store.getItem(itemId) == null) TranscribeOutcome.FORGOTTEN else TranscribeOutcome.GAVE_UP
        }
        var bytes: ByteArray? = null
        var samples: FloatArray? = null
        onProgress(itemId, 0, 0)
        try {
            bytes = synchronized(store.lock) {
                if (currentStore() !== store) { refund(store, itemId); return TranscribeOutcome.LOCKED }
                store.readAttachment(attachmentId)
            } ?: return TranscribeOutcome.FORGOTTEN
            val pcm = Wav.decode(bytes)
            bytes.fill(0); bytes = null
            require(pcm.sampleRate == VoiceFormat.SAMPLE_RATE) { "sample rate ${pcm.sampleRate}" }
            samples = pcm.samples
            val cfg = e.config
            val options = DecodeOptions(languages = cfg.languages, maxTokens = cfg.maxTokens, suppress = e.suppress.always, beginSuppress = e.suppress.atBegin)
            val result = Transcriber(e.model, e.tokenizer, options).transcribe(pcm.samples, gone) { d, t -> onProgress(itemId, d, t) }
            if (result == null) {
                refund(store, itemId)
                return if (currentStore() !== store) TranscribeOutcome.LOCKED else TranscribeOutcome.STOPPED
            }
            val written = synchronized(store.lock) {
                if (currentStore() !== store) { refund(store, itemId); return TranscribeOutcome.LOCKED }
                store.setTranscript(itemId, attachmentId, result.text, cfg.modelId, result.languages.joinToString(","), result.confidence)
            }
            return when (written) {
                TranscriptWrite.STORED -> TranscribeOutcome.DONE
                TranscriptWrite.KEPT_CORRECTION -> TranscribeOutcome.KEPT_CORRECTION
                TranscriptWrite.GONE -> TranscribeOutcome.FORGOTTEN
            }
        } catch (t: Throwable) { // an OutOfMemoryError included: the try counts, the note is tried again until the cap, the app goes on
            if (currentStore() !== store) { refund(store, itemId); return TranscribeOutcome.LOCKED }
            val forgotten = runCatching { synchronized(store.lock) { store.getItem(itemId) == null } }.getOrDefault(false)
            if (forgotten) return TranscribeOutcome.FORGOTTEN
            runCatching { synchronized(store.lock) { if (currentStore() === store) store.jobError(itemId, JOB, t.javaClass.simpleName, MAX_ATTEMPTS) } }
            return TranscribeOutcome.FAILED
        } finally {
            bytes?.fill(0)
            samples?.fill(0f)
            onEnd(itemId)
        }
    }

    companion object {
        const val JOB = "transcribe"
        const val MAX_ATTEMPTS = 3
    }
}
