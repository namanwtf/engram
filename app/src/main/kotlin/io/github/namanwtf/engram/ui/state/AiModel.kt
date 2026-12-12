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
import io.github.namanwtf.engram.core.ai.AiPlan
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.core.ai.AiTask
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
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

    private var job: Job? = null
    private var statusJob: Job? = null

    private fun read() = AiSettings(AiMode.parse(c.prefs.aiMode), c.prefs.aiIncludePersonal)

    /** Off, on-device only, or cloud allowed. The screen asks for the cloud confirmation before it calls this with [AiMode.CLOUD]. */
    fun setMode(mode: AiMode) {
        c.prefs.aiMode = mode.wire
        _settings.value = read()
        if (mode == AiMode.OFF) { cancel(); _ask.value = null; _card.value = null }
        // the section in Settings looks Atom up again when the mode changes
        scope.launch { c.store { audit.log("user", "ai_setting", "none", mode.wire) } }
    }

    fun setIncludePersonal(on: Boolean) {
        c.prefs.aiIncludePersonal = on
        _settings.value = read()
        scope.launch { c.store { audit.log("user", "ai_setting", "none", if (on) "include_personal" else "no_personal") } }
    }

    /**
     * Looks for Atom. With the setting off only the package manager is read; with it on, Atom is bound once for `ai.info` (which models
     * are ready) and unbound. Runs when Settings shows the section and on "Check again", never on its own.
     */
    fun refreshStatus() {
        statusJob?.cancel()
        _status.value = AiStatus.Checking
        statusJob = scope.launch {
            _status.value = when (val f = client.locate()) {
                is AiOutcome.Err -> locateStatus(f.error.kind) ?: AiStatus.Problem(f.error, AiTrust.ATOM_PACKAGE)
                is AiOutcome.Ok -> if (!_settings.value.on) AiStatus.Found else {
                    val r = client.info()
                    when (val o = r.outcome) {
                        is AiOutcome.Ok -> AiStatus.Ready(o.value)
                        is AiOutcome.Err -> locateStatus(o.error.kind) ?: AiStatus.Problem(o.error, r.provider)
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
        val origin = AiOrigin.Ask(q)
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
        job?.cancel()
        into.value = AiRun.Working(origin, task)
        job = scope.launch {
            val settings = _settings.value
            val found = items() ?: run { into.value = null; return@launch } // locked or unreadable: the lock screen or nothing
            val plan = when (val p = withContext(Dispatchers.Default) { AiFlow.plan(task, found, settings, (origin as? AiOrigin.Ask)?.question) }) {
                is AiOutcome.Ok -> p.value
                is AiOutcome.Err -> {
                    val held = found.any { it.sensitivity != Sensitivity.SENSITIVE && AiEligibility.isPersonal(it) } && !settings.includePersonal
                    into.value = AiRun.Failed(origin, task, p.error, null, personalHeld = held)
                    return@launch
                }
            }
            val handedOver = java.util.concurrent.atomic.AtomicBoolean(false)
            val sent = try { client.generate(plan, onHandedOver = { handedOver.set(true) }) } catch (e: CancellationException) {
                // the person pressed Stop (or Engram locked): the binding is already released; the log still says what was asked
                withContext(NonCancellable) { audit(plan, null, CANCELLED, provider = null, handedOver = handedOver.get()) }
                throw e
            }
            val result = (sent.outcome as? AiOutcome.Err)?.error?.kind?.wire ?: "ok"
            val where = (sent.outcome as? AiOutcome.Ok)?.value?.where
            audit(plan, where, result, sent.provider, sent.handedOver)
            into.value = when (val o = sent.outcome) {
                is AiOutcome.Ok -> {
                    val byId = found.associateBy { it.id }
                    AiRun.Done(origin, task, o.value, o.value.citations.mapNotNull { byId[it] }, sent.provider)
                }
                is AiOutcome.Err -> AiRun.Failed(origin, task, o.error, sent.provider)
            }
        }
    }

    private suspend fun audit(plan: AiPlan, where: AiWhere?, result: String, provider: String?, handedOver: Boolean) {
        c.store { AiAudit.record(audit, provider ?: AiTrust.ATOM_PACKAGE, plan.task, plan.privacy, if (handedOver) plan.packed else null, where, result) }
        c.changed()
    }

    /** Stop waiting (the binding is released at once; Atom may still finish, its answer is not read). */
    fun cancel() { job?.cancel(); job = null; _ask.update { if (it is AiRun.Working) null else it }; _card.update { if (it is AiRun.Working) null else it } }

    fun clearAsk() { cancel(); _ask.value = null }

    fun clearCard() { cancel(); _card.value = null }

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
            val ok = withContext(Dispatchers.IO) {
                try {
                    c.vault.enqueue(
                        NewCapture(
                            source = CaptureSource.MANUAL, kind = ItemKind.NOTE, text = done.answer.text + "\n\n" + from,
                            title = question.take(120), createdAt = System.currentTimeMillis(), app = done.provider,
                        ),
                    )
                    true
                } catch (e: Exception) { false }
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

        fun taskFor(card: Card): AiTask? = when (card.kind) {
            CardKind.REPLY_OWED -> AiTask.DRAFT_REPLY
            CardKind.FOLLOW_UP, CardKind.TRAVEL -> AiTask.SUMMARIZE
            CardKind.OTHER -> null
        }
    }
}
