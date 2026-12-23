package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.AtomDigest
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.Digests
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoredDigest
import io.github.namanwtf.engram.core.store.Todos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/** The open memory as the digest queue reaches it: [store] runs [block] under the store's lock, or answers null when it is locked. */
interface DigestHost {
    suspend fun <T> store(block: MemoryStore.() -> T): T?
}

/** What one `ai.generate` came to, and whether the data was handed to the provider (for the audit row). */
data class DigestSent(val outcome: AiOutcome<AiAnswer>, val handedOver: Boolean)

/**
 * One binding of the provider for many requests (the app's `AiClient.batch`, D390). [generate] works like the single request's:
 * [beforeSend] writes the audit row before anything goes, [mayHandOver] is asked right before the data goes over the binder.
 */
interface DigestSession {
    val provider: String
    /** [waitMs] is how long Engram waits for this answer; the deadline Atom is given is in [plan]'s request. */
    suspend fun generate(plan: AiPlan, waitMs: Long, beforeSend: suspend (String) -> AiErrorKind?, mayHandOver: () -> Boolean): DigestSent
}

/** What a run of the queue came to: how many captures Atom was asked about, and why it stopped early (null: no work or no budget left). */
data class DigestRun(val asked: Int, val stoppedBy: AiErrorKind? = null)

/** For Settings, AI and reading: how many captures have a current digest by Atom, and how many wait for one. */
data class DigestCounts(val done: Int, val waiting: Int)

/**
 * Atom's digests of captures, the part that does not need Android (D390 to D394): which captures wait for one (jobs of kind
 * [JOB], queued by the store's analysis), the request for one, and writing the answer. The app's queue runs [run] while Engram is open.
 *
 *  - A capture is queued when it may go to Atom ([mayQueue]: not sensitive, not a call or a stay, has words, not an AI chat note an app sent) and has no current digest.
 *    "Current" is [Digests.isCurrent]: made from the same words ([inputHash]) with this template ([AiTemplates.DIGEST_V]). A capture
 *    analysed again with the same words is not asked about again; a new model in Atom alone never makes one again.
 *  - The answer is read by [DigestParser]; an answer it refuses, or none, leaves the capture with its plain title (`PlainTitle`),
 *    no summary and none of Atom's to-dos (D418: no rule writes them any more). What Atom wrote is indexed for search.
 *  - Atom's to-dos are written with origin `atom`; its earlier to-dos that the person has not touched (open, `auto`) are replaced, and
 *    a to-do whose words any to-do of the capture already has (the rules', the person's, one ticked off or deleted) is not added.
 */
object DigestWork {
    const val JOB = "digest"
    /** At most this many requests each time Engram is opened (plan section 4.2). */
    const val PER_OPENING = 20
    /**
     * The `deadline_ms` each digest request gives Atom: the most Atom takes (D418). Atom applies it to each model call it makes, and
     * it may make a second (its retry when an answer cites no sent id), so Engram waits longer than this: [WAIT_MS].
     */
    const val DEADLINE_MS = 60_000L
    /**
     * What Engram waits for one digest answer: two of Atom's model calls of [DEADLINE_MS] each and the binder both ways. The capture
     * stays claimed ([MemoryStore.beginJob]) the whole time, so no other run asks about it meanwhile, and it is not given up on sooner.
     */
    const val WAIT_MS = 130_000L
    /** Tries of one capture before it is left with its plain title (a job marked failed). */
    const val MAX_ATTEMPTS = 3
    /** How sure an Atom to-do is said to be: below what the person's own words are, like a rule's guess. */
    private const val TODO_CONFIDENCE = 0.7

    /**
     * Errors after which the rest of the batch is not asked either: the provider or the binding is not there or not usable now (gone,
     * busy, off, not set up for on-device AI, waiting for the person's OK, answered from the cloud, signed with another key), or Engram
     * stopped waiting. The others (an answer that is not what the contract says, too large, Atom's own timeout or failure) are the one
     * capture's: it counts a try and the next one is asked.
     */
    private val STOPS_BATCH = setOf(
        AiErrorKind.DEADLINE, AiErrorKind.GONE, AiErrorKind.BIND_FAILED, AiErrorKind.BUSY, AiErrorKind.NOT_AVAILABLE,
        AiErrorKind.CLOUD_REFUSED, AiErrorKind.APPROVAL_REQUIRED, AiErrorKind.USER_DISABLED, AiErrorKind.NOT_ALLOWED,
        AiErrorKind.PRIVACY_BROKEN, AiErrorKind.CERT_MISMATCH, AiErrorKind.UNVERIFIED, AiErrorKind.NOT_INSTALLED, AiErrorKind.NO_AI,
        AiErrorKind.OFF, AiErrorKind.LOCKED, AiErrorKind.NOT_LOGGED,
    )

