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
 * mode, where the provider says it ran, and how it ended. Never the text. Kept like every other row (90 days, 20 000 rows); forgetting
 * an item leaves its id here, as a forget leaves the counts of the rows before it: the id is a random name that says nothing of the
 * text once the item is gone.
 */
object AiAudit {
    const val MAX_DETAIL = 400

    data class Entry(val task: String, val chars: Int, val where: String?, val result: String, val ids: List<String>)

    fun detail(task: AiTask, chars: Int, where: AiWhere?, result: String, ids: List<String>): String =
        "task=${task.wire} chars=$chars where=${where?.wire ?: "-"} result=$result ids=${ids.joinToString(",")}"

    /** [sent]: what was handed to the provider (empty when nothing left Engram); [result] is "ok" or an [AiErrorKind] wire name. */
    fun record(audit: Audit, provider: String, task: AiTask, privacy: AiPrivacy, sent: AiPacker.Packed?, where: AiWhere?, result: String) {
        val ids = sent?.ids.orEmpty()
        audit.log(
            actor = provider, action = AuditAction.AI_GENERATE, dataClass = privacy.wire,
            detail = detail(task, sent?.chars ?: 0, where, result, ids), n = ids.size, allowed = ids.isNotEmpty(), maxDetail = MAX_DETAIL,
        )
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
