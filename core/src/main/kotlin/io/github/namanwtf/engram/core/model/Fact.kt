package io.github.namanwtf.engram.core.model

/**
 * What Engram knows about the person, one line each (D439, spec/cosmos-link-v1-memory.md section 2.1): a fact, a preference, or a
 * lesson an AI learned while it worked. Facts have a time, are replaced and never deleted by a caller, and guesses wait for the person.
 */
enum class FactType(val wire: String) {
    FACT("fact"), PREF("pref"), LESSON("lesson");

    companion object {
        fun parse(s: String?): FactType? = entries.firstOrNull { it.wire == s }
        /** The types a profile line may be: never a lesson. */
        val inProfile = setOf(FACT, PREF)
    }
}

/** How a fact was learned: said in so many words, read from what the person wrote or said, or guessed from behaviour. */
enum class FactOrigin(val wire: String) {
    USER("user"), EXTRACTED("extracted"), INFERRED("inferred");

    companion object {
        fun parse(s: String?): FactOrigin? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * The sensitive classes (spec section 2.6). A fact, note or signal with one is never in the profile, never in what another app may keep
 * a copy of, and never sent to an AI app; only an approved search may name one (a later slice).
 */
enum class SensitiveClass(val wire: String) {
    HEALTH("health"), MONEY("money"), IDENTITY("identity"), BELIEFS("beliefs"), INTIMATE("intimate"), LOCATION("location"), LEGAL("legal");

    companion object {
        fun parse(s: String?): SensitiveClass? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * A fact as a caller sends it (`memory.remember`). Text, about and source are as the caller wrote them; the store cleans and checks them.
 * [author] is who wrote it as Engram knows it (the caller's pinned name or package), never what the caller says it is.
 * [canSupersede] is false for a caller that may not read facts: it cannot close what it cannot see.
 */
data class NewFact(
    val text: String,
    val type: FactType = FactType.FACT,
    val about: String? = null,
    val validFrom: Long? = null,
    val validTo: Long? = null,
    val supersedes: List<String> = emptyList(),
    val confidence: Double? = null,
    val source: String? = null,
    val origin: FactOrigin = FactOrigin.EXTRACTED,
    val sensitive: SensitiveClass? = null,
    val author: String,
    val canSupersede: Boolean = true,
    /** When the caller sent it (a queued one keeps the time it was sent, not the time it was filed). */
    val at: Long,
    /** The note it was learned from (a session's lesson, D441): forgetting that note forgets it. Kept only when the fact is new. */
    val noteId: String? = null,
)

/** A fact as Engram keeps it. */
data class Fact(
    val id: String,
    val type: FactType,
    val text: String,
    val about: String?,
    val validFrom: Long,
    val validTo: Long?,
    val supersededBy: String?,
    val origin: FactOrigin,
    val confidence: Double?,
    val gated: Boolean,
    val source: String,
    val author: String,
    val noteId: String?,
    val sensitive: SensitiveClass?,
    val inProfile: Boolean,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
) {
    /** True at [now]: not replaced or ended, and not a guess the person has yet to confirm. */
    fun currentAt(now: Long) = !gated && (validTo == null || validTo > now)
}

/** What `memory.remember` did. */
sealed interface RememberResult {
    data class Stored(val id: String, val superseded: List<String>, val gated: Boolean, val duplicate: Boolean) : RememberResult
    data class Refused(val reason: Reason) : RememberResult

    enum class Reason(val wire: String) {
        /** The text holds a secret (a code, a password, a card, bank or identity number): nothing is kept (spec 6.3). */
        SECRET("secret"),
        /** The person marked this text "Not true" before (spec 6.2). */
        REJECTED("rejected"),
    }
}

/** One line of `memory.profile`. */
data class ProfileLine(val id: String, val text: String, val source: String, val updatedAt: Long)
