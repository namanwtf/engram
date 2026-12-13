package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.store.Audit
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.MemoryStore
import java.util.concurrent.CopyOnWriteArraySet

/** One request, ready to send: the message and exactly what goes in it. */
data class AiPlan(
    val task: AiTask,
    val privacy: AiPrivacy,
    val requestId: Int,
    val request: String,
    val packed: AiPacker.Packed,
    /** Items offered that were not sent: sensitive, personal with that switch off, empty, or over the budget. */
    val skipped: Int,
    /** The settings the plan was made under: [AiAudit.begin] applies the same rule again to the items as they are then. */
    val settings: AiSettings,
)

/**
 * From items to a request and from an answer to what the screen shows, with every rule in one place: the setting must be on, only
 * items [AiEligibility] allows are sent, at most [AiPacker.MAX_ITEMS] within [AiPacker.BUDGET_BYTES], and the answer is checked by
 * [AiProtocol.parseGenerate]. The Android side only carries the strings over the binder.
 */
object AiFlow {
    const val INIT_ID = 1
    const val CALL_ID = 2

    /**
     * The privacy of the request follows what is in it (D174): `allow_cloud` only when the person chose the cloud mode and every item
     * packed may go to a cloud model ([AiEligibility.mayGoToCloud]: explicit work, after the company confirmation). With any other
     * item in it, personal by the owner's rule, the whole request is `on_device_only`, so a provider without an on-device model refuses
     * it rather than sending it to the cloud. A typed question is the person's own words, so it is personal too: a request with a
     * question goes to the cloud only when the person marked that question as work ([questionIsWork], off unless they turn it on for
     * that one question). A card's task has no question.
     */
    fun plan(
        task: AiTask, items: List<Item>, settings: AiSettings, question: String? = null, deadlineMs: Long = AiProtocol.DEADLINE_MS,
        questionIsWork: Boolean = false,
    ): AiOutcome<AiPlan> {
        val chosen = settings.mode.privacy ?: return AiOutcome.Err(AiErrorKind.OFF)
        val usable = items.filter { AiEligibility.mayUse(it, settings) }
        val packed = AiPacker.pack(usable.map(AiEligibility::dataOf))
        if (packed.items.isEmpty()) return AiOutcome.Err(AiErrorKind.NOTHING_TO_SEND)
        val byId = usable.associateBy { it.id }
        val allWork = packed.ids.all { id -> byId[id]?.let { AiEligibility.mayGoToCloud(it, settings) } == true }
        val questionOk = question.isNullOrBlank() || questionIsWork
        val privacy = if (chosen == AiPrivacy.ALLOW_CLOUD && allWork && questionOk) AiPrivacy.ALLOW_CLOUD else AiPrivacy.ON_DEVICE_ONLY
        val request = AiProtocol.generateRequest(CALL_ID, task, question, packed.items, privacy, deadlineMs) ?: return AiOutcome.Err(AiErrorKind.TOO_LARGE)
        return AiOutcome.Ok(AiPlan(task, privacy, CALL_ID, request, packed, items.size - packed.items.size, settings))
    }

    fun finish(plan: AiPlan, response: String): AiOutcome<AiAnswer> =
        AiProtocol.parseGenerate(response, plan.requestId, plan.packed.ids, plan.privacy, plan.task.maxOutputChars)
}

/** The items of one request on its way to a provider; [forgotten] turns true when a forget takes any of them (D113). */
class AiWatch internal constructor(val ids: Set<String>) {
    @Volatile var forgotten = false
        internal set
}

/**
 * The requests that are logged but not yet handed over. A forget marks the ones that name a forgotten item inside its own transaction
 * (under the store's lock, so before the forget is committed), and the client checks the mark right before it hands the items over.
 */
object AiInFlight {
    private val watches = CopyOnWriteArraySet<AiWatch>()

    internal fun watch(ids: Collection<String>): AiWatch = AiWatch(ids.toSet()).also { watches += it }

    fun release(w: AiWatch) { watches -= w }

    /** Called by the forget, inside its transaction. */
    fun forgotten(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val gone = ids.toHashSet()
        for (w in watches) if (w.ids.any { it in gone }) w.forgotten = true
    }
}

/** A request logged as row [rowId] and watched by [watch] until [AiAudit.finish]. */
data class AiPending(val rowId: Long, val watch: AiWatch)

/**
 * The audit row of an AI request (D113): who it went to, the task, how many items and characters were sent and their ids, the privacy
 * mode, where the provider says it ran, and how it ended. Never the text. Kept like every other row (90 days, 20 000 rows).
 *
 * A request is logged before anything is sent ([begin], result "pending", with the ids about to go) and the row is then rewritten with
 * the result ([finish]); a request that ends before Atom is reached is one row ([record]). Item ids are ULIDs and carry the time the
 * item was made, so forgetting an item removes its id from every AI row in the same transaction ([scrub]); the row keeps the count.
 */
