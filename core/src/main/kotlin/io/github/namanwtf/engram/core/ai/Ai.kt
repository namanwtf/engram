package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.matters.WorkLabels
import io.github.namanwtf.engram.core.model.AnalysedText
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity

/**
 * What Engram asks an AI provider (spec/cosmos-link-v1-ai.md) to do. The wire names are the contract's; the task is only a hint for
 * the provider, the instructions ([AiTemplates]) say the rest.
 */
enum class AiTask(val wire: String, val maxOutputChars: Int) {
    ANSWER("answer", 1_200),
    SUMMARIZE("summarize", 800),
    DRAFT_REPLY("draft_reply", 600),
    EXTRACT("extract", 800),
}

/** May the provider use a cloud model for this request? */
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

/** The person's choice in Settings > Privacy, "AI from Atom". Off until they pick one of the others (D110). */
enum class AiMode(val wire: String, val privacy: AiPrivacy?) {
    OFF("off", null),
    /** "Only Atom's on-device models". */
    ON_DEVICE("on_device", AiPrivacy.ON_DEVICE_ONLY),
    /** "Also Atom's cloud model", after a confirmation that says the text leaves the phone. */
    CLOUD("cloud", AiPrivacy.ALLOW_CLOUD);

    companion object { fun parse(s: String?): AiMode = entries.firstOrNull { it.wire == s } ?: OFF }
}

/**
 * [includePersonal]: "Include personal items (notifications, messages)", off by default. [workInCloud]: "My company allows work material
 * in cloud AI", off by default (D174); until it is on, work counts as personal. [labels]: the person's work and personal labels of apps
 * and people (Settings > What matters to me), read from the memory when a request is planned.
 */
data class AiSettings(
    val mode: AiMode = AiMode.OFF,
    val includePersonal: Boolean = false,
    val workInCloud: Boolean = false,
    val labels: WorkLabels = WorkLabels.NONE,
) {
    val on: Boolean get() = mode != AiMode.OFF
}

/** One entry of the request's `data` block: untrusted captured text, which the provider must treat as quoted material. */
data class AiDataItem(val id: String, val kind: String, val text: String, val time: Long? = null, val truncated: Boolean = false)

/**
 * Which items may go to the AI provider. The one rule for every feature (Ask, Draft reply, Summarize):
 *  - nothing while the setting is off;
 *  - never an item of the `sensitive` class (one-time codes, bank and card details, health; also a picture whose read text is sensitive);
 *  - what other people wrote (a notification, a message, anything received from someone) only when "Include personal items" is on;
 *  - to a cloud model only explicit work, and only after the person confirmed their company allows it ([mayGoToCloud], D174).
 *
 * Engram files almost every capture under the `personal` class by default (only web pages start as `general`), so that class alone
 * cannot say what is the person's own note and what is someone else's message; the switch is about the second (D114).
 */
object AiEligibility {
    /**
     * The conversation key of a saved answer that was made from personal items: it keeps the answer personal, so it is not sent again
     * once "Include personal items" is off. (A sender would make a person of it, and a direction would make cards of it.)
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
        settings.on && item.sensitivity != Sensitivity.SENSITIVE && (settings.includePersonal || !isPersonal(item)) && !LocalOnly.isLocalOnly(item)

    // calls and stays never go to an AI, whatever the settings (D142): not in mayUse, not in Open in Atom, not in a pack

    /**
     * The owner's rule (D174), whatever the other switches say: an item may go to a cloud model only when it is explicitly work
     * ([io.github.namanwtf.engram.core.matters.WorkLabels.isWork]: posted by an app labelled Work with no Personal person in it, or
     * marked work by the owner) and the person has confirmed that their company allows work material in cloud AI. Everything else,
     * including a saved AI answer, is personal: it is sent `on_device_only`, or not at all.
     */
    fun mayGoToCloud(item: Item, settings: AiSettings): Boolean =
        settings.mode == AiMode.CLOUD && settings.workInCloud && mayUse(item, settings) && settings.labels.isWork(item)

    /** "Open in Atom" is the person's own share of one item; the AI setting does not apply, but a sensitive item is never offered. */
    fun mayOpenInAtom(item: Item): Boolean = item.sensitivity != Sensitivity.SENSITIVE && !LocalOnly.isLocalOnly(item) && textOf(item).isNotBlank()

    /** The words of an item that are sent: title, text, then text read from its pictures. */
    fun textOf(item: Item): String = AnalysedText.of(item).trim()

    fun dataOf(item: Item): AiDataItem = AiDataItem(item.id, item.kind.wire, textOf(item), item.createdAt)
}
