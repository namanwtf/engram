package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiAnswer
import io.github.namanwtf.engram.core.ai.AiAudit
import io.github.namanwtf.engram.core.ai.AiEligibility
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiFlow
import io.github.namanwtf.engram.core.ai.AiInfo
import io.github.namanwtf.engram.core.ai.AiMode
import io.github.namanwtf.engram.core.ai.AiOutcome
import io.github.namanwtf.engram.core.ai.AiInFlight
import io.github.namanwtf.engram.core.ai.AiPending
import io.github.namanwtf.engram.core.ai.AiPlan
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.core.ai.AiTask
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.matters.WorkLabels
import io.github.namanwtf.engram.core.store.SearchFilter
import io.github.namanwtf.engram.link.AiClient
import io.github.namanwtf.engram.link.AiTrust
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** What Settings says about Atom as an AI provider. */
sealed interface AiStatus {
    data object Checking : AiStatus
    data object NotInstalled : AiStatus
    /** Atom is there but does not offer the AI provider role yet. */
    data object NoAi : AiStatus
    /** An app with Atom's name but not Atom's key: refused. */
    data object CertMismatch : AiStatus
    /** This build has no fingerprint for Atom, so it cannot be checked: refused. */
    data object Unverified : AiStatus
    /** Atom checks out; not asked anything because the setting is off. */
    data object Found : AiStatus
    data class Ready(val info: AiInfo) : AiStatus
    /** Atom answered with an error (it needs the person's OK, it is switched off there, ...). */
    data class Problem(val error: AiError, val provider: String) : AiStatus
}

/** Where an AI result is shown: under the search field (Ask) or over a card. */
sealed interface AiOrigin {
    /** [work]: the person marked this one question as work (D174); a typed question is personal otherwise and stays on the phone. */
    data class Ask(val question: String, val work: Boolean = false) : AiOrigin
    data class FromCard(val cardId: String) : AiOrigin
}

/** One request the person made and what it came to. Nothing of it is stored unless they tap Save. */
sealed interface AiRun {
    val origin: AiOrigin
    val task: AiTask

    data class Working(override val origin: AiOrigin, override val task: AiTask) : AiRun
    data class Done(
        override val origin: AiOrigin, override val task: AiTask, val answer: AiAnswer,
        /** The items the answer cites, in the order they were sent (tapping one opens it). */
        val sources: List<Item>, val provider: String, val saved: Boolean = false,
        /** Some item that was sent is what someone else wrote: a saved copy stays personal (D115). */
        val personal: Boolean = false,
    ) : AiRun
    data class Failed(
        override val origin: AiOrigin, override val task: AiTask, val error: AiError, val provider: String?,
        /** Something matched but was not sent because it is what someone else wrote and that switch is off. */
        val personalHeld: Boolean = false,
    ) : AiRun
}

/**
 * "AI from Atom" (D110 to D116): the setting, the status in Settings, and the requests the person makes with a tap (Ask on the search
 * screen, Draft reply or Summarize on a card). Every request is audited; no answer is kept unless the person saves it as a note.
 */
class AiModel(private val c: AppController, private val scope: CoroutineScope, private val client: AiClient = AiClient(c.app)) {
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AiSettings> = _settings

    private val _status = MutableStateFlow<AiStatus>(AiStatus.Checking)
    val status: StateFlow<AiStatus> = _status

    private val _ask = MutableStateFlow<AiRun?>(null)
    /** The Ask result shown under the search field. */
    val ask: StateFlow<AiRun?> = _ask

    private val _card = MutableStateFlow<AiRun?>(null)
    /** A draft or summary for a card, shown in a dialog over Home. */
    val card: StateFlow<AiRun?> = _card

    /** One request per place it is shown: an Ask and a card request do not cancel each other. */
    private val jobs = HashMap<MutableStateFlow<AiRun?>, Job>()
    private var statusJob: Job? = null
    /** What Atom said at the last "Check again" (or when AI was switched on), shown until the next one. Never stored. */
    private var lastInfo: AiInfo? = null

