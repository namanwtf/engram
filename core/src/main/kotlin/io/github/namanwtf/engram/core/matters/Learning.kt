package io.github.namanwtf.engram.core.matters

/**
 * How taps on "Not important" and "More like this" become weights (D173). Simple on purpose, so the screen can say what was learned:
 *
 *  - every tap counts once for each feature of what was tapped (the person it was from, its app or source, its kind, the goal it matched);
 *  - a feature's weight is [STEP] per tap, more minus less, and never beyond [FEATURE_CAP] either way;
 *  - all the weights that apply to one thing add up to at most [TOTAL_CAP] either way;
 *  - so one tap moves any score by at most four steps ([ONE_TAP_MAX]), however many taps came before.
 *
 * Nothing decays and nothing is hidden in a model: the events are kept (the `feedback` table), the weights are worked out again from
 * them, and an Undo turns a feature off in every event that taught it.
 */
object Learning {
    const val STEP = 0.05
    const val FEATURE_CAP = 0.3
    const val TOTAL_CAP = 0.6
    val ONE_TAP_MAX: Double = STEP * FeatureType.entries.size

    fun weight(less: Int, more: Int): Double = ((more - less) * STEP).coerceIn(-FEATURE_CAP, FEATURE_CAP)

    /** The effects of [events]; [name] gives each feature the words the screen shows (null: the feature's own value). */
    fun learn(events: List<FeedbackEvent>, name: (Feature) -> String? = { null }): Learned {
        val less = HashMap<Feature, Int>()
        val more = HashMap<Feature, Int>()
        val hidden = HashSet<Pair<String, String>>()
        for (e in events) {
            if (e.signal == Signal.LESS && !e.undone) hidden += e.itemId to e.shown
            val into = if (e.signal == Signal.LESS) less else more
            for (f in e.features.distinct()) into[f] = (into[f] ?: 0) + 1
        }
        val effects = (less.keys + more.keys).associateWith { f -> Effect(f, less[f] ?: 0, more[f] ?: 0, name(f) ?: f.value) }
        return Learned(effects.filterValues { it.net != 0 }, hidden)
    }

    /** The sum of the weights of [features], capped at [TOTAL_CAP] either way. */
    fun adjust(learned: Learned, features: Collection<Feature>): Double =
        features.distinct().sumOf { learned.weightOf(it) }.coerceIn(-TOTAL_CAP, TOTAL_CAP)
}
