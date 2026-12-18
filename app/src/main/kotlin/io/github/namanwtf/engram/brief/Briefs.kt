package io.github.namanwtf.engram.brief

import android.app.NotificationManager
import android.content.Context
import io.github.namanwtf.engram.extras.Extras
import io.github.namanwtf.engram.core.brief.BriefFeeds
import io.github.namanwtf.engram.core.brief.BriefSettings
import io.github.namanwtf.engram.core.brief.DayHeadlines
import io.github.namanwtf.engram.core.brief.OldShots
import io.github.namanwtf.engram.core.brief.OpenLoopsFeed
import io.github.namanwtf.engram.core.brief.ShotsBacklog
import io.github.namanwtf.engram.shots.Shots
import io.github.namanwtf.engram.core.brief.DigestCalendar
import io.github.namanwtf.engram.core.brief.DigestKeeper
import io.github.namanwtf.engram.core.brief.DigestMaker
import io.github.namanwtf.engram.core.brief.QuietSource
import io.github.namanwtf.engram.core.brief.BriefAssembler
import io.github.namanwtf.engram.core.health.HealthCheck
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.HealthReport
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.remind.Reminders
import io.github.namanwtf.engram.setup.HealthSignals
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.day.ResourcePhrases
import java.time.ZoneId

/**
 * The morning brief and the night review while Engram is open (D160 to D169): the digest is worked out after each unlock's drain, at
 * every lock and after a change of the settings or of a source, sealed, and the alarms armed. Everything here runs on the vault's
 * worker thread with the memory open; the alarm's side is [BriefReceiver], which never comes here.
 */
object Briefs {
    /** How long the lock may spend making the digest before the keys are wiped (D161): past it, there is no digest until the next unlock. */
    const val LOCK_BUDGET_MS = 2_000L

    /**
     * At unlock: any forget takes a brief on screen away (as a reminder's notification goes with its item), deletes the digest at once
     * (forget everything deletes its key too), then [recompute] makes it again.
     */
    fun attach(context: Context, store: MemoryStore, recompute: () -> Unit) =
        DigestKeeper.attach(store, BriefDigests.of(context), onForget = { cancelShown(context) }, recompute = recompute)

    /** What the briefs read from the other parts (D165): open loops, the day's sentence, the screenshot backlog, old screenshots. */
    fun feeds(context: Context, store: MemoryStore) = BriefFeeds(
        loops = OpenLoopsFeed(store),
        day = DayHeadlines(store, ResourcePhrases(context.resources)),
        backlog = ShotsBacklog(store),
        // the same importance as the review screen, so the number said is the number of tiles shown (D190)
        oldShots = OldShots(store, Shots.importance(context)),
    )

    /**
     * Works out and seals the digest, then arms the alarms. [current] says the memory is still the one this was started for (it is
     * checked under the store's lock). Android's answers (the health signals, app names, reminders) are read outside the lock.
     */
    fun compute(context: Context, store: MemoryStore, inboxWaiting: Int, budgetMs: Long = Long.MAX_VALUE / 4, current: () -> Boolean) {
        val deadline = System.currentTimeMillis() + budgetMs.coerceAtMost(Long.MAX_VALUE / 4)
        val pastDeadline = { System.currentTimeMillis() > deadline }
        val digests = BriefDigests.of(context)
        try {
            val prefs = BriefPrefs(context)
            val settings = prefs.settings
            // with the extra off (D300) no digest is made, and an old one goes
            if (!settings.anyOn || !Extras.briefsOn(context)) { digests.delete(); BriefAlarms.cancel(context); return }
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            BriefAlarms.skipPassed(prefs, settings, now, zone)
            val reminders = runCatching { Reminders.book(context).all() }.getOrDefault(emptyMap())
            val quiet = if (settings.morningOn && !pastDeadline()) quietSources(context, store, inboxWaiting, now, current) else emptyList()
            val phrases = ResourceBriefPhrases(context.resources)
            // written under the store's lock too: a forget (which takes that lock) can never come between making it and writing it, so a
            // digest made before a forget is never written after it
            synchronized(store.lock) {
                if (!current()) return
                // past the deadline (checked before, between and after the steps of making it): no digest rather than an old one or half
                // of one, and the alarms still armed; the notification then says to open Engram
                val digest = if (pastDeadline()) null else DigestMaker(store, feeds(context, store))
                    .make(settings, phrases, now, zone, prefs::lastHandled, reminders, quiet, calendarsOf(store), pastDeadline)
                if (digest == null || pastDeadline()) digests.delete() else digests.write(digest)
            }
            BriefAlarms.arm(context, now, zone)
        } catch (e: Exception) {
            // anything that went wrong (the Keystore refused to seal, the disk is full): no digest is better than one from before
            runCatching { digests.delete() }
            throw e
        }
    }