    /** The labels are read from the memory with the items of each request ([run]); here they are empty. */
    private fun read() = AiSettings(AiMode.parse(c.prefs.aiMode), c.prefs.aiIncludePersonal, workInCloud = c.prefs.aiWorkInCloud)

    /** Off, on-device only, or cloud allowed. The screen asks for the cloud confirmation before it calls this with [AiMode.CLOUD]. */
    /** A change of a setting stops any request that was made under the old one (it would not be sent the same way now). */
    fun setMode(mode: AiMode) {
        val was = _settings.value.mode
        if (mode == was) return
        cancelAll()
        c.prefs.aiMode = mode.wire
        _settings.value = read()
        if (mode == AiMode.OFF) { _ask.value = null; _card.value = null; lastInfo = null }
        scope.launch { c.store { audit.log("user", SETTING, "none", "mode=${mode.wire}") } }
        // the first time AI is switched on, Atom is asked once which models it has; after that only on "Check again"
        if (was == AiMode.OFF) checkAgain() else showStatus()
    }

    fun setIncludePersonal(on: Boolean) {
        if (on == _settings.value.includePersonal) return
        cancelAll()
        c.prefs.aiIncludePersonal = on
        _settings.value = read()
        scope.launch { c.store { audit.log("user", SETTING, "none", "include_personal=$on") } }
    }

    /**
     * "My company allows work material in cloud AI" (D174). The screen asks for the confirmation before it calls this with true. Off, every
     * request asks for Atom's on-device model.
     */
    fun setWorkInCloud(on: Boolean) {
        if (on == _settings.value.workInCloud) return
        cancelAll()
        c.prefs.aiWorkInCloud = on
        _settings.value = read()
        scope.launch { c.store { audit.log("user", SETTING, "none", "work_in_cloud=$on") } }
    }

    /**
     * When the section is shown: reads the package manager only (installed, offers the role, signed with the pinned key) and shows what
     * Atom said at the last check. It never binds Atom.
     */
    fun showStatus() = lookUp(bind = false)

    /** "Check again": with AI on, Atom is bound once for `ai.info` (which models are ready) and unbound; with it off, as [showStatus]. */
    fun checkAgain() = lookUp(bind = _settings.value.on)

    private fun lookUp(bind: Boolean) {
        statusJob?.cancel()
        _status.value = AiStatus.Checking
        statusJob = scope.launch {
            _status.value = when (val f = client.locate()) {
                is AiOutcome.Err -> { lastInfo = null; locateStatus(f.error.kind) ?: AiStatus.Problem(f.error, AiTrust.ATOM_PACKAGE) }
                is AiOutcome.Ok -> if (!bind) lastInfo?.let { AiStatus.Ready(it) } ?: AiStatus.Found else {
                    val r = client.info()
                    when (val o = r.outcome) {
                        is AiOutcome.Ok -> { lastInfo = o.value; AiStatus.Ready(o.value) }
                        is AiOutcome.Err -> { lastInfo = null; locateStatus(o.error.kind) ?: AiStatus.Problem(o.error, r.provider) }
                    }
                }
            }
        }
    }

    /** The statuses that come from looking Atom up; null for an answer Atom gave. */
    private fun locateStatus(k: AiErrorKind): AiStatus? = when (k) {
        AiErrorKind.NOT_INSTALLED -> AiStatus.NotInstalled
        AiErrorKind.NO_AI -> AiStatus.NoAi
        AiErrorKind.CERT_MISMATCH -> AiStatus.CertMismatch
        AiErrorKind.UNVERIFIED -> AiStatus.Unverified
        else -> null
    }

    // ---- requests ---------------------------------------------------------------------------------------------------------

    /** Ask: Engram's own search finds the items, the best allowed ones go to Atom with the question. */
    fun ask(question: String, work: Boolean = false) {
        val q = question.trim()
        if (q.isEmpty() || !_settings.value.on) return
        // only a question marked work, with the company switch on, may go to the cloud; otherwise it is personal (D174)
        val origin = AiOrigin.Ask(q, work && _settings.value.workInCloud)
        run(origin, AiTask.ANSWER, _ask) {
            c.store { search.search(q, SEARCH_POOL, 0, SearchFilter()).map { it.item } }
        }
    }

