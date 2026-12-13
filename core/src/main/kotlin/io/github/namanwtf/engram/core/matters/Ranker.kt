package io.github.namanwtf.engram.core.matters

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.search.Text
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.exp

/** When something is due ([event] false: "Due tomorrow") or happens ([event] true: a date found in a message, "Coming up tomorrow"). */
data class Due(val at: Long, val event: Boolean = false)

enum class LoopType { REPLY_OWED, PROMISED, THEY_PROMISED }

/** An open loop: a reply the person owes since [since], a promise they made then, or one made to them by [who]. */
data class Loop(val type: LoopType, val since: Long, val who: String? = null)

/**
 * One thing that might be shown (a card, a date, a promise, an item), with what the ranking looks at. [people]: display names, the one
 * it is from first when [fromFirst]; [app]: the package it came from, if any; [base]: the engine's own priority, 0 to 1 (a card's).
 */
data class Candidate(
    val kind: String,
    val itemId: String?,
    val title: String,
    val text: String = "",
    val people: List<String> = emptyList(),
    val fromFirst: Boolean = false,
    val app: String? = null,
    val source: CaptureSource? = null,
    val createdAt: Long,
    val due: Due? = null,
    val loop: Loop? = null,
    val base: Double = 0.0,
) {
    /** Its words, read once for every goal ([GoalMatch.Words]). */
    internal val words: GoalMatch.Words by lazy { GoalMatch.Words(title, text) }
}

/** Why something is shown. The screens word each kind; [Reasons.english] is the plain English for tests and for the briefs. */
enum class ReasonKind {
    /** "From Asha (important to you)": [Reason.subject] is the person. */
    FROM_PERSON,
    /** "About Asha (important to you)". */
    ABOUT_PERSON,
    /** "About your goal: Visa application": [Reason.subject] is the goal's words. */
    GOAL,
    /** "You owe a reply since Tuesday": [Reason.at] is when they asked. */
    REPLY_OWED,
    /** "You promised this on Tuesday". */
    PROMISED,
    /** "Asha promised this on Tuesday": [Reason.subject] is who, when known. */
    THEY_PROMISED,
    /** "Overdue since Tuesday". */
    OVERDUE,
    /** "Due tomorrow". */
    DUE,
    /** "Coming up tomorrow" (a date found in what was kept). */
    COMING_UP,
    /** "New today". */
    NEW_TODAY,
    /** "You asked for more like this". */
    MORE_LIKE_THIS,
    /** "Shown less: you marked similar things as not important". */
    SHOWN_LESS,
}

data class Reason(val kind: ReasonKind, val subject: String? = null, val at: Long? = null, val weight: Double = 0.0)

/** A score and its reasons, strongest first. Every shown thing has at least one reason. */
data class Score(
    val value: Double,
    val reasons: List<Reason>,
    /** The part of [value] the taps on "Not important" and "More like this" made (D173). */
    val feedback: Double = 0.0,
) {
    /** The taps marked things like this down clearly enough to move it out of the way ([Ranker.DEMOTE_AT]); one tap never does. */
    val demoted: Boolean get() = feedback <= Ranker.DEMOTE_AT
}

/**
 * What the ranking knows about the person: who matters to them, their goals, and what their taps taught. [similarity] is optional: the
 * cosine between an item and a goal from the on-device sentence model, when one is loaded (null otherwise, or when it has no vector).
 */
class RankContext(
    val now: Long,
    val zone: ZoneId,
    val people: List<ImportantPerson> = emptyList(),
    val goals: List<Goal> = emptyList(),
    val learned: Learned = Learned.NONE,
    val similarity: ((itemId: String, goal: Goal) -> Float?)? = null,
) {
    /** The words of each goal, worked out once for all the things ranked. */
    internal val keywords: Map<String, List<String>> by lazy { goals.associate { it.id to GoalMatch.keywords(it.text) } }
}

/**
 * The ranking (D170, D171): one score for anything shown, made of a few plain signals, each with the reason it gives.
 *
 * | signal | weight |
 * | --- | --- |
 * | the engine's own priority (a card's) | half of it, up to 0.5 |
 * | an important person it is from or about | 0.35 |
 * | a goal it is about (by its words, or the sentence model) | up to 0.3 |
 * | a reply owed, by days waiting (up to ten) | 0.15 + 0.02 a day |
 * | a promise of the person's, by days | 0.12 + 0.015 a day; one made to them 0.08 + 0.01 a day |
 * | due: overdue, today, tomorrow, within 3 days, within a week | 0.3, 0.3, 0.25, 0.15, 0.08 (a date that is only coming up: two thirds) |
 * | recency: kept in the last two days | up to 0.1, halving about every day |
 * | source: kept by the person's own gesture (typed, voice, shared, a picture) | 0.03 |
 * | feedback: the learned weights of its person, app, kind and goal | at most 0.6 either way ([Learning]) |
 */