    /** The sources that went quiet (D122), named as Settings names them: an app by its label, a source by its name. */
    fun quietSources(context: Context, store: MemoryStore, inboxWaiting: Int, now: Long, current: () -> Boolean): List<QuietSource> {
        val signals = runCatching { HealthSignals.read(context, inboxWaiting).signals }.getOrNull() ?: return emptyList()
        val report: HealthReport = runCatching {
            synchronized(store.lock) { if (!current()) null else HealthCheck(store).report(signals, now) }
        }.getOrNull() ?: return emptyList()
        val apps = report.problems.filterIsInstance<HealthProblem.Quiet>().mapNotNull { it.app }.associateWith { HealthSignals.appLabel(context, it) }
        return BriefAssembler.quietOf(report) { source, app -> app?.let { apps[it] ?: it } ?: context.getString(CaptureSource.parse(source).labelRes()) }
    }

    /** The calendars switched on, each with what it was switched on for: the alarm reads only these, and only while they still match. */
    private fun calendarsOf(store: MemoryStore): List<DigestCalendar> {
        if (!store.consents.isEnabled(CaptureSource.CALENDAR.wire)) return emptyList()
        return store.consents.calendarStates().filterValues { it }.keys.mapNotNull { id ->
            store.consents.identityOf("calendar:$id")?.let { DigestCalendar(id, it) }
        }
    }

    /** A source was switched or paused, or the settings changed: the digest goes now and is made again from the open memory. */
    fun invalidate(context: Context) = runCatching { BriefDigests.of(context).delete() }

    /** The settings changed (in the open app): saved, the digest made again by [recompute], the alarms armed. */
    fun save(context: Context, settings: BriefSettings, recompute: () -> Unit) {
        BriefPrefs(context).settings = settings
        invalidate(context)
        if (!settings.anyOn) { BriefAlarms.cancel(context); cancelShown(context) } else BriefAlarms.arm(context)
        recompute()
    }

    /** At unlock: what was posted while locked goes to the activity log (D166): kind, date and a count, never a word of it. */
    fun flushAudit(context: Context, store: MemoryStore) {
        val prefs = BriefPrefs(context)
        val notes = prefs.pendingAudit()
        if (notes.isEmpty()) return
        runCatching {
            synchronized(store.lock) {
                for (n in notes) store.audit.log("engram", "brief_posted", "brief", "${n.kind.wire} ${n.date}", n.count)
            }
            prefs.clearAudit()
        }
    }

    /**
     * Delete the vault: the digest and its key, the alarms, the settings and any brief on screen go. The briefs stay disarmed: nothing
     * arms an alarm while there is no memory ([BriefAlarms.memoryExists]), whatever the settings say.
     */
    fun destroy(context: Context) {
        runCatching { BriefDigests.of(context).destroy() }
        runCatching { BriefPrefs(context).clear() }
        runCatching { BriefAlarms.cancel(context) }
        runCatching { cancelShown(context) }
    }

    /** Takes the briefs' notifications off the screen. */
    fun cancelShown(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(BriefAlarms.REQUEST_MORNING); nm.cancel(BriefAlarms.REQUEST_NIGHT)
    }
}