    /** "Draft with Atom" on a reply-owed card, "Summarize with Atom" on a follow-up or trip card. */
    fun forCard(card: Card) {
        if (!_settings.value.on) return
        val task = taskFor(card) ?: return
        run(AiOrigin.FromCard(card.id), task, _card) { c.store { listOfNotNull(getItem(card.sourceRef)) } }
    }

    private fun run(origin: AiOrigin, task: AiTask, into: MutableStateFlow<AiRun?>, items: suspend () -> List<Item>?) {
        jobs.remove(into)?.cancel()
        into.value = AiRun.Working(origin, task)
        jobs[into] = scope.launch {
            val found = items() ?: run { into.value = null; return@launch } // locked or unreadable: the lock screen or nothing
            // what the person marked as work (D174), read now; the audit reads it again under the memory's lock before anything is sent
            val labels = if (_settings.value.workInCloud) c.store { matters.workLabels() } ?: run { into.value = null; return@launch } else WorkLabels.NONE
            val settings = _settings.value.copy(labels = labels)
            val plan = when (val p = withContext(Dispatchers.Default) { AiFlow.plan(task, found, settings, (origin as? AiOrigin.Ask)?.question, questionIsWork = (origin as? AiOrigin.Ask)?.work == true) }) {
                is AiOutcome.Ok -> p.value
                is AiOutcome.Err -> {
                    val held = found.any { it.sensitivity != Sensitivity.SENSITIVE && AiEligibility.isPersonal(it) } && !settings.includePersonal
                    into.value = AiRun.Failed(origin, task, p.error, null, personalHeld = held)
                    return@launch
                }
            }
            val handedOver = AtomicBoolean(false)
            // the row is written before anything is sent: no row (locked, a database error, an item forgotten meanwhile), nothing sent
            val pendingRef = AtomicReference<AiPending?>(null) // read on the binder thread too
            val beforeSend: suspend (String) -> AiErrorKind? = { provider ->
                // not cancellable half way: either the row is written and remembered here, or neither, so a request has one row
                withContext(NonCancellable) {
                    when (val r = c.attempt { AiAudit.begin(this, provider, plan) }) {
                        is Outcome.Ok -> when (val b = r.value) {
                            is AiOutcome.Ok -> { pendingRef.set(b.value); null }
                            is AiOutcome.Err -> b.error.kind
                        }
                        Outcome.Locked -> AiErrorKind.LOCKED
                        is Outcome.Failed -> AiErrorKind.NOT_LOGGED
                    }
                }
            }
            val sent = try { try {
                client.generate(
                    plan,
                    beforeSend = beforeSend,
                    mayHandOver = { pendingRef.get()?.watch?.forgotten != true },
                    onHandedOver = { handedOver.set(true) },
                )
            } catch (e: CancellationException) {
                // the person pressed Stop, changed a setting, or Engram locked: the binding is already released
                withContext(NonCancellable) { audit(plan, pendingRef.get(), null, CANCELLED, null, handedOver.get()) }
                throw e
            } } finally {
                // the forget no longer needs to tell this request anything, whether or not its result could be written
                pendingRef.get()?.let { AiInFlight.release(it.watch) }
            }
            val outcome = sent.outcome
            val pending = pendingRef.get()
            val result = (outcome as? AiOutcome.Err)?.error?.kind?.wire ?: "ok"
            val where = when (outcome) { is AiOutcome.Ok -> outcome.value.where; is AiOutcome.Err -> outcome.error.where }
            val unsent = outcome is AiOutcome.Err && outcome.error.kind in NO_ROW && pending == null
            if (!unsent) withContext(NonCancellable) { audit(plan, pending, where, result, sent.provider, sent.handedOver) }
            into.value = when (outcome) {
                is AiOutcome.Ok -> {
                    val byId = found.associateBy { it.id }
                    val personal = plan.packed.ids.mapNotNull { byId[it] }.any(AiEligibility::isPersonal)
                    AiRun.Done(origin, task, outcome.value, outcome.value.citations.mapNotNull { byId[it] }, sent.provider, personal = personal)
                }
                is AiOutcome.Err -> AiRun.Failed(origin, task, outcome.error, sent.provider)
            }
        }
    }

