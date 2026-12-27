package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiEligibility
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.link.AiClient
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.TranscriptInfo
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.origin.OriginAccess
import io.github.namanwtf.engram.origin.OriginState
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.RelatedNote
import io.github.namanwtf.engram.core.store.SearchFilter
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
    /** "Open in Atom" (D116): Atom's package when it is installed and checks out and this item may be offered (never a sensitive one). */
    val atomPackage: String? = null,
    /** The one-time note before the first "Open in Atom" was seen. */
    val atomNoteSeen: Boolean = true,
    /** Since when a picture of this item has waited to be read (null when none waits); five days or more is said (D191). */
    val ocrWaitingSince: Long? = null,
    /** For a screenshot: the person kept its full image, or it was removed and when (D190, D193); null when neither. */
    val image: ImageState? = null,
    /** Where the thing lives (D426): a web address, a file, a calendar event, or at least the app and the time; null when Engram has none. */
    val origin: Origin? = null,
    /** Whether that place is still there, as far as Engram can tell from this phone (never for a web address: no internet). */
    val originState: OriginState? = null,
    /** The app the thing came from, as a name to show (its label when this phone can see it, else what was recorded). */
    val originApp: String? = null,
    /** In how many notes each entity this note is linked to appears (D430), by entity id; this note included. */
    val entityCounts: Map<String, Int> = emptyMap(),
    /** The newest notes that share an entity with this one (D430), never a sensitive one. */
    val related: List<RelatedView> = emptyList(),
    /** For a stay at a named place: how many stays were kept there, this one included (D431); null otherwise, and for a sensitive stay. */
    val visits: Int? = null,
    /** Notes the person linked from this one (D453), newest first; each opens, and can be unlinked. Includes a sensitive note the person linked. */
    val noteLinks: List<Item> = emptyList(),
    /** Notes that link to this one (D453), newest first; read-only here. */
    val backlinks: List<Item> = emptyList(),
)

/** At most this many related notes on the Note screen (D430): the newest few. */
const val RELATED_NOTES = 5

/** A note related to the one open (D430): it, and the names of what they share. */
data class RelatedView(val item: Item, val via: List<String>)

/**
 * [rel] as the Note screen shows it (D430), in its order: each note as read ([items]; one that is gone since is left out), with the
 * names of what they share ([names] by entity id; one rejected since has none). A sensitive note is never a related note: the store's
 * read leaves them out, and this is the last check before the screen.
 */
internal fun relatedViews(rel: List<RelatedNote>, items: List<Item>, names: Map<String, String>): List<RelatedView> {
    val byId = items.associateBy { it.id }
    return rel.mapNotNull { r ->
        val item = byId[r.itemId]?.takeIf { it.sensitivity != Sensitivity.SENSITIVE } ?: return@mapNotNull null
        RelatedView(item, r.sharedEntityIds.mapNotNull { names[it] })
    }
}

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
                    // only the note's entity mentions here (D430); the note-to-note links the person made (D453) are their own blocks
                    links = graph.linksOf(id).filter { it.srcId == id && it.dstType == "entity" }.map { l ->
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
                    origin = origins.of(id),
                    // where it appears (D430): read only, from the graph
                    entityCounts = graph.noteCounts(
                        graph.linksOf(id).filter { it.srcId == id && it.dstType == "entity" && it.userState != UserState.REJECTED }.map { it.dstId },
                    ),
                    // how often the person was at a stay's named place (D431): read only, and not for a sensitive stay
                    visits = item.stay?.takeIf { it.placeName != null && item.sensitivity != Sensitivity.SENSITIVE }?.placeId?.let { local.visitsAt(it) },
                    related = graph.relatedNotes(id, RELATED_NOTES).let { rel ->
                        relatedViews(rel, itemsByIds(rel.map { it.itemId }), names.mapValues { it.value.name })
                    },
                    // the note-to-note links the person made (D453): read only, in the store's order (newest first, archived left out); itemsByIds keeps that order
                    noteLinks = itemsByIds(graph.outLinks(id)),
                    backlinks = itemsByIds(graph.backlinks(id)),
                ),
            )
        }
        when (r) {
            is Outcome.Ok -> (r.value as? ItemLoad.Ready)?.let { ready ->
                val hasPicture = ready.detail.item.attachments.any { it.kind == "image" }
                val atom = if (AiEligibility.mayOpenInAtom(ready.detail.item)) atomTarget() else null
                val o = ready.detail.origin
                val (state, app) = if (o == null) null to null else withContext(Dispatchers.IO) {
                    OriginAccess.check(c.app, o) to o.app?.let { OriginAccess.appName(c.app, it) }
                }
                val d = ready.detail.copy(atomPackage = atom, atomNoteSeen = c.prefs.openInAtomNoteSeen, originState = state, originApp = app)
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
                // ask Atom first when "Use Atom's AI" is on and it can read on-device (D448); null means it did not, so Engram reads itself
                val viaAtom = try { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.namanwtf.engram.link.AtomReader.readItem(c.app, id) } }
                    catch (t: kotlinx.coroutines.CancellationException) { throw t } catch (_: Throwable) { null }
                val o = viaAtom ?: modelCall { stop ->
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
    override fun linkNote(fromId: String, toId: String) = change { graph.linkNotes(fromId, toId) }
    override fun unlinkNote(fromId: String, toId: String) = change { graph.unlinkNotes(fromId, toId) }
    override suspend fun linkCandidates(itemId: String, query: String): List<Item> {
        val r = c.attempt {
            // never the note itself, nor one it already links to (the whole out-set, not just the newest shown on the screen)
            val exclude = graph.outLinks(itemId, Int.MAX_VALUE).toHashSet().apply { add(itemId) }
            // search leaves out calls, stays and archived notes already (shareableOnly); the recent list still has calls and stays, so filter them
            val found = if (query.isBlank()) items(40)
            else search.search(query, 40, 0, SearchFilter(shareableOnly = true)).map { it.item }
            found.filter { it.id !in exclude && !LocalOnly.isLocalOnly(it) }.take(20)
        }
        return (r as? Outcome.Ok)?.value ?: emptyList()
    }

    override fun setCommitmentState(id: String, state: String) = change { graph.setCommitmentState(id, state) }

    override fun personIsSomeoneElse(personId: String, itemId: String, name: String) {
        val who = name.trim()
        if (who.isEmpty()) return
        scope.launch {
            when (val r = c.change { personFixes.split(personId, itemId, who) }) {
                is Outcome.Ok -> if (r.value != null) c.message(R.string.msg_split, who) else c.message(R.string.msg_action_failed)
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    override fun notAPerson(personId: String) {
        scope.launch {
            when (val r = c.change { personFixes.notAPerson(personId) }) {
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

    override fun setPinned(id: String, pinned: Boolean) = change { this.setPinned(id, pinned) } // the store's, not this model's

    override fun setType(id: String, type: NoteType) = change { this.setType(id, type) } // the store's, not this model's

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

    /** [then] runs only when the item was really forgotten. */
    override fun forget(id: String, then: () -> Unit) {
        scope.launch {
            if (c.changeAndSay(R.string.msg_forgotten, R.string.msg_forget_failed) { forgetter.forgetItem(id) } is Outcome.Ok) {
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

    /** The circle: done, with Undo for a few seconds, as the circle of a task row was (D202). */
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

    override fun addToCalendar(title: String, startMs: Long?) = c.emit(UiEvent.CalendarInsert(title, startMs))

    override fun openLink(url: String) = c.emit(UiEvent.OpenUrl(url))
    override fun openOrigin(o: Origin) = c.emit(UiEvent.OpenOrigin(o))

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
