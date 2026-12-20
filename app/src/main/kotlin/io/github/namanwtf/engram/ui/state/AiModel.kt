package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiAnswer
import io.github.namanwtf.engram.core.ai.AiAudit
import io.github.namanwtf.engram.core.ai.AiEligibility
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiFlow
import io.github.namanwtf.engram.core.ai.AiInfo
import io.github.namanwtf.engram.core.ai.AiOutcome
import io.github.namanwtf.engram.core.ai.AiInFlight
import io.github.namanwtf.engram.core.ai.AiPending
import io.github.namanwtf.engram.core.ai.AiPlan
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.core.ai.AiTask
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.ai.DigestCounts
import io.github.namanwtf.engram.core.ai.DigestWork
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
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

/** What Settings, AI and reading says about Atom as an AI provider (D373). */
sealed interface AiStatus {
    data object Checking : AiStatus
    data object NotInstalled : AiStatus
    /** Atom is there but does not offer the AI provider role yet. */
    data object NoAi : AiStatus
    /** An app with Atom's name but not Atom's key: refused. */
    data object CertMismatch : AiStatus
    /** This build has no fingerprint for Atom, so it cannot be checked: refused. */
    data object Unverified : AiStatus
    /** Atom checks out; not asked anything (the switch is off, or it was not asked yet). */
    data object Found : AiStatus
    data class Ready(val info: AiInfo) : AiStatus
    /** Atom answered with an error (it needs the person's OK, it is switched off there, ...). */
    data class Problem(val error: AiError, val provider: String) : AiStatus
}

/** Where an AI result is shown: under the search field (Ask) or over a card. */
sealed interface AiOrigin {
    data class Ask(val question: String) : AiOrigin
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
    data class Failed(override val origin: AiOrigin, override val task: AiTask, val error: AiError, val provider: String?) : AiRun
}

/**
 * "Use Atom's AI" (D370 to D373, after D110 to D116): the switch, the status on Settings, AI and reading, and the requests the person
 * makes with a tap (Ask on the search screen, Draft reply or Summarize on a card). Every request asks for Atom's on-device model only,
 * unless the person turned on "Let Atom use a cloud model" (D418), and is audited; no answer is kept unless the person saves it as a note.
 */
class AiModel(private val c: AppController, private val scope: CoroutineScope, private val client: AiClient = AiClient(c.app)) {
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AiSettings> = _settings

    private val _status = MutableStateFlow<AiStatus>(AiStatus.Checking)
    val status: StateFlow<AiStatus> = _status

    private val _present = MutableStateFlow(false)
    /**
     * Atom is installed, signed with its pinned key and offers the AI role (the package manager only, never a bind). Ask and the card
     * buttons are offered only then and with the switch on (D373), so a phone without Atom shows no AI at all.
     */
    val present: StateFlow<Boolean> = _present

    private val _summaries = MutableStateFlow<DigestCounts?>(null)
    /**
     * For Settings, AI and reading (D394): how many captures Atom summarised (on this phone, or in the cloud once allowed, D418), and
     * how many wait. Null until read.
     */
    val summaries: StateFlow<DigestCounts?> = _summaries

    /** Told at once when "Use Atom's AI" changes, before anything else: the digest queue stops the moment it is turned off. */
    var useChanged: (Boolean) -> Unit = {}

    /** Told when "Let Atom use a cloud model" changes: the digest queue lets go of a request asked the old way and starts again. */
    var cloudChanged: () -> Unit = {}

    private val _ask = MutableStateFlow<AiRun?>(null)
    /** The Ask result shown under the search field. */
    val ask: StateFlow<AiRun?> = _ask

    private val _card = MutableStateFlow<AiRun?>(null)
    /** A draft or summary for a card, shown in a dialog over Home. */
    val card: StateFlow<AiRun?> = _card

    /** One request per place it is shown: an Ask and a card request do not cancel each other. */
    private val jobs = HashMap<MutableStateFlow<AiRun?>, Job>()
    private var statusJob: Job? = null
    /** What Atom said at the last check, shown until the next one. Never stored. */
    private var lastInfo: AiInfo? = null
    /** Atom was asked for `ai.info` once in this process (D373): opening the page again only reads the package manager. */
    private val askedOnce = AtomicBoolean(false)