    fun stopsBatch(kind: AiErrorKind): Boolean = kind in STOPS_BATCH

    /** The words a digest is made from: the title, the text (a voice note's transcript is its text), then the text read from its pictures. */
    fun inputHash(item: Item): String = Digests.inputHash(listOf(item.title, item.text) + item.recognized.map { it.text })

    /**
     * May [item] wait for a digest by Atom: never a sensitive item, a call or a stay (D371, D142), nor one with no words, nor an AI chat
     * note an app sent (a session or an app's to-dos, D441): an AI wrote it, and asking Atom to sum it up again is battery for nothing.
     */
    fun mayQueue(item: Item): Boolean =
        item.sensitivity != Sensitivity.SENSITIVE && !LocalOnly.isLocalOnly(item) && AiEligibility.textOf(item).isNotBlank() &&
            !(item.source == CaptureSource.LINK && item.type == NoteType.AI_SESSION)

    /**
     * Called by the store's analysis, in its transaction: a digest made from other words or with an older template is dropped (it is
     * not shown any more), and the item waits for a new one when it may have one. An item that may not have one has no job waiting.
     */
    fun queueIn(store: MemoryStore, item: Item) {
        val db = store.db
        val hash = inputHash(item)
        db.execute("DELETE FROM digests WHERE item_id = ? AND (input_hash != ? OR template_v != ?)", listOf(item.id, hash, AiTemplates.DIGEST_V))
        if (!mayQueue(item)) {
            // marked sensitive (by the rules or by hand), a call or a stay, or no words left: Atom's digest and the to-dos it wrote that
            // the person has not touched go with it, so nothing Atom made from it is shown; their own rows stay
            db.execute("DELETE FROM digests WHERE item_id = ?", listOf(item.id))
            db.execute(
                "DELETE FROM commitments WHERE item_id = ? AND origin = ? AND user_state = ? AND state = 'open'",
                listOf(item.id, CommitmentOrigin.ATOM.wire, UserState.AUTO.wire),
            )
            db.execute("UPDATE jobs SET state = 'done' WHERE item_id = ? AND kind = ? AND state = 'pending'", listOf(item.id, JOB))
            return
        }
        if (db.count("SELECT COUNT(*) FROM digests WHERE item_id = ?", listOf(item.id)) > 0) return // current: nothing to ask again
        if (db.execute("UPDATE jobs SET state = 'pending', attempts = 0, last_error = NULL WHERE item_id = ? AND kind = ?", listOf(item.id, JOB)) == 0) {
            db.execute("INSERT INTO jobs(id, item_id, kind, created_at) VALUES(?,?,?,?)", listOf(Ids.new(store.now()), item.id, JOB, store.now()))
        }
    }

    /** True when some capture waits for a digest (cheap: the queue asks before it binds anything). */
    fun hasWork(store: MemoryStore): Boolean = store.hasPendingJobs(JOB)

    /**
     * The newest capture waiting for a digest, with the hash of its words. Jobs that need no request any more are closed on the way:
     * the item is gone, may no longer be sent, or has a current digest already.
     */
    fun next(store: MemoryStore): Pair<Item, String>? = synchronized(store.lock) { nextLocked(store) }

    private fun nextLocked(store: MemoryStore): Pair<Item, String>? {
        while (true) {
            val id = store.db.queryOne(
                "SELECT j.item_id FROM jobs j LEFT JOIN items i ON i.id = j.item_id WHERE j.kind = ? AND j.state = 'pending' " +
                    "ORDER BY i.created_at IS NULL DESC, i.created_at DESC, j.created_at DESC LIMIT 1",
                listOf(JOB),
            ) { it.getString(0) } ?: return null
            val item = store.getItem(id)
            if (item == null || !mayQueue(item)) { store.closeJob(id, JOB); continue }
            val hash = inputHash(item)
            if (store.digests.isCurrent(id, hash, AiTemplates.DIGEST_V)) { store.closeJob(id, JOB); continue }
            return item to hash
        }
    }

