package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.AnalysedText
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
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

/** [includePersonal]: "Include personal items (notifications, messages)", off by default. */
data class AiSettings(val mode: AiMode = AiMode.OFF, val includePersonal: Boolean = false) {
    val on: Boolean get() = mode != AiMode.OFF
}

/** One entry of the request's `data` block: untrusted captured text, which the provider must treat as quoted material. */
data class AiDataItem(val id: String, val kind: String, val text: String, val time: Long? = null, val truncated: Boolean = false)

/**
 * Which items may go to the AI provider. The one rule for every feature (Ask, Draft reply, Summarize):
 *  - nothing while the setting is off;
 *  - never an item of the `sensitive` class (one-time codes, bank and card details, health; also a picture whose read text is sensitive);
 *  - what other people wrote (a notification, a message, anything received from someone) only when "Include personal items" is on.
 *
 * Engram files almost every capture under the `personal` class by default (only web pages start as `general`), so that class alone
 * cannot say what is the person's own note and what is someone else's message; the switch is about the second (D114).
 */
object AiEligibility {
    fun isPersonal(item: Item): Boolean =
        item.source == CaptureSource.NOTIFICATION || item.kind == ItemKind.MESSAGE || item.direction == Direction.INCOMING || !item.sender.isNullOrBlank()

    fun mayUse(item: Item, settings: AiSettings): Boolean =
        settings.on && item.sensitivity != Sensitivity.SENSITIVE && (settings.includePersonal || !isPersonal(item))

    /** "Open in Atom" is the person's own share of one item; the AI setting does not apply, but a sensitive item is never offered. */
    fun mayOpenInAtom(item: Item): Boolean = item.sensitivity != Sensitivity.SENSITIVE && textOf(item).isNotBlank()

    /** The words of an item that are sent: title, text, then text read from its pictures. */
    fun textOf(item: Item): String = AnalysedText.of(item).trim()

    fun dataOf(item: Item): AiDataItem = AiDataItem(item.id, item.kind.wire, textOf(item), item.createdAt)
}
