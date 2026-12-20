package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.AnalysedText
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity

/**
 * What Engram asks an AI provider (spec/cosmos-link-v1-ai.md) to do. The wire names are the contract's; the task is only a hint for
 * the provider, the instructions ([AiTemplates]) say the rest. [audit] names the task in the audit log; [keepChars] is how much of an
 * answer is read before the rest is cut off (the asked-for [maxOutputChars], except where a longer answer must be seen to be refused).
 */
enum class AiTask(val wire: String, val maxOutputChars: Int, val audit: String = wire, val keepChars: Int = maxOutputChars) {
    ANSWER("answer", 1_200),
    SUMMARIZE("summarize", 800),
    DRAFT_REPLY("draft_reply", 600),
    EXTRACT("extract", 800),
    /**
     * The digest of one capture (D390): "Title:", "Summary:" and "To-do:" lines, asked for on the contract's `summarize`. An answer
     * longer than [DigestParser.MAX_CHARS] is refused whole ([keepChars] lets the parser see that it was), never cut and kept.
     */
    DIGEST("summarize", 900, audit = "digest", keepChars = 4_000),
}

/**
 * What a request lets the provider use (D418, after D370). `on_device_only` unless the person turned on "Let Atom use a cloud model":
 * then `allow_cloud`, and Atom may use the model picked there, a cloud model included. Sensitive items, calls and stays are
 * never sent either way ([AiEligibility]).
 */
enum class AiPrivacy(val wire: String) {
    ON_DEVICE_ONLY("on_device_only"),
    ALLOW_CLOUD("allow_cloud");

    companion object { fun parse(s: String?): AiPrivacy? = entries.firstOrNull { it.wire == s } }
}

/** Where the provider says the model ran. */
enum class AiWhere(val wire: String) {
    ON_DEVICE("on_device"),
    CLOUD("cloud");

    companion object { fun parse(s: String?): AiWhere? = entries.firstOrNull { it.wire == s } }
}

/**
 * Settings > AI and reading. [on]: "Use Atom's AI" (D370), on unless the person switched it off. [allowCloud]: "Let Atom use a cloud
 * model" (D418), off until the person turns it on; off, every request is `on_device_only`, on, `allow_cloud`. It changes where
 * Atom may run the model, never what may be sent: sensitive items, calls and stays never go.
 */
data class AiSettings(val on: Boolean = false, val allowCloud: Boolean = false) {
    val privacy: AiPrivacy get() = if (allowCloud) AiPrivacy.ALLOW_CLOUD else AiPrivacy.ON_DEVICE_ONLY
}

/** One entry of the request's `data` block: untrusted captured text, which the provider must treat as quoted material. */
data class AiDataItem(val id: String, val kind: String, val text: String, val time: Long? = null, val truncated: Boolean = false)

/**
 * Which items may go to the AI provider. The one rule for every feature (Ask, Draft reply, Summarize), D371:
 *  - nothing while "Use Atom's AI" is off;
 *  - never an item of the `sensitive` class (one-time codes, bank and card details, health; also a picture whose read text is sensitive);
 *  - never a call or a stay ([LocalOnly], D142);
 *  - everything else, what other people wrote and work included: to Atom's on-device model, or, once the person allowed it (D418),
 *    to the model they picked in Atom, cloud included. Where it runs is the switch's choice; what may go is this rule's alone.
 */
object AiEligibility {
    /**
     * The conversation key of a saved answer that was made from what other people wrote: it keeps the saved note from becoming a person
     * or a card. (A sender would make a person of it, and a direction would make cards of it.)
     */
    const val PERSONAL_ANSWER = "engram.ai.answer.personal"
    const val MAX_TITLE_CHARS = 120

    fun isPersonal(item: Item): Boolean =
        item.source == CaptureSource.NOTIFICATION || item.kind == ItemKind.MESSAGE || item.direction == Direction.INCOMING ||
            !item.sender.isNullOrBlank() || item.thread == PERSONAL_ANSWER

    /**
     * Save on an Ask answer: a typed note through the normal capture path, titled with the question (cut on a whole character) and
     * ending with [from] ("from Atom"). [personal]: some item that was sent was personal ([isPersonal]); the note then is too.
     */
    fun savedAnswer(question: String, answer: String, from: String, provider: String, personal: Boolean, now: Long): NewCapture =
        NewCapture(
            source = CaptureSource.MANUAL, kind = ItemKind.NOTE, text = answer + "\n\n" + from,
            title = AiProtocol.cut(question.trim(), MAX_TITLE_CHARS), createdAt = now, app = provider,
            thread = if (personal) PERSONAL_ANSWER else null,
        )

    fun mayUse(item: Item, settings: AiSettings): Boolean =
        settings.on && item.sensitivity != Sensitivity.SENSITIVE && !LocalOnly.isLocalOnly(item)

    // calls and stays never go to an AI, whatever the settings (D142): not in mayUse, not in Open in Atom, not in a pack

    /** "Open in Atom" is the person's own share of one item; the AI setting does not apply, but a sensitive item is never offered. */
    fun mayOpenInAtom(item: Item): Boolean = item.sensitivity != Sensitivity.SENSITIVE && !LocalOnly.isLocalOnly(item) && textOf(item).isNotBlank()

    /** The words of an item that are sent: title, text, then text read from its pictures. */
    fun textOf(item: Item): String = AnalysedText.of(item).trim()

    fun dataOf(item: Item): AiDataItem = AiDataItem(item.id, item.kind.wire, textOf(item), item.createdAt)
}
