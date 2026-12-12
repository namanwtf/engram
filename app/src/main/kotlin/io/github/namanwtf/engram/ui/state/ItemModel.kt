package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.TranscriptInfo
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.voice.SpeechStatus
import io.github.namanwtf.engram.core.voice.TranscribeOutcome
import io.github.namanwtf.engram.voice.TranscribeProgress
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.core.ocr.OcrOutcome
import io.github.namanwtf.engram.ocr.OcrRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope

/** A link of an item, with the name of what it points at ("mentions Asha Sharma"). */
data class LinkView(val link: Link, val targetName: String?, val targetEntityId: String?, val targetType: EntityType?)

data class ItemDetail(
    val item: Item,
    val extractions: List<StoredExtraction>,
    val links: List<LinkView>,
    val commitments: List<Commitment>,
    /** For a voice note: where its text came from (null until it has been transcribed). */
    val transcript: TranscriptInfo? = null,
    /** For a voice note: the state of its transcription job ("pending", "failed", "done") or null. */
    val transcribeJob: String? = null,
    /** For a voice note: whether this phone can transcribe at all. */
    val speech: SpeechStatus? = null,
    /** Whether pictures can be read on this phone now (models imported, enough memory). */
    val ocr: ModelPacks.OcrAvailability? = null,
    /** A picture of this item is waiting to be read (while charging). */
    val ocrQueued: Boolean = false,
)

sealed interface ItemLoad {
    data object Loading : ItemLoad
    data object Gone : ItemLoad
    /** Reading failed (not because Engram is locked). */
    data object Failed : ItemLoad
    data class Ready(val detail: ItemDetail) : ItemLoad
}

/** Reading one item with everything derived from it, and the person's corrections to it. */
class ItemModel(private val c: AppController, private val scope: CoroutineScope) {

    @OptIn(ExperimentalCoroutinesApi::class)
    fun detail(id: String): Flow<ItemLoad> = c.version.mapLatest {
        val r = c.attempt {
            val item = getItem(id) ?: return@attempt ItemLoad.Gone
            val names = graph.entities(null, 5000).associateBy { it.id }
            val voice = item.kind == ItemKind.VOICE
            ItemLoad.Ready(
                ItemDetail(
                    item = item,
                    extractions = graph.extractionsOf(id),
                    links = graph.linksOf(id).filter { it.srcId == id }.map { l ->
                        val e = if (l.dstType == "entity") names[l.dstId] else null
                        LinkView(l, e?.name, e?.id, e?.type)
                    },
                    commitments = graph.commitments(false, id),
                    transcript = if (voice) transcriptOf(id) else null,
                    transcribeJob = if (voice) jobState(id, "transcribe") else null,
                    speech = if (voice) c.app.voice.status() else null,
                    ocrQueued = isJobPending(id, MemoryStore.JOB_OCR),
                ),
            )
        }
        when (r) {
            is Outcome.Ok -> (r.value as? ItemLoad.Ready)?.let { ready ->
                val hasPicture = ready.detail.item.attachments.any { it.kind == "image" }
                if (!hasPicture) ready
                else ItemLoad.Ready(ready.detail.copy(ocr = withContext(Dispatchers.IO) { runCatching { OcrRunner.availability(c.app) }.getOrNull() }))
            } ?: r.value
            is Outcome.Failed -> ItemLoad.Failed
            Outcome.Locked -> ItemLoad.Loading
        }
    }

    private val _reading = MutableStateFlow<Set<String>>(emptySet())
    /** Items whose pictures are being read right now (the "Read text now" button shows progress). */
    val reading: StateFlow<Set<String>> = _reading

    /** "Read text now": reads the item's pictures on demand. Stops if Engram locks (this scope is cancelled with the session). */
    fun readTextNow(id: String) {
        if (id in _reading.value) return
        _reading.update { it + id }
        scope.launch {
            try {
                val o = modelCall { stop ->
                    // nothing that goes wrong in a reading may take the app down: it is said in words
                    try { OcrRunner.readItem(c.app, id, stop) } catch (t: OutOfMemoryError) { OcrOutcome.TooLarge("OutOfMemoryError") }
                    catch (t: kotlinx.coroutines.CancellationException) { throw t } catch (t: Exception) { OcrOutcome.Failed(t.javaClass.simpleName) }
                }
                when (o) {
                    is OcrOutcome.Read -> c.message(R.string.ocr_msg_read)
                    OcrOutcome.NothingFound -> c.message(R.string.ocr_msg_nothing)
                    OcrOutcome.NotReady -> c.message(R.string.ocr_msg_not_ready)
                    is OcrOutcome.Mismatch -> c.message(R.string.ocr_msg_mismatch)
                    is OcrOutcome.ModelFailed -> c.message(R.string.ocr_msg_model_failed)
                    is OcrOutcome.TooLarge -> c.message(R.string.ocr_msg_too_large)
                    is OcrOutcome.Failed, OcrOutcome.NoPicture -> c.message(R.string.ocr_msg_failed)
                    OcrOutcome.Locked -> Unit
                }
            } finally {
                _reading.update { it - id }
                c.changed()
            }
        }
    }

    fun retry() { c.changed() }

