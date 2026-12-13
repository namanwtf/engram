package io.github.namanwtf.engram.core.extract

import java.time.ZoneId

/** What a rule (or a later model) found in a piece of captured text. */
enum class ExtractionKind {
    /** A date or time mentioned in the text; [Extraction.epochMs] is set. */
    DATE,
    /** A person's name. */
    PERSON,
    ORG,
    PLACE,
    /** Someone says they will do something ("I'll send it Friday"); see [PromiseAttrs]. */
    PROMISE,
    /** A question waiting for an answer ("can you send the deck?"). */
    QUESTION,
    /** A travel or appointment booking; see [BookingAttrs]. */
    BOOKING,
    /** A money amount; [Extraction.value] is "INR 1200.50". */
    AMOUNT,
}

/**
 * One finding. [start] and [end] are character offsets into the text that was analysed (end exclusive), so the UI can
 * highlight the source. [confidence] is 0..1: 0.9+ for an exact pattern, 0.5-0.7 for a guess.
 * [attrs] carries kind-specific details (keys documented on [PromiseAttrs], [BookingAttrs], [QuestionAttrs]).
 */
data class Extraction(
    val kind: ExtractionKind,
    val value: String,
    val start: Int,
    val end: Int,
    val confidence: Float,
    val extractor: String,
    val epochMs: Long? = null,
    val attrs: Map<String, String> = emptyMap(),
)

/** Whose words these are. A promise in an outgoing message is *mine*; in an incoming one it is owed *to* me. */
enum class Direction { INCOMING, OUTGOING, SELF }

data class ExtractionContext(
    /** The moment the text was written/captured; relative dates ("tomorrow", "Friday") resolve against it. */
    val nowMs: Long,
    val zone: ZoneId = ZoneId.systemDefault(),
    val direction: Direction = Direction.SELF,
    /** Who wrote the text, when known (a chat sender); used for question/promise attribution. */
    val sender: String? = null,
    /**
     * The owner wrote this themselves (a typed note, the quick tile, a voice note), so "asked Asha to ..." is a question the owner put to
     * someone and waits for its answer ([AskRules], D182). False for anything another app or person sent.
     */
    val ownerWrote: Boolean = false,
)

/** Keys of [Extraction.attrs] for [ExtractionKind.PROMISE]. */
object PromiseAttrs {
    /** "me" when the writer promises (outgoing / self), "them" when someone else promised me (incoming). */
    const val WHO = "who"
    /** The promised thing, as written ("send the deck"). */
    const val WHAT = "what"
    /** Epoch ms of the promised time, when the text names one. */
    const val DUE = "due"
}

/** Keys of [Extraction.attrs] for [ExtractionKind.QUESTION]. */
object QuestionAttrs {
    /** "me" when the question is addressed to the user (incoming), "them" when the user asked (outgoing). */
    const val ASKED_OF = "askedOf"
    const val ASKER = "asker"
    /** Who the owner asked, as written ("Asha"), for a question the owner put to someone ([AskRules]). */
    const val TO = "to"
}

/** Keys of [Extraction.attrs] for [ExtractionKind.BOOKING]. */
object BookingAttrs {
    /** flight | train | bus | hotel | cab | appointment | event */
    const val TYPE = "type"
    /** booking reference / PNR / flight number, when present */
    const val REF = "ref"
    const val FROM = "from"
    const val TO = "to"
    /** Epoch ms of the start (departure, check-in, appointment). */
    const val START = "start"
}

/** Anything that turns text into [Extraction]s. Rules come first; a model-based extractor may be added later, and its output is only ever a suggestion. */
interface Extractor {
    val id: String
    val version: Int
    fun extract(text: String, ctx: ExtractionContext): List<Extraction>
}