    /** The request for one capture, under [settings]; an error when it may not be sent. */
    fun plan(item: Item, settings: AiSettings): AiOutcome<AiPlan> = AiFlow.plan(AiTask.DIGEST, listOf(item), settings, deadlineMs = DEADLINE_MS)

    /** What [apply] did. */
    enum class Applied { WRITTEN, GONE, CHANGED }

    /**
     * Keeps [digest] as Atom's digest of [itemId] and its to-dos, and closes the item's job, in one transaction. Nothing is written when
     * the item is gone ([Applied.GONE]) or its words changed while Atom worked, or it may no longer be sent ([Applied.CHANGED]: the
     * analysis of the new words queued it again, so the job stays).
     */
    fun apply(store: MemoryStore, itemId: String, hash: String, digest: ParsedDigest, model: String, where: AiWhere = AiWhere.ON_DEVICE): Applied = synchronized(store.lock) {
        val db = store.db
        db.transaction {
            val item = store.getItem(itemId) ?: run { store.closeJob(itemId, JOB); return@transaction Applied.GONE }
            if (!mayQueue(item) || inputHash(item) != hash) return@transaction Applied.CHANGED
            val engine = if (where == AiWhere.ON_DEVICE) Digests.ENGINE_ATOM else Digests.ENGINE_ATOM_CLOUD
            val stored = store.digests.put(StoredDigest(itemId, digest.title, digest.summary, engine, model, hash, AiTemplates.DIGEST_V, store.now()))
            if (!stored) { store.closeJob(itemId, JOB); return@transaction Applied.GONE }
            // Atom's own earlier to-dos that nobody touched give way to the new ones; anything the person judged, wrote or edited stays
            db.execute(
                "DELETE FROM commitments WHERE item_id = ? AND origin = ? AND user_state = ? AND state = 'open'",
                listOf(itemId, CommitmentOrigin.ATOM.wire, UserState.AUTO.wire),
            )
            for (t in digest.todos) {
                val what = Todos.clean(t) ?: continue
                if (db.count("SELECT COUNT(*) FROM commitments WHERE item_id = ? AND lower(what) = lower(?)", listOf(itemId, what)) > 0) continue
                db.execute(
                    "INSERT INTO commitments(id, item_id, extraction_id, direction, entity_id, what, due_at, confidence, created_at, user_state, origin) " +
                        "VALUES(?, ?, NULL, 'mine', NULL, ?, NULL, ?, ?, ?, ?)",
                    listOf(Ids.new(store.now()), itemId, what, TODO_CONFIDENCE, store.now(), UserState.AUTO.wire, CommitmentOrigin.ATOM.wire),
                )
            }
            store.closeJob(itemId, JOB)
            // a search finds what Atom wrote (D418): its title, summary and to-dos go into the item's full-text row
            store.indexDigest(itemId)
            Applied.WRITTEN
        }
    }

    /** The counts for the status line: digests made with this template, and captures still waiting. */
    fun counts(store: MemoryStore): DigestCounts = synchronized(store.lock) {
        DigestCounts(
            done = store.db.count("SELECT COUNT(*) FROM digests WHERE template_v = ?", listOf(AiTemplates.DIGEST_V)).toInt(),
            waiting = store.db.count("SELECT COUNT(*) FROM jobs WHERE kind = ? AND state = 'pending'", listOf(JOB)).toInt(),
        )
    }

    /** The digest shown for [item]: its stored one when it was made with this template (the analysis drops one made from other words). */
    internal fun shown(store: MemoryStore, itemId: String): AtomDigest? = store.db.queryOne(
        "SELECT title, summary, model, engine FROM digests WHERE item_id = ? AND template_v = ?", listOf(itemId, AiTemplates.DIGEST_V),
    ) { AtomDigest(it.getString(0), it.getString(1), it.getString(2), onDevice = it.getString(3) == Digests.ENGINE_ATOM) }