object AiAudit {
    const val MAX_DETAIL = 400
    const val PENDING = "pending"

    data class Entry(val task: String, val chars: Int, val where: String?, val result: String, val ids: List<String>)

    fun detail(task: AiTask, chars: Int, where: AiWhere?, result: String, ids: List<String>): String = detail(task.wire, chars, where?.wire, result, ids)

    private fun detail(task: String, chars: Int, where: String?, result: String, ids: List<String>): String =
        "task=$task chars=$chars where=${where ?: "-"} result=$result ids=${ids.joinToString(",")}"

    /** One row for a request that is over already: [sent] is what was handed to the provider (null when nothing left Engram). */
    fun record(audit: Audit, provider: String, task: AiTask, privacy: AiPrivacy, sent: AiPacker.Packed?, where: AiWhere?, result: String): Long {
        val ids = sent?.ids.orEmpty()
        return audit.log(
            actor = provider, action = AuditAction.AI_GENERATE, dataClass = privacy.wire,
            detail = detail(task, sent?.chars ?: 0, where, result, ids), n = ids.size, allowed = ids.isNotEmpty(), maxDetail = MAX_DETAIL,
        )
    }

    /**
     * The row written before [packed] is handed to [provider]: it names what is about to go. Under the store's lock, so no forget runs
     * in between: when an item of the plan is gone already, no row is written and the answer is [AiErrorKind.FORGOTTEN]; when an item
     * may no longer be sent under the plan's settings (it was marked sensitive, or is now personal with that switch off), likewise and
     * [AiErrorKind.CHANGED]. Nothing may be sent then. From here until [finish], a forget of one of the items marks the returned watch,
     * and the client does not hand over.
     */
    fun begin(store: MemoryStore, provider: String, plan: AiPlan): AiOutcome<AiPending> =
        synchronized(store.lock) {
            val ids = plan.packed.ids.distinct()
            val now = store.itemsByIdsLight(ids)
            if (now.size != ids.size) return AiOutcome.Err(AiErrorKind.FORGOTTEN)
            if (!now.all { AiEligibility.mayUse(it, plan.settings) }) return AiOutcome.Err(AiErrorKind.CHANGED)
            // a request that may go to the cloud is checked again against the labels as they are now (a label taken off since the plan,
            // or a person in it now labelled personal, keeps it on the phone: nothing is sent)
            if (plan.privacy == AiPrivacy.ALLOW_CLOUD) {
                val settings = plan.settings.copy(labels = store.matters.workLabels())
                if (!store.itemsByIds(ids).all { AiEligibility.mayGoToCloud(it, settings) }) return AiOutcome.Err(AiErrorKind.CHANGED)
            }
            val row = record(store.audit, provider, plan.task, plan.privacy, plan.packed, null, PENDING)
            AiOutcome.Ok(AiPending(row, AiInFlight.watch(ids)))
        }

    /**
     * The result of the request logged as [rowId]. When the data was not handed over after all, the row is cleared of ids and characters.
     * The ids are read back from the row, so an item forgotten in the meantime does not come back.
     */
    fun finish(store: MemoryStore, pending: AiPending, handedOver: Boolean, where: AiWhere?, result: String) = synchronized(store.lock) {
        AiInFlight.release(pending.watch)
        finish(store.audit, pending.rowId, handedOver, where, result)
    }

    internal fun finish(audit: Audit, rowId: Long, handedOver: Boolean, where: AiWhere?, result: String) {
        val row = audit.get(rowId) ?: return
        val e = parse(row.detail) ?: return
        val ids = if (handedOver) e.ids else emptyList()
        val n = if (handedOver) row.n else 0
        audit.update(rowId, detail(e.task, if (handedOver) e.chars else 0, where?.wire, result, ids), n, n > 0, MAX_DETAIL)
    }

    /** Removes [forgotten] ids from every AI row (called by the forget, inside its transaction). The count of items sent stays. */
    fun scrub(audit: Audit, forgotten: Collection<String>) {
        if (forgotten.isEmpty()) return
        val gone = forgotten.toHashSet()
        for (row in audit.rowsOf(AuditAction.AI_GENERATE)) {
            val e = parse(row.detail) ?: continue
            if (e.ids.none { it in gone }) continue
            audit.update(row.id, detail(e.task, e.chars, e.where, e.result, e.ids.filter { it !in gone }), row.n, row.allowed, MAX_DETAIL)
        }
    }

    fun parse(detail: String): Entry? {
        val f = detail.split(' ').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it) to p.substring(it + 1) } }.toMap()
        val task = f["task"] ?: return null
        return Entry(
            task = task, chars = f["chars"]?.toIntOrNull() ?: 0, where = f["where"]?.takeIf { it != "-" }, result = f["result"].orEmpty(),
            ids = f["ids"].orEmpty().split(',').filter { it.isNotEmpty() },
        )
    }
}