    /** The result into the row written before sending ([pending]), or one row when the request ended before Atom was reached. */
    private suspend fun audit(plan: AiPlan, pending: AiPending?, where: AiWhere?, result: String, provider: String?, handedOver: Boolean) {
        c.store {
            if (pending != null) AiAudit.finish(this, pending, handedOver, where, result)
            else AiAudit.record(audit, provider ?: AiTrust.ATOM_PACKAGE, plan.task, plan.privacy, null, where, result)
        }
        c.changed()
    }

    /** Stop waiting for [into] (the binding is released at once; Atom may still finish, its answer is not read). */
    private fun cancel(into: MutableStateFlow<AiRun?>) {
        jobs.remove(into)?.cancel()
        into.update { if (it is AiRun.Working) null else it }
    }

    /** Stop: the request whose Stop was tapped (Ask, or the card dialog). */
    fun cancelAsk() = cancel(_ask)

    fun cancelCard() = cancel(_card)

    private fun cancelAll() { cancel(_ask); cancel(_card) }

    fun clearAsk() { cancel(_ask); _ask.value = null }

    fun clearCard() { cancel(_card); _card.value = null }

    /** The search text changed: an answer to another question no longer belongs under it (the same words, case aside, keep it). */
    fun queryChanged(query: String) {
        val shown = (_ask.value?.origin as? AiOrigin.Ask)?.question ?: return
        if (!sameQuestion(query, shown)) clearAsk()
    }

    /**
     * Save: the answer becomes a typed note, through the same door as every capture, with Atom named as where it came from. Only this
     * tap stores anything of an answer.
     */
    fun saveAsk() {
        val done = _ask.value as? AiRun.Done ?: return
        if (done.saved) return
        val question = (done.origin as? AiOrigin.Ask)?.question.orEmpty()
        scope.launch {
            val from = c.app.getString(R.string.ai_saved_from, done.answer.model.ifBlank { c.app.getString(R.string.ai_atom) })
            val capture = AiEligibility.savedAnswer(question, done.answer.text, from, done.provider, done.personal, System.currentTimeMillis())
            val ok = withContext(Dispatchers.IO) {
                try { c.vault.enqueue(capture); true } catch (e: Exception) { false }
            }
            if (ok) _ask.update { if (it === done) done.copy(saved = true) else it }
            c.message(if (ok) R.string.msg_saved else R.string.msg_save_failed)
        }
    }

    /** Atom asked for the person's OK: open its screen for that (only an action name, started in Atom's package). */
    fun openApproval(error: AiError, provider: String?) {
        val action = error.approveAction ?: return
        c.emit(UiEvent.OpenInApp(provider ?: AiTrust.ATOM_PACKAGE, action))
    }

    companion object {
        /** How many search results are looked at; the packer sends the best eight that may be sent. */
        const val SEARCH_POOL = 24
        /** The audit result of a request the person stopped (or that a lock cut off). */
        const val CANCELLED = "cancelled"
        /** Errors of the step that writes the row: no row was written, so there is nothing to finish. */
        private val NO_ROW = setOf(AiErrorKind.LOCKED, AiErrorKind.NOT_LOGGED, AiErrorKind.FORGOTTEN, AiErrorKind.CHANGED)

        fun sameQuestion(a: String, b: String): Boolean = a.trim().lowercase() == b.trim().lowercase()

        /** The audit action of a change of the AI settings; the detail is the new value. */
        const val SETTING = "ai_setting"

        fun taskFor(card: Card): AiTask? = when (card.kind) {
            CardKind.REPLY_OWED -> AiTask.DRAFT_REPLY
            CardKind.FOLLOW_UP, CardKind.TRAVEL -> AiTask.SUMMARIZE
            CardKind.OTHER -> null
        }
    }
}