    /**
     * Asks [session] for the digests of up to [budget] waiting captures, newest first, one at a time. Stops early when the setting is
     * turned off, the memory locks, the coroutine is cancelled (Engram left the foreground or locked: the batch is let go at once), or a
     * request ends with an error that would end the next one too ([stopsBatch]). Each request is audited like a tap's: a row before
     * anything is sent, its result after. [doing] says which capture is being asked about (null when none).
     */
    suspend fun run(host: DigestHost, settings: () -> AiSettings, session: DigestSession, budget: Int, doing: (String?) -> Unit = {}): DigestRun {
        var asked = 0
        try {
            while (asked < budget) {
                currentCoroutineContext().ensureActive()
                val s = settings()
                if (!s.on) return DigestRun(asked, AiErrorKind.OFF)
                val next = host.store { Optional(next(this)) } ?: return DigestRun(asked, AiErrorKind.LOCKED)
                val (item, hash) = next.value ?: break
                val plan = when (val p = plan(item, s)) {
                    is AiOutcome.Ok -> p.value
                    is AiOutcome.Err -> { host.store { closeJob(item.id, JOB) } ?: return DigestRun(asked, AiErrorKind.LOCKED); continue }
                }
                val tries = host.store { beginJob(item.id, JOB, MAX_ATTEMPTS) ?: 0 } ?: return DigestRun(asked, AiErrorKind.LOCKED)
                if (tries == 0) continue // gone, or given up after its tries: the plain title stays (D418)
                asked++
                doing(item.id)
                val stop = ask(host, session, item.id, hash, plan)
                doing(null)
                if (stop != null) return DigestRun(asked, stop)
            }
        } finally {
            doing(null)
        }
        return DigestRun(asked)
    }

    /** One request and its result; the error that ends the batch, or null. */
    private suspend fun ask(host: DigestHost, session: DigestSession, itemId: String, hash: String, plan: AiPlan): AiErrorKind? {
        val pending = AtomicReference<AiPending?>(null) // read on the binder thread too
        val beforeSend: suspend (String) -> AiErrorKind? = { provider ->
            // either the row is written and remembered here, or neither: one row per request
            withContext(NonCancellable) {
                when (val r = host.store { AiAudit.begin(this, provider, plan) }) {
                    null -> AiErrorKind.LOCKED
                    is AiOutcome.Ok -> { pending.set(r.value); null }
                    is AiOutcome.Err -> r.error.kind
                }
            }
        }
        val sent = try {
            session.generate(plan, WAIT_MS, beforeSend) { pending.get()?.watch?.forgotten != true }
        } catch (e: CancellationException) {
            // Engram left the foreground, locked, or the switch was turned off: the try is not the capture's fault
            withContext(NonCancellable) {
                host.store {
                    pending.get()?.let { AiAudit.finish(this, it, false, null, CANCELLED) }
                    refundJobAttempt(itemId, JOB)
                }
            }
            throw e
        } finally {
            pending.get()?.let { AiInFlight.release(it.watch) }
        }
        val p = pending.get()
        return when (val o = sent.outcome) {
            is AiOutcome.Ok -> {
                val parsed = DigestParser.parse(o.value.text)
                val result = if (parsed == null) AiErrorKind.BAD_RESPONSE.wire else "ok"
                val written = host.store {
                    p?.let { AiAudit.finish(this, it, sent.handedOver, o.value.where, result) }
                    if (parsed == null) { jobError(itemId, JOB, "unreadable digest", MAX_ATTEMPTS); null } else apply(this, itemId, hash, parsed, o.value.model, o.value.where)
                }
                if (written == null && parsed != null) AiErrorKind.LOCKED else null
            }
            is AiOutcome.Err -> {
                val kind = o.error.kind
                host.store {
                    if (p != null) AiAudit.finish(this, p, sent.handedOver, o.error.where, kind.wire)
                    else if (kind !in NO_ROW) AiAudit.record(audit, session.provider, plan.task, plan.privacy, null, o.error.where, kind.wire)
                    // not the capture's fault: the try is given back; otherwise it counts, and after its tries the plain title stays
                    if (stopsBatch(kind) || kind in NO_ROW) refundJobAttempt(itemId, JOB) else jobError(itemId, JOB, kind.wire, MAX_ATTEMPTS)
                } ?: return AiErrorKind.LOCKED
                kind.takeIf { stopsBatch(it) }
            }
        }
    }

    /** A value that may be null, from [DigestHost.store] (whose own null means locked). */
    private class Optional<T>(val value: T?)

    /** The audit result of a request cut off by Engram leaving the foreground, locking, or the switch. */
    const val CANCELLED = "cancelled"
    /** Errors of the step that writes the row: no row was written, so there is nothing to finish. */
    private val NO_ROW = setOf(AiErrorKind.LOCKED, AiErrorKind.NOT_LOGGED, AiErrorKind.FORGOTTEN, AiErrorKind.CHANGED)
}
