package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiEligibility
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.link.AiClient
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
import io.github.namanwtf.engram.core.store.Todos
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.core.ocr.OcrOutcome
import io.github.namanwtf.engram.core.shots.ImageExpiry
import io.github.namanwtf.engram.core.shots.ImageState
import io.github.namanwtf.engram.core.shots.ScreenshotBacklog
import io.github.namanwtf.engram.ocr.OcrRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import io.github.namanwtf.engram.remind.Reminders
import io.github.namanwtf.engram.ui.common.decodePicture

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
    /** When "Remind me" is set for (D104), read with the rest, off the main thread. */
    val reminderAt: Long? = null,
    /** "Open in Atom" (D116): Atom's package when it is installed and checks out and this item may be offered (never a sensitive one). */
    val atomPackage: String? = null,
    /** The one-time note before the first "Open in Atom" was seen. */
    val atomNoteSeen: Boolean = true,
    /** Since when a picture of this item has waited to be read (null when none waits); five days or more is said (D191). */
    val ocrWaitingSince: Long? = null,
    /** For a screenshot: the person kept its full image, or it was removed and when (D190, D193); null when neither. */
    val image: ImageState? = null,
)

sealed interface ItemLoad {
    data object Loading : ItemLoad
    data object Gone : ItemLoad
    /** Reading failed (not because Engram is locked). */
    data object Failed : ItemLoad
    data class Ready(val detail: ItemDetail) : ItemLoad
}

/** Reading one item with everything derived from it, and the person's corrections to it. */
class ItemModel(private val c: AppController, private val scope: CoroutineScope) : ItemActions {

