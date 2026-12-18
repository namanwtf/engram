package io.github.namanwtf.engram.extras

import android.content.Context
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.brief.BriefPrefs

/**
 * The extras (D300, D301): features that are not part of what Engram is for, each behind one switch in Settings, Extras, off for a new
 * memory. While one is off it has no screen, no alarm, no notification and no effect; its data stays, in exports and backups, until it
 * is forgotten. Only preferences are read here, so the briefs' alarm side may ask ([briefsOn]) without going near the memory.
 */
object Extras {
    /**
     * Whether the morning brief and the night review may run. Before the extras were decided for this memory (an install from before
     * them, not opened since) it is what the person chose for the briefs themselves ([fromBriefChoice]), so nothing changes until the
     * first opening writes it down (D302).
     */
    fun briefsOn(context: Context): Boolean = AppPrefs(context).extraBriefs ?: fromBriefChoice(BriefPrefs(context).personChoice())

    /** Whether "What matters to me" counts (the store is told at each opening, and when the switch moves). */
    fun mattersOn(context: Context): Boolean = AppPrefs(context).extraMatters

    /** The briefs were on by the person's own choice: they saved the settings once, and left at least one brief on. */
    fun fromBriefChoice(choice: Pair<Boolean, Boolean>?): Boolean = choice != null && (choice.first || choice.second)

    /** What matters was in use: something set (a person, a goal, a label) or a tap kept. */
    fun fromMattersUse(rows: Long, taps: Long): Boolean = rows > 0 || taps > 0
}