    private fun read() = AiSettings(on = c.prefs.aiUseAtom, allowCloud = c.prefs.aiAllowCloud)

    /**
     * "Let Atom use a cloud model" (D418). Like [setUse], a change stops any request made under the old setting: one asked with
     * `allow_cloud` is not waited for once the person said on-device only. [cloudChanged] then lets the digest queue start again.
     */
    fun setAllowCloud(allow: Boolean) {
        if (allow == _settings.value.allowCloud) return
        cancelAll()
        c.prefs.aiAllowCloud = allow
        _settings.value = read()
        cloudChanged()
        scope.launch { c.store { audit.log("user", SETTING, "none", if (allow) CLOUD_ON else CLOUD_OFF) } }
        if (_settings.value.on) checkAgain() else showStatus()
    }

    /** "Use Atom's AI". A change stops any request made under the old setting (it would not be sent the same way now). */
    fun setUse(on: Boolean) {
        if (on == _settings.value.on) return
        useChanged(on)
        cancelAll()
        c.prefs.aiUseAtom = on
        _settings.value = read()
        if (!on) { _ask.value = null; _card.value = null; lastInfo = null }
        scope.launch { c.store { audit.log("user", SETTING, "none", if (on) USE_ON else USE_OFF) } }
        if (on) checkAgain() else showStatus()
    }

    /**
     * The page AI and reading is shown (D373): with the switch on, Atom is asked once in this process which models it has (bound for
     * `ai.info` only, and let go); after that, and with the switch off, only the package manager is read and the last answer shown.
     */
    fun pageShown() {
        refreshSummaries()
        if (_settings.value.on && !askedOnce.get()) checkAgain() else showStatus()
    }

    /** Reads the counts of the summaries line again (the page is shown, or the queue wrote some). */
    fun refreshSummaries() { scope.launch { c.store { DigestWork.counts(this) }?.let { _summaries.value = it } } }

    /** Home is shown: whether Atom is there, from the package manager only. */
    fun checkPresent() { scope.launch { _present.value = client.locate() is AiOutcome.Ok } }

    /** Reads the package manager only (installed, offers the role, signed with the pinned key) and shows the last answer. Never binds. */
    fun showStatus() = lookUp(bind = false)

    /** "Check again": with the switch on, Atom is bound once for `ai.info` and let go; with it off, as [showStatus]. */
    fun checkAgain() = lookUp(bind = _settings.value.on)

    private fun lookUp(bind: Boolean) {
        statusJob?.cancel()
        _status.value = AiStatus.Checking
        if (bind) askedOnce.set(true)
        statusJob = scope.launch {
            val f = client.locate()
            _present.value = f is AiOutcome.Ok
            _status.value = when (f) {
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
    fun ask(question: String) {
        val q = question.trim()
        if (q.isEmpty() || !_settings.value.on) return
        run(AiOrigin.Ask(q), AiTask.ANSWER, _ask) {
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
            val settings = _settings.value
            val plan = when (val p = withContext(Dispatchers.Default) { AiFlow.plan(task, found, settings, (origin as? AiOrigin.Ask)?.question) }) {
                is AiOutcome.Ok -> p.value
                is AiOutcome.Err -> { into.value = AiRun.Failed(origin, task, p.error, null); return@launch }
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

        /**
         * The audit action of a change of the AI settings; the detail is the new value ([USE_ON], [USE_OFF], [CLOUD_ON], [CLOUD_OFF];
         * older rows: `mode=...`).
         */
        const val SETTING = "ai_setting"
        const val USE_ON = "use_atom=on"
        const val USE_OFF = "use_atom=off"
        const val CLOUD_ON = "allow_cloud=on"
        const val CLOUD_OFF = "allow_cloud=off"

        fun taskFor(card: Card): AiTask? = when (card.kind) {
            CardKind.REPLY_OWED -> AiTask.DRAFT_REPLY
            CardKind.FOLLOW_UP, CardKind.TRAVEL -> AiTask.SUMMARIZE
            CardKind.OTHER -> null
        }
    }
}
