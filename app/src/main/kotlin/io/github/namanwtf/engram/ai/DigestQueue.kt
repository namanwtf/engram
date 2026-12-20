package io.github.namanwtf.engram.ai

import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiOutcome
import io.github.namanwtf.engram.core.ai.AiPlan
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.core.ai.DigestHost
import io.github.namanwtf.engram.core.ai.DigestRun
import io.github.namanwtf.engram.core.ai.DigestSent
import io.github.namanwtf.engram.core.ai.DigestSession
import io.github.namanwtf.engram.core.ai.DigestWork
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.link.AiClient
import io.github.namanwtf.engram.ui.state.AppController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the queue is doing now, for the screens: asking Atom (with the capture being asked about), or not. */
data class DigestQueueState(val running: Boolean = false, val doing: String? = null)

/** One run of the queue: ask about at most [budget] captures; [doing] says which one is being asked about. */
fun interface DigestWorker {
    suspend fun run(budget: Int, doing: (String?) -> Unit): DigestRun
}

/**
 * Atom's digests of captures while Engram is open (D390, D391). [active] is true while Engram is unlocked, in the foreground, and
 * "Use Atom's AI" is on; the queue works only then, and the moment it turns false the run is cancelled, which lets Atom go at once.
 * Each time it turns true (Engram opened, unlocked, or the switch turned on) the queue may ask about [DigestWork.PER_OPENING]
 * captures, no more. [nudges] (the memory changed: a capture came in, a picture was read) start a run when the queue is idle, after
 * [settleMs], so a capture's analysis is over before it is read.
 *
 * A run that stopped on an error of the provider or the binding (Atom not installed, not set up for on-device AI, waiting for the
 * person's OK, an answer from the cloud) is not started again in the same opening: nothing is retried in a loop.
 *
 * No alarm, no wake lock, no service: this is a coroutine of the open screens, and it ends with them.
 */
class DigestQueue(
    private val scope: CoroutineScope,
    active: Flow<Boolean>,
    nudges: Flow<Any?>,
    private val worker: DigestWorker,
    private val settleMs: Long = SETTLE_MS,
    /** After a run that asked Atom something: the screens read the memory again. */
    private val afterRun: (DigestRun) -> Unit = {},
) {
    private val _state = MutableStateFlow(DigestQueueState())
    val state: StateFlow<DigestQueueState> = _state

    private var on = false
    private var left = DigestWork.PER_OPENING
    private var blocked = false
    private var job: Job? = null
    private var again = false

    /** Requests left in this opening (for the tests and the status line). */
    val budgetLeft: Int get() = left

    init {
        scope.launch { active.distinctUntilChanged().collect { if (it) open() else pause() } }
        scope.launch { nudges.collect { kick() } }
    }

    private fun open() {
        on = true
        left = DigestWork.PER_OPENING
        blocked = false
        kick()
    }

    /** Engram left the foreground or locked, or the switch was turned off: the run stops now and Atom is let go. */
    fun pause() {
        on = false
        job?.cancel()
        job = null
        _state.value = DigestQueueState()
    }

    /**
     * "Let Atom use a cloud model" changed (D418): a request asked the old way is let go (its try is given back), and the queue starts
     * again with what is left of this opening's requests. A run that stopped for good (Atom not set up for on-device AI, say) may go
     * again, since the new setting can change that answer.
     */
    fun restart() {
        if (!on) return
        val old = job
        job = null
        old?.cancel()
        _state.value = DigestQueueState()
        blocked = false
        // the old run has given its capture back before the new one may take it: never two runs at once
        scope.launch { old?.join(); kick() }
    }

    /** Starts a run unless one is going, the queue is paused, the opening's requests are used, or a run stopped for good. */
    fun kick() {
        if (!on || blocked || left <= 0) return
        if (job?.isActive == true) { again = true; return }
        again = false
        job = scope.launch {
            delay(settleMs)
            _state.value = DigestQueueState(running = true)
            val r = try {
                worker.run(left) { id -> _state.update { it.copy(doing = id) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DigestRun(0, AiErrorKind.FAILED) // the memory could not be read: not tried again in this opening
            } finally {
                _state.value = DigestQueueState()
            }
            left -= r.asked
            if (r.stoppedBy != null) blocked = true
            if (r.asked > 0) afterRun(r)
            job = null
            // something came in while the run went on, after it last looked: one more look
            if (again) kick()
        }
    }

    companion object {
        /** What the queue waits after a change before it asks: the capture's own analysis finishes first. */
        const val SETTLE_MS = 2_000L
    }
}

/**
 * The real worker: when a capture waits, Atom is bound once for the run ([AiClient.batch]) and [DigestWork.run] asks it, newest first.
 * Nothing is bound when no capture waits, and nothing when the switch is off.
 */
class AtomDigests(private val c: AppController, private val client: AiClient, private val settings: () -> AiSettings) : DigestWorker {
    private val host = object : DigestHost {
        override suspend fun <T> store(block: MemoryStore.() -> T): T? = c.store(block)
    }

    override suspend fun run(budget: Int, doing: (String?) -> Unit): DigestRun {
        if (!settings().on) return DigestRun(0, AiErrorKind.OFF)
        if (host.store { DigestWork.hasWork(this) } != true) return DigestRun(0)
        return when (val r = client.batch(allowCloud = settings().allowCloud) { b -> DigestWork.run(host, settings, session(b), budget, doing) }) {
            is AiOutcome.Ok -> r.value
            is AiOutcome.Err -> DigestRun(0, r.error.kind)
        }
    }

    private fun session(b: AiClient.Batch) = object : DigestSession {
        override val provider: String = b.provider
        override suspend fun generate(plan: AiPlan, waitMs: Long, beforeSend: suspend (String) -> AiErrorKind?, mayHandOver: () -> Boolean): DigestSent {
            val s = b.generate(plan, beforeSend = beforeSend, mayHandOver = mayHandOver, waitMs = waitMs)
            return DigestSent(s.outcome, s.handedOver)
        }
    }
}
