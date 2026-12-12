package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.store.Audit
import io.github.namanwtf.engram.core.store.AuditAction

/** One request, ready to send: the message and exactly what goes in it. */
data class AiPlan(
    val task: AiTask,
    val privacy: AiPrivacy,
    val requestId: Int,
    val request: String,
    val packed: AiPacker.Packed,
    /** Items offered that were not sent: sensitive, personal with that switch off, empty, or over the budget. */
    val skipped: Int,
)

/**
 * From items to a request and from an answer to what the screen shows, with every rule in one place: the setting must be on, only
 * items [AiEligibility] allows are sent, at most [AiPacker.MAX_ITEMS] within [AiPacker.BUDGET_BYTES], and the answer is checked by
 * [AiProtocol.parseGenerate]. The Android side only carries the strings over the binder.
 */
object AiFlow {
    const val INIT_ID = 1
    const val CALL_ID = 2

    fun plan(task: AiTask, items: List<Item>, settings: AiSettings, question: String? = null, deadlineMs: Long = AiProtocol.DEADLINE_MS): AiOutcome<AiPlan> {
        val privacy = settings.mode.privacy ?: return AiOutcome.Err(AiErrorKind.OFF)
        val allowed = items.filter { AiEligibility.mayUse(it, settings) }.map(AiEligibility::dataOf)
        val packed = AiPacker.pack(allowed)
        if (packed.items.isEmpty()) return AiOutcome.Err(AiErrorKind.NOTHING_TO_SEND)
        val request = AiProtocol.generateRequest(CALL_ID, task, question, packed.items, privacy, deadlineMs) ?: return AiOutcome.Err(AiErrorKind.TOO_LARGE)
        return AiOutcome.Ok(AiPlan(task, privacy, CALL_ID, request, packed, items.size - packed.items.size))
    }

    fun finish(plan: AiPlan, response: String): AiOutcome<AiAnswer> =
        AiProtocol.parseGenerate(response, plan.requestId, plan.packed.ids, plan.privacy, plan.task.maxOutputChars)
}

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

    /** The row written before [packed] is handed to [provider]: it names what is about to go. Returns the row id for [finish]. */
    fun begin(audit: Audit, provider: String, task: AiTask, privacy: AiPrivacy, packed: AiPacker.Packed): Long =
        record(audit, provider, task, privacy, packed, null, PENDING)

    /**
     * The result of the request logged as [rowId]. When the data was not handed over after all, the row is cleared of ids and characters.
     * The ids are read back from the row, so an item forgotten in the meantime does not come back.
     */
    fun finish(audit: Audit, rowId: Long, handedOver: Boolean, where: AiWhere?, result: String) {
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