object Ranker {
    const val BASE_SHARE = 0.5
    const val PERSON = 0.35
    const val GOAL = 0.3
    const val REPLY = 0.15
    const val REPLY_PER_DAY = 0.02
    const val PROMISED = 0.12
    const val PROMISED_PER_DAY = 0.015
    const val THEY_PROMISED = 0.08
    const val THEY_PROMISED_PER_DAY = 0.01
    const val RECENT = 0.1
    const val OWN_GESTURE = 0.03
    /** A reason is given for a signal of at least this much (the engine's priority is never given as a reason on its own). */
    const val REASON_MIN = 0.05
    /** The sentence model's cosine that counts as a goal match when the words do not ([GoalMatch]). */
    const val SIMILAR = 0.6f
    /**
     * Taps move a thing to "later" (and say "Shown less") only beyond what one tap can teach ([Learning.ONE_TAP_MAX], a step on each of
     * its person, app, kind and goal): one tap never demotes anything else, and a kind alone takes five taps.
     */
    val DEMOTE_AT: Double = -(Learning.ONE_TAP_MAX + 0.01)
    private const val DAY = 86_400_000L
    private val OWN = setOf(CaptureSource.MANUAL, CaptureSource.VOICE, CaptureSource.SHARE, CaptureSource.CAMERA, CaptureSource.TILE)

    fun score(c: Candidate, ctx: RankContext): Score {
        val reasons = ArrayList<Reason>()
        var v = c.base.coerceIn(0.0, 1.0) * BASE_SHARE
        fun add(w: Double, r: Reason?) { v += w; if (r != null && w >= REASON_MIN) reasons += r.copy(weight = w) }

        importantPerson(c, ctx)?.let { (p, from) -> add(PERSON, Reason(if (from) ReasonKind.FROM_PERSON else ReasonKind.ABOUT_PERSON, p.name)) }
        goalMatch(c, ctx)?.let { (g, s) -> add(GOAL * s, Reason(ReasonKind.GOAL, g.text)) }
        c.loop?.let { l ->
            val days = daysBetween(l.since, ctx.now, ctx.zone).coerceIn(0, 10)
            when (l.type) {
                LoopType.REPLY_OWED -> add(REPLY + REPLY_PER_DAY * days, Reason(ReasonKind.REPLY_OWED, l.who, l.since))
                LoopType.PROMISED -> add(PROMISED + PROMISED_PER_DAY * days, Reason(ReasonKind.PROMISED, l.who, l.since))
                LoopType.THEY_PROMISED -> add(THEY_PROMISED + THEY_PROMISED_PER_DAY * days, Reason(ReasonKind.THEY_PROMISED, l.who, l.since))
            }
        }
        c.due?.let { d ->
            val days = daysBetween(ctx.now, d.at, ctx.zone)
            val w = when {
                d.event && days < 0 -> 0.0 // a date that has passed is not coming up
                d.at < ctx.now && days < 0 -> 0.3
                days <= 0 -> 0.3
                days == 1L -> 0.25
                days <= 3 -> 0.15
                days <= 7 -> 0.08
                else -> 0.0
            } * (if (d.event) 2.0 / 3.0 else 1.0)
            val kind = when {
                d.event -> ReasonKind.COMING_UP
                d.at < ctx.now && days < 0 -> ReasonKind.OVERDUE
                else -> ReasonKind.DUE
            }
            if (w > 0) add(w, Reason(kind, at = d.at))
        }
        val ageMs = (ctx.now - c.createdAt).coerceAtLeast(0)
        if (ageMs < 2 * DAY) {
            val w = RECENT * exp(-ageMs / (1.4 * DAY))
            add(w, if (daysBetween(c.createdAt, ctx.now, ctx.zone) == 0L) Reason(ReasonKind.NEW_TODAY, at = c.createdAt) else null)
        }
        if (c.source in OWN) add(OWN_GESTURE, null)
        val fb = Learning.adjust(ctx.learned, features(c, ctx))
        if (fb != 0.0) {
            v += fb
            if (fb >= REASON_MIN) reasons += Reason(ReasonKind.MORE_LIKE_THIS, weight = fb)
            // "shown less" only when it is moved out of the way: a tap or two on its kind alone is not worth a line
            if (fb <= DEMOTE_AT) reasons += Reason(ReasonKind.SHOWN_LESS, weight = fb)
        }
        // strongest first; "shown less" last, as a note rather than a reason
        val sorted = reasons.sortedWith(compareBy<Reason> { it.kind == ReasonKind.SHOWN_LESS }.thenByDescending { it.weight })
        return Score(v, sorted, fb)
    }