    @OptIn(ExperimentalCoroutinesApi::class)
    fun detail(id: String): Flow<ItemLoad> = c.version.mapLatest {
        val r = c.attempt {
            val item = getItem(id) ?: return@attempt ItemLoad.Gone
            val names = graph.entities(null, 5000).associateBy { it.id }
            // a voice note, or a screenshot that a voice note joined (D320)
            val voice = item.kind == ItemKind.VOICE || item.attachments.any { it.kind == "audio" }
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
                    ocrWaitingSince = ScreenshotBacklog(this).waitingSince(id),
                    image = if (item.kind == ItemKind.SCREENSHOT) ImageExpiry(this).state(id) else null,
                    reminderAt = runCatching { Reminders.book(c.app).at(id) }.getOrNull(),
                ),
            )
        }
        when (r) {
            is Outcome.Ok -> (r.value as? ItemLoad.Ready)?.let { ready ->
                val hasPicture = ready.detail.item.attachments.any { it.kind == "image" }
                val atom = if (AiEligibility.mayOpenInAtom(ready.detail.item)) atomTarget() else null
                val d = ready.detail.copy(atomPackage = atom, atomNoteSeen = c.prefs.openInAtomNoteSeen)
                if (!hasPicture) ItemLoad.Ready(d)
                else ItemLoad.Ready(d.copy(ocr = withContext(Dispatchers.IO) { runCatching { OcrRunner.availability(c.app) }.getOrNull() }))
            } ?: r.value
            is Outcome.Failed -> ItemLoad.Failed
            Outcome.Locked -> ItemLoad.Loading
        }
    }

    private val _reading = MutableStateFlow<Set<String>>(emptySet())
    /** Items whose pictures are being read right now (the "Read text now" button shows progress). */
    override val reading: StateFlow<Set<String>> = _reading

    /** "Read text now": reads the item's pictures on demand. Stops if Engram locks (this scope is cancelled with the session). */
    override fun readTextNow(id: String) {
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

    override fun retry() { c.changed() }

    /** "Keep this image" on a screenshot (D190): never offered for removal while it is set; off again lets it be offered when old. */
    override fun keepImage(id: String, keep: Boolean) {
        // said in words: from the page's menu (D280) nothing else shows that it took
        scope.launch { c.changeAndSay(if (keep) R.string.msg_image_kept else R.string.msg_image_not_kept, R.string.msg_action_failed) { ImageExpiry(this).keep(listOf(id), keep) } }
    }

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

    override fun confirmExtraction(e: StoredExtraction) = change { graph.setExtractionState(e.id, UserState.CONFIRMED) }

    /** "This is wrong": the fact is hidden and never comes back when the text is read again. Its links and promise go with it. */
    override fun rejectExtraction(e: StoredExtraction, links: List<LinkView>, commitments: List<Commitment>) {
        scope.launch {
            // "removed" is said only when it was (the change is one transaction: it happens completely or not at all)
            c.changeAndSay(R.string.msg_fact_removed, R.string.msg_action_failed) {
                db.transaction {
                    graph.setExtractionState(e.id, UserState.REJECTED)
                    links.filter { it.link.extractionId == e.id }.forEach { graph.setLinkState(it.link.id, UserState.REJECTED) }
                    if (e.kind == "promise") {
                        val what = e.attrs["what"] ?: e.value
                        // stored without a code when the text speaks of a secret (D411)
                        val stored = getItem(e.itemId)?.let { graph.storedPromiseWords(it, what) } ?: what
                        commitments.filter { (it.what == what || it.what == stored) && it.state == "open" }.forEach { graph.setCommitmentState(it.id, "dropped") }
                    }
                    refreshGist(e.itemId) // the title may have come from this fact
                }
            }
        }
    }

    override fun restoreExtraction(e: StoredExtraction) = change { db.transaction { graph.setExtractionState(e.id, UserState.AUTO); refreshGist(e.itemId) } }

    override fun rejectLink(l: Link) = change { graph.setLinkState(l.id, UserState.REJECTED) }

    override fun setCommitmentState(id: String, state: String) = change { graph.setCommitmentState(id, state) }

    override fun personIsSomeoneElse(personId: String, itemId: String, name: String) {
        val who = name.trim()
        if (who.isEmpty()) return
        scope.launch {
            when (val r = c.change { people.split(personId, itemId, who) }) {
                is Outcome.Ok -> if (r.value != null) c.message(R.string.msg_split, who) else c.message(R.string.msg_action_failed)
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    override fun notAPerson(personId: String) {
        scope.launch {
            when (val r = c.change { people.notAPerson(personId) }) {
                is Outcome.Ok -> c.message(if (r.value) R.string.msg_person_removed else R.string.msg_action_failed)
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    override suspend fun capturesOf(personId: String): Int? = c.store { forgetter.countItemsOf(personId) }

    override fun forgetPerson(personId: String, withItems: Boolean) {
        scope.launch { c.changeAndSay(R.string.msg_forgotten, R.string.msg_forget_failed) { forgetter.forgetEntity(personId, withItems) } }
    }

    /** The person's name on a fact was spelled wrong or is someone else: rename the person it points at (this may merge two people). */
    override fun renameEntity(entityId: String, name: String) {
        if (name.isBlank()) return
        change { db.transaction { graph.renameEntity(entityId, name.trim()) } }
    }

    /**
     * Saves the edit sheet. Only what changed is sent: an unchanged text is not written again, so a new title on a voice note does not
     * count as the person's own words and its transcription keeps waiting (D62). A title or summary typed here is the person's own and
     * the rules never write over it (D103); an emptied summary goes back to the rules' one.
     */
    override fun saveEdit(item: Item, title: String, summary: String, text: String) {
        val t = title.trim().takeIf { it != item.title.trim() }
        val sm = summary.trim().takeIf { it != item.summary.orEmpty().trim() }
        val x = text.trim().takeIf { it != item.text.trim() }
        if (t == null && x == null && sm == null) return
        scope.launch { c.changeAndSay(R.string.msg_item_updated, R.string.msg_save_failed) { updateItem(item.id, title = t, text = x, summary = sm) } }
    }

    override fun setSensitivity(id: String, s: Sensitivity) = change { updateItem(id, sensitivity = s) }

    override fun clearDue(id: String) = change { updateItem(id, clearDue = true) }

    /** The decrypted bytes of an attachment, in memory only (for playing a voice note). Null when locked or gone. */
    override suspend fun audio(attachmentId: String): ByteArray? = c.store { readAttachment(attachmentId) }

    /** Voice notes being transcribed now, with how far each has got. */
    override val transcribing: StateFlow<Map<String, TranscribeProgress>> get() = c.app.voice.progress

    /** "Transcribe now": runs at once (not waiting for the charger), off the main thread; stops if Engram locks. */
    override fun transcribeNow(id: String) {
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
    override fun correctTranscript(id: String, text: String) {
        scope.launch { c.changeAndSay(R.string.msg_item_updated, R.string.msg_save_failed) { correctTranscript(id, text.trim()) } }
    }

    /** [then] runs only when the item was really forgotten. Its reminder goes with it (D104). */
    override fun forget(id: String, then: () -> Unit) {
        scope.launch {
            if (c.changeAndSay(R.string.msg_forgotten, R.string.msg_forget_failed) { forgetter.forgetItem(id) } is Outcome.Ok) {
                withContext(Dispatchers.IO) { Reminders.cancel(c.app, listOf(id)) }
                then()
            }
        }
    }

    override suspend fun picture(attachmentId: String, maxPx: Int): ImageBitmap? {
        val bytes = c.store { readAttachment(attachmentId) } ?: return null
        return withContext(Dispatchers.Default) { try { decodePicture(bytes, maxPx) } finally { bytes.fill(0) } }
    }

    // ---- to-dos (D281, D282) -------------------------------------------------------------------------------------------------

    /** Taps still being written: a second tap on the same circle meanwhile is ignored. */
    private val todoInFlight = java.util.Collections.synchronizedSet(HashSet<String>())

    override fun addTodo(itemId: String, what: String) {
        if (what.isBlank()) return
        scope.launch {
            when (c.change { Todos.add(this, itemId, what) }) {
                is Outcome.Ok -> c.message(R.string.msg_todo_added)
                is Outcome.Failed -> c.message(R.string.msg_save_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    /** The circle: done, with Undo for a few seconds, the same as the circle of a promise on Home (D202). */
    override fun tickTodo(todo: Commitment) {
        if (!todoInFlight.add(todo.id)) return
        scope.launch {
            val o = try { c.change { cards.promiseDone(todo.id) } } finally { todoInFlight.remove(todo.id) }
            when (o) {
                is Outcome.Ok -> o.value?.let { undo ->
                    c.emit(UiEvent.Undoable(R.string.msg_marked_done) {
                        scope.launch { c.changeAndSay(R.string.msg_done_undone, R.string.msg_action_failed) { cards.undoDone(undo) } }
                    })
                }
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    override fun reopenTodo(todo: Commitment) = change { Todos.reopen(this, todo.id) }

    override fun editTodo(todo: Commitment, what: String) {
        if (what.isBlank() || what.trim() == todo.what) return
        scope.launch { c.changeAndSay(R.string.msg_todo_saved, R.string.msg_save_failed) { Todos.edit(this, todo.id, what) } }
    }

    override fun deleteTodo(todo: Commitment) {
        scope.launch { c.changeAndSay(R.string.msg_todo_deleted, R.string.msg_action_failed) { Todos.delete(this, todo.id) } }
    }

    // ---- reminders (D104) ---------------------------------------------------------------------------------------------------

    private val _notifyPrompt = MutableStateFlow<NotifyPrompt?>(null)
    override val notifyPrompt: StateFlow<NotifyPrompt?> = _notifyPrompt
    private var waiting: Pair<String, Long>? = null
    private val _reminders = MutableStateFlow(0)

    init {
        scope.launch {
            c.notificationAnswers.collect { granted ->
                val w = waiting ?: return@collect
                if (granted) { waiting = null; setReminder(w.first, w.second) } else _notifyPrompt.value = NotifyPrompt.SETTINGS
            }
        }
    }

    override fun remind(item: Item, at: Long) {
        if (Reminders.canNotify(c.app)) { setReminder(item.id, at); return }
        waiting = item.id to at
        _notifyPrompt.value = NotifyPrompt.EXPLAIN
    }

    private fun setReminder(itemId: String, at: Long) {
        scope.launch {
            withContext(Dispatchers.IO) { Reminders.set(c.app, itemId, at) }
            _reminders.value++
            c.changed()
            c.message(R.string.remind_set, io.github.namanwtf.engram.ui.common.Format.when_(c.app.resources, at))
        }
    }

    override fun notifyContinue() {
        when (_notifyPrompt.value) {
            NotifyPrompt.EXPLAIN -> { _notifyPrompt.value = null; c.emit(UiEvent.AskNotifications) }
            NotifyPrompt.SETTINGS -> { _notifyPrompt.value = null; waiting = null; c.emit(UiEvent.OpenAppSettings) }
            null -> Unit
        }
    }

    override fun notifyDismiss() { _notifyPrompt.value = null; waiting = null }

    override fun cancelReminder(item: Item) {
        scope.launch {
            withContext(Dispatchers.IO) { Reminders.cancel(c.app, listOf(item.id)) }
            c.changed()
            c.message(R.string.remind_cancelled)
        }
    }

    override fun addToCalendar(title: String, startMs: Long?) = c.emit(UiEvent.CalendarInsert(title, startMs))

    override fun openLink(url: String) = c.emit(UiEvent.OpenUrl(url))

    override fun share(text: String) = c.emit(UiEvent.Share(text))

    /**
     * "Open in Atom": the item's words go to Atom's own share screen (an explicit intent to Atom's package, which was checked against
     * its pinned key); what Atom does with them is up to Atom's settings. Logged, like a request to Atom.
     */
    override fun openInAtom(item: Item, packageName: String, text: String) {
        if (!AiEligibility.mayOpenInAtom(item)) return
        // the one-time note counts as seen once the share has started (ShellEvents), not before
        scope.launch {
            // checked again at the tap: the package could have been replaced since the screen was shown
            if (atomTarget() != packageName) { c.message(R.string.ai_open_in_atom_gone); return@launch }
            // logged first: no row (Engram locked meanwhile), nothing shared
            c.store { audit.log(packageName, AuditAction.OPEN_IN_ATOM, item.sensitivity.wire, packageName, 1) } ?: return@launch
            c.emit(UiEvent.SendToApp(packageName, text))
            c.changed()
        }
    }

    /** Atom's package when it is installed, signed with its pinned key and takes shared text; else null. */
    private suspend fun atomTarget(): String? = try { atomClient.shareTarget() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    private val atomClient by lazy { AiClient(c.app) }

}
