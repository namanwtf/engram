package io.github.namanwtf.engram.shots

import android.content.Context
import io.github.namanwtf.engram.core.shots.ExpiryCandidates
import io.github.namanwtf.engram.core.shots.ImageExpiry
import io.github.namanwtf.engram.core.shots.ImageImportance
import io.github.namanwtf.engram.remind.Reminders

/**
 * The app's one answer to "which screenshots matter" (D190). Every count of old screenshots and every review and removal asks with
 * [importance]: the Settings line, the review screen, [ImageExpiry.remove], and **the night review of program part 5**
 * (`ExpiryCandidates(store, Shots.importance(context)).count(now)`), so the number said is the number of tiles shown.
 */
object Shots {
    /**
     * What keeps a screenshot's image: what matters to the person (an important person or a running goal, part 6) and the people Engram
     * sees they deal with ([ImageImportance.DEFAULT]), or a reminder the person set on it.
     */
    fun importance(context: Context): ImageImportance =
        ImageImportance.DEFAULT + ImageImportance.items { runCatching { Reminders.book(context).all().keys }.getOrDefault(emptySet()) }
}