    /**
     * Runs a blocking model call on the IO pool (it may wait minutes for the model lock while the other kind of model runs, which
     * must not hold a thread of the shared Default pool). [block] gets a stop check that turns true when this coroutine is cancelled;
     * a waiter on the model lock is woken at once then (a completion handler would only run once the blocking call returned).
     */
    private suspend fun <T> modelCall(block: (stop: () -> Boolean) -> T): T = coroutineScope {
        val waker = launch { try { awaitCancellation() } finally { c.app.models.work.wake() } }
        try {
            withContext(Dispatchers.IO) {
                val job = coroutineContext[Job]
                block { job?.isActive == false }
            }
        } finally { waker.cancel() }
    }

    /** A change the person made on this screen: if it did not go through, they are told (nothing is said when Engram locked meanwhile). */
    private fun change(block: io.github.namanwtf.engram.core.store.MemoryStore.() -> Unit) {
        scope.launch { c.changeAndSay(null, R.string.msg_action_failed, block) }
    }

    fun confirmExtraction(e: StoredExtraction) = change { graph.setExtractionState(e.id, UserState.CONFIRMED) }

    /** "This is wrong": the fact is hidden and never comes back when the text is read again. Its links and promise go with it. */
    fun rejectExtraction(e: StoredExtraction, links: List<LinkView>, commitments: List<Commitment>) {
        scope.launch {
            // "removed" is said only when it was (the change is one transaction: it happens completely or not at all)
            c.changeAndSay(R.string.msg_fact_removed, R.string.msg_action_failed) {
                db.transaction {
                    graph.setExtractionState(e.id, UserState.REJECTED)
                    links.filter { it.link.extractionId == e.id }.forEach { graph.setLinkState(it.link.id, UserState.REJECTED) }
                    if (e.kind == "promise") {
                        val what = e.attrs["what"] ?: e.value
                        commitments.filter { it.what == what && it.state == "open" }.forEach { graph.setCommitmentState(it.id, "dropped") }
                    }
                    refreshGist(e.itemId) // the title may have come from this fact
                }
            }
        }
    }

    fun restoreExtraction(e: StoredExtraction) = change { db.transaction { graph.setExtractionState(e.id, UserState.AUTO); refreshGist(e.itemId) } }

    fun rejectLink(l: Link) = change { graph.setLinkState(l.id, UserState.REJECTED) }

    fun setCommitmentState(id: String, state: String) = change { graph.setCommitmentState(id, state) }

    /** The person's name on a fact was spelled wrong or is someone else: rename the person it points at (this may merge two people). */
    fun renameEntity(entityId: String, name: String) {
        if (name.isBlank()) return
        change { db.transaction { graph.renameEntity(entityId, name.trim()) } }
    }

    /**
     * Saves the edit dialog. Only what changed is sent: an unchanged text is not written again, so a new title on a voice note does not
     * count as the person's own words and its transcription keeps waiting (D62).
     */
    fun saveText(item: Item, title: String, text: String) {
        val t = title.trim().takeIf { it != item.title.trim() }
        val x = text.trim().takeIf { it != item.text.trim() }
        if (t == null && x == null) return
        scope.launch { c.changeAndSay(R.string.msg_item_updated, R.string.msg_save_failed) { updateItem(item.id, title = t, text = x) } }
    }

    fun setSensitivity(id: String, s: Sensitivity) = change { updateItem(id, sensitivity = s) }

    fun clearDue(id: String) = change { updateItem(id, clearDue = true) }

    /** The decrypted bytes of an attachment, in memory only (for playing a voice note). Null when locked or gone. */
    suspend fun audio(attachmentId: String): ByteArray? = c.store { readAttachment(attachmentId) }

    /** Voice notes being transcribed now, with how far each has got. */
    val transcribing: StateFlow<Map<String, TranscribeProgress>> get() = c.app.voice.progress

    /** "Transcribe now": runs at once (not waiting for the charger), off the main thread; stops if Engram locks. */
    fun transcribeNow(id: String) {
        c.scope.launch {
            c.store { requeueJob(id, "transcribe") } ?: return@launch
            c.changed()
            val outcome = modelCall { stop -> c.app.voice.transcribe(id, stop) }
            when (outcome) {
                TranscribeOutcome.DONE -> c.message(R.string.msg_transcribed)
                TranscribeOutcome.KEPT_CORRECTION -> c.message(R.string.msg_transcript_kept)
                // the model may have been found not to fit only now, when it was opened: say what is wrong, not "import it"
                TranscribeOutcome.NO_MODEL -> c.message(
                    when (val st = withContext(Dispatchers.IO) { c.app.voice.status() }) {
                        is SpeechStatus.NeedsAttention -> if (st.mismatch) R.string.msg_speech_mismatch else R.string.msg_speech_damaged
                        else -> R.string.transcript_no_model
                    },
                )
                TranscribeOutcome.FAILED, TranscribeOutcome.GAVE_UP -> c.message(R.string.msg_transcribe_failed)
                TranscribeOutcome.LOCKED, TranscribeOutcome.STOPPED, TranscribeOutcome.NOTHING_TO_DO, TranscribeOutcome.FORGOTTEN -> Unit
            }
            c.changed()
        }
    }

    /** The person's own version of a transcript: it replaces the model's text and is never replaced by a later run. */
    fun correctTranscript(id: String, text: String) {
        scope.launch { c.changeAndSay(R.string.msg_item_updated, R.string.msg_save_failed) { correctTranscript(id, text.trim()) } }
    }

    /** [then] runs only when the item was really forgotten. */
    fun forget(id: String, then: () -> Unit) {
        scope.launch {
            if (c.changeAndSay(R.string.msg_forgotten, R.string.msg_forget_failed) { forgetter.forgetItem(id) } is Outcome.Ok) then()
        }
    }
}
