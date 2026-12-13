package io.github.namanwtf.engram.core.matters

import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.search.Text

/** "Work" or "Personal", set by the person on an app or a person (D172). */
enum class Label(val wire: String) {
    WORK("work"), PERSONAL("personal");

    companion object { fun parse(s: String?): Label? = entries.firstOrNull { it.wire == s } }
}

/** A person the owner marked important. [names]: the normalised names that mean them (the entity's name and aliases, or what was typed). */
data class ImportantPerson(val id: String, val name: String, val entityId: String?, val names: Set<String>)

/**
 * A goal or theme in the person's words ("Finish the Q1 launch", "Health", "Visa application"). [endsAt]: the last moment of the end
 * date they chose, or null; an ended goal no longer counts but stays listed until they remove it.
 */
data class Goal(val id: String, val text: String, val endsAt: Long?, val createdAt: Long) {
    fun activeAt(now: Long): Boolean = endsAt == null || now <= endsAt
}

enum class LabelTarget(val prefix: String) { APP("app:"), PERSON("person:") }

/** One label as stored: [key] is the package (an app) or the normalised name (a person); [name] is what the screen shows. */
data class LabelEntry(val id: String, val target: LabelTarget, val key: String, val name: String, val label: Label, val entityId: String?)

/**
 * The person's work and personal labels, ready to match an item: by its app, by its sender and by the people it names. A personal label
 * anywhere wins over a work label (D172): a friend's message in a work chat app is personal.
 */
data class WorkLabels(val apps: Map<String, Label> = emptyMap(), val people: Map<String, Label> = emptyMap()) {
    fun of(item: Item): Label? {
        val found = buildList {
            item.app?.let { apps[it] }?.let(::add)
            for (n in peopleOf(item)) people[n]?.let(::add)
        }
        return when {
            Label.PERSONAL in found -> Label.PERSONAL
            Label.WORK in found -> Label.WORK
            else -> null
        }
    }

    fun isWork(item: Item): Boolean = of(item) == Label.WORK

    companion object {
        val NONE = WorkLabels()

        /** The normalised names of the people an item is from or about: the sender first, then the people it names. */
        fun peopleOf(item: Item): List<String> = (listOfNotNull(item.sender) + item.people).map(Text::normName).filter { it.isNotEmpty() }.distinct()
    }
}

/** What the person said about something shown: "Not important" or "More like this". */
enum class Signal(val wire: String) {
    LESS("less"), MORE("more");

    companion object { fun parse(s: String?): Signal? = entries.firstOrNull { it.wire == s } }
}

/** The features a tap teaches (D173). Each is learned on its own, so each can be shown and undone on its own. */
enum class FeatureType(val wire: String) {
    PERSON("person"), APP("app"), KIND("kind"), GOAL("goal");

    companion object { fun parse(s: String?): FeatureType? = entries.firstOrNull { it.wire == s } }
}

/** One learned feature: a person (normalised name), an app (package, or `source:<source>`), a kind of thing shown, or a goal (its id). */
data class Feature(val type: FeatureType, val value: String)

/** What was shown, as the ranking and the feedback know it: a card kind, a date, a promise, or any item. */
object Shown {
    const val REPLY_OWED = "reply_owed"
    const val FOLLOW_UP = "follow_up"
    const val TRAVEL = "travel"
    const val DATE = "date"
    const val PROMISE = "promise"
    const val ITEM = "item"
    val ALL = setOf(REPLY_OWED, FOLLOW_UP, TRAVEL, DATE, PROMISE, ITEM)
}

/** One stored tap. [features] are those it still teaches (an Undo on the What-matters screen turns one off for every tap). */
data class FeedbackEvent(val id: String, val ts: Long, val signal: Signal, val itemId: String, val shown: String, val features: List<Feature>)

/**
 * The learned effect of one feature: how many taps said less and more, and the weight that follows ([Learning.weight]). [name] is what
 * the screen calls it (a person's name, a goal's words; the app and the kind are named by the screen).
 */
data class Effect(val feature: Feature, val less: Int, val more: Int, val name: String) {
    val net: Int get() = more - less
    val weight: Double get() = Learning.weight(less, more)
}

/** Everything the feedback taught: the weight of each feature, and the things marked "Not important" (hidden from For you). */
class Learned(val effects: Map<Feature, Effect> = emptyMap(), val hidden: Set<Pair<String, String>> = emptySet()) {
    fun weightOf(f: Feature): Double = effects[f]?.weight ?: 0.0

    /** Whether "Not important" was tapped on this thing ([itemId] shown as [shown]). */
    fun isHidden(itemId: String?, shown: String): Boolean = itemId != null && (itemId to shown) in hidden

    companion object { val NONE = Learned() }
}