    /** Ranks [cs] by score, best first; the same score keeps the given order. */
    fun <T> rank(cs: List<T>, ctx: RankContext, candidate: (T) -> Candidate): List<Pair<T, Score>> =
        cs.map { it to score(candidate(it), ctx) }.sortedByDescending { it.second.value }

    /** The important person [c] is from (the first of its people, when [Candidate.fromFirst]) or about, if any; the one it is from first. */
    fun importantPerson(c: Candidate, ctx: RankContext): Pair<ImportantPerson, Boolean>? {
        if (ctx.people.isEmpty()) return null
        for ((i, name) in c.people.withIndex()) {
            val norm = Text.normName(name)
            if (norm.isEmpty()) continue
            val p = ctx.people.firstOrNull { norm in it.names } ?: continue
            return p to (i == 0 && c.fromFirst)
        }
        return null
    }

    /** The goal [c] is most about, with how strongly (0 to 1), among the goals still running; null when none. */
    fun goalMatch(c: Candidate, ctx: RankContext): Pair<Goal, Double>? {
        var best: Pair<Goal, Double>? = null
        for (g in ctx.goals) {
            if (!g.activeAt(ctx.now)) continue
            var s = GoalMatch.score(ctx.keywords[g.id] ?: GoalMatch.keywords(g.text), c.words)
            if (s == 0.0 && c.itemId != null) {
                val sim = ctx.similarity?.invoke(c.itemId, g)
                if (sim != null && sim >= SIMILAR) s = sim.toDouble().coerceAtMost(1.0)
            }
            if (s > 0 && (best == null || s > best.second)) best = g to s
        }
        return best
    }

    /** The features a tap on [c] teaches: who it is from or about, its app (or source), its kind, and the goal it matched. */
    fun features(c: Candidate, ctx: RankContext): List<Feature> = buildList {
        c.people.firstNotNullOfOrNull { Text.normName(it).takeIf(String::isNotEmpty) }?.let { add(Feature(FeatureType.PERSON, it)) }
        (c.app?.takeIf { it.isNotBlank() } ?: c.source?.let { "source:" + it.wire })?.let { add(Feature(FeatureType.APP, it)) }
        add(Feature(FeatureType.KIND, c.kind))
        goalMatch(c, ctx)?.let { add(Feature(FeatureType.GOAL, it.first.id)) }
    }

    /** Whole days from [from] to [to] in [zone] (calendar days, not 24-hour spans). */
    fun daysBetween(from: Long, to: Long, zone: ZoneId): Long =
        ChronoUnit.DAYS.between(Instant.ofEpochMilli(from).atZone(zone).toLocalDate(), Instant.ofEpochMilli(to).atZone(zone).toLocalDate())
}

/** The reasons in plain English (the app words them from its own resources, in the same way). */
object Reasons {
    fun english(r: Reason, now: Long, zone: ZoneId): String = when (r.kind) {
        ReasonKind.FROM_PERSON -> "From ${r.subject} (important to you)"
        ReasonKind.ABOUT_PERSON -> "About ${r.subject} (important to you)"
        ReasonKind.GOAL -> "About your goal: ${r.subject}"
        ReasonKind.REPLY_OWED -> "You owe a reply since ${day(r.at!!, now, zone)}"
        ReasonKind.PROMISED -> "You promised this ${on(r.at!!, now, zone)}"
        ReasonKind.THEY_PROMISED -> "${r.subject ?: "They"} promised this ${on(r.at!!, now, zone)}"
        ReasonKind.OVERDUE -> "Overdue since ${day(r.at!!, now, zone)}"
        ReasonKind.DUE -> "Due ${day(r.at!!, now, zone)}"
        ReasonKind.COMING_UP -> "Coming up ${day(r.at!!, now, zone)}"
        ReasonKind.NEW_TODAY -> "New today"
        ReasonKind.MORE_LIKE_THIS -> "You asked for more like this"
        ReasonKind.SHOWN_LESS -> "Shown less: you marked similar things as not important"
    }

    /** The reasons of [s] as one line, at most [max] of them. */
    fun line(s: Score, now: Long, zone: ZoneId, max: Int = 2): String = s.reasons.take(max).joinToString(" · ") { english(it, now, zone) }

    /** "today", "yesterday", "tomorrow", a weekday within six days, else "12 Dec". */
    fun day(at: Long, now: Long, zone: ZoneId): String {
        val d = Ranker.daysBetween(now, at, zone)
        val date = Instant.ofEpochMilli(at).atZone(zone)
        return when {
            d == 0L -> "today"
            d == -1L -> "yesterday"
            d == 1L -> "tomorrow"
            d in -6..6 -> date.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH))
            else -> date.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
        }
    }

    private fun on(at: Long, now: Long, zone: ZoneId): String = day(at, now, zone).let { if (it == "today" || it == "yesterday") it else "on $it" }
}
