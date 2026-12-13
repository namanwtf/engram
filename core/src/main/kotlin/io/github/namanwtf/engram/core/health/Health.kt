package io.github.namanwtf.engram.core.health

import io.github.namanwtf.engram.core.db.SqlDb
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.shots.Backlog
import io.github.namanwtf.engram.core.shots.ScreenshotBacklog
import io.github.namanwtf.engram.core.store.CaptureConsents
import io.github.namanwtf.engram.core.store.MemoryStore
import java.time.ZoneId

/**
 * A source that keeps things by itself and is switched on: [key] is its consent key ("screenshot", "notification:com.example.chat",
 * "calendar"), [source] its [CaptureSource] wire name, [app] the package for one app's notifications. [enabledAt]: since when it is on.
 * [judgeQuiet] is false for a source that is only read while Engram is open (the calendar), where silence says nothing about the phone.
 */
data class WatchedSource(val key: String, val source: String, val app: String?, val enabledAt: Long, val judgeQuiet: Boolean = true)

/** What the notification listener's process knows: it is not connected now, although access is granted and the component is on. */
data class ListenerSignal(val connected: Boolean, val accessGranted: Boolean, val sinceMs: Long? = null)

/**
 * One of Engram's JobScheduler jobs, as the app sees it. [required]: its source is on, so it should be waiting. [pending]: Android has it
 * now. [lostAt]: the last time it was found missing and armed again (a force stop or the phone's cleaner drops jobs). [lastRunAt]: when
 * it last ran; [workSince]: the oldest thing it should have handled by now and has not (for the screenshot watcher, a screenshot newer
 * than its last run), null when nothing waits.
 */
data class JobSignal(val name: String, val source: String, val required: Boolean, val pending: Boolean, val lostAt: Long?, val lastRunAt: Long?, val workSince: Long?)

/**
 * What only Android and the app's plain preferences can tell, gathered by the app outside the store's lock. [accessMissing]: sources
 * (wire names) whose permission or special access was taken away. [inboxWaiting]: captures sealed while locked and not yet filed; while
 * there are some, no source is called quiet (its captures may be among them). [seenAt]: by watched key, the latest capture the app noted
 * ([SourceRhythm.lastAt] of an earlier report), so that forgetting the newest items is not taken for a silence. [quietOk]: by watched
 * key, the [SourceRhythm.lastAt] (0 for none) at which the person said "That's normal": no quiet verdict until something new comes.
 * [bootMissedSince]: the phone restarted and Engram's boot receiver has not run since (the phone probably blocks auto-launch).
 */
data class SystemSignals(
    val accessMissing: Set<String> = emptySet(),
    val listener: ListenerSignal? = null,
    val jobs: List<JobSignal> = emptyList(),
    val inboxWaiting: Int = 0,
    val seenAt: Map<String, Long> = emptyMap(),
    val quietOk: Map<String, Long> = emptyMap(),
    val bootMissedSince: Long? = null,
    /**
     * Whether pictures can be read on this phone now (the OCR models are in and fit), so the line about screenshots waiting for their
     * text offers "Read now" or the models. Null when the app did not say: then "Read now" is not offered (it could not work), the
     * models are.
     */
    val ocrReady: Boolean? = null,
)

/** The one tap that may fix a problem. */
enum class HealthFix {
    /** Ask for the source's access again (its guided permission flow). */
    SOURCE_ACCESS,

    /** Ask Android to connect the notification listener again. */
    RECONNECT_LISTENER,

    /** The setup guide's "Let Engram run in the background" step (battery and the maker's app-launch settings). */
    BACKGROUND,

    /** The maker's app-launch page (auto-launch), where the guide's maker step points. */
    AUTO_LAUNCH,

    /** Read the screenshots that wait for their text now, while Engram is open (D191). */
    READ_NOW,

    /** Settings > Models: the text of pictures cannot be read before the reading models are in. */
    MODELS,

    /** Queue the screenshots whose reading failed once more, and read them now (D191). */
    READ_AGAIN,
}

/** Something that looks wrong, most serious first in [HealthReport.problems]. */
sealed interface HealthProblem {
    val key: String
    val fix: HealthFix

    /** A switched-on source lost its access in Android's settings: nothing new is being kept from it. */
    data class AccessLost(override val key: String, val source: String) : HealthProblem {
        override val fix get() = HealthFix.SOURCE_ACCESS
    }

    /** Notification access is granted but the listener is not connected: probably stopped by the phone. */
    data class ListenerStopped(override val key: String) : HealthProblem {
        override val fix get() = HealthFix.RECONNECT_LISTENER
    }

    /** A job that should be waiting was not (dropped by the phone), or has work older than its last run. [since]: when that was seen. */
    data class JobStopped(override val key: String, val job: String, val since: Long, val overdue: Boolean) : HealthProblem {
        override val fix get() = HealthFix.BACKGROUND
    }

    /** The phone restarted and did not start Engram for it ([since]: when Engram noticed): auto-launch is probably blocked. */
    data class BootMissed(override val key: String, val since: Long) : HealthProblem {
        override val fix get() = HealthFix.AUTO_LAUNCH
    }

    /**
     * Screenshots that have waited five days or more for their text (D191): [count] of them, the oldest since [since]; [total] wait in
     * all. [canRead]: the reading models are in, so "Read now" works; otherwise the fix is the models.
     */
    data class TextWaiting(override val key: String, val count: Int, val total: Int, val since: Long, val canRead: Boolean) : HealthProblem {
        override val fix get() = if (canRead) HealthFix.READ_NOW else HealthFix.MODELS
    }

    /**
     * Screenshots whose text could not be read after every try (D191): [count] of them. They wait for nothing, so the week would pass
     * unseen; "Read again" queues them once more, and "Leave it" ([io.github.namanwtf.engram.core.shots.ScreenshotBacklog.leaveFailed])
     * gives up on them so the line goes. A reading that failed because the picture file is gone is not counted. [canRead] as for
     * [TextWaiting].
     */
    data class TextFailed(override val key: String, val count: Int, val canRead: Boolean) : HealthProblem {
        override val fix get() = if (canRead) HealthFix.READ_AGAIN else HealthFix.MODELS
    }

    /** Much longer silence than usual for this source at these hours ([SourceRhythm.rhythm] QUIET), or none for weeks (SILENT_LONG). */
    data class Quiet(override val key: String, val source: String, val app: String?, val rhythm: SourceRhythm) : HealthProblem {
        override val fix get() = HealthFix.BACKGROUND
    }
}

/** One watched source and how it is doing. */
data class SourceHealth(val source: WatchedSource, val rhythm: SourceRhythm)

/**
 * The health of what Engram keeps by itself, at [at]. [problems] are ordered most serious first: a lost access, a stopped listener, a
 * stopped job, a missed restart, screenshots waiting five days for their text, screenshots that could not be read, then quiet sources. [checking]: captures were still waiting in the sealed inbox, so quiet sources were not judged.
 */
data class HealthReport(val at: Long, val sources: List<SourceHealth>, val problems: List<HealthProblem>, val checking: Boolean = false) {
    val ok: Boolean get() = problems.isEmpty()

    /** The one problem worth a line on Home. */
    val headline: HealthProblem? get() = problems.firstOrNull()
}

/**
 * Health and quiet-source detection, on the open memory. The report is computed from the item log (capture times by source, indexed by
 * time) and the signals the app passes, each time it is asked. Nothing runs in the background: the app asks when it opens or unlocks.
 * Two times per watched source are kept inside the vault ([HealthMarks]): the latest capture seen, so that forgetting the newest items is
 * not taken for a silence, and the person's "That's normal".
 */
class HealthCheck(private val store: MemoryStore) {
    /**
     * The health report. **The morning brief (program part 5) calls this**, with the same [signals] the Setup screen gathers, and shows
     * [HealthReport.headline] when there is one. Runs under the store's lock; [signals] must be gathered outside it (they ask Android).
     */
    fun report(signals: SystemSignals, now: Long = store.now()): HealthReport = synchronized(store.lock) {
        val watched = watched()
        val db = store.db
        HealthMarks.dropUnwatched(db, watched.map { it.key }.toSet())
        val seen = HealthMarks.read(db, HealthMarks.SEEN)
        val ok = HealthMarks.read(db, HealthMarks.OK)
        val from = now - QuietRules.READ_DAYS * QuietRules.DAY_MS
        val keys = watched.map { it.source }.distinct()
        val times = HashMap<String, MutableList<Long>>()
        if (keys.isNotEmpty()) {
            // items_created is an index on created_at: the read is a range of the last weeks, not a scan of the whole memory
            store.db.query(
                "SELECT source, app, created_at FROM items WHERE created_at >= ? AND created_at <= ? AND source IN (${keys.joinToString(",") { "?" }})",
                listOf<Any?>(from, now) + keys,
            ) { Triple(it.getString(0), it.getStringOrNull(1), it.getLong(2)) }.forEach { (source, app, at) ->
                val key = if (source == CaptureSource.NOTIFICATION.wire) "notification:$app" else source
                times.getOrPut(key) { ArrayList() }.add(at)
            }
        }
        val backlog = ScreenshotBacklog(store).backlog(now)
        val report = build(watched, times, signals.copy(seenAt = seen + signals.seenAt, quietOk = ok + signals.quietOk), now, store.zone, backlog)
        for (s in report.sources) {
            val last = s.rhythm.lastAt ?: continue
            if (last > (seen[s.source.key] ?: Long.MIN_VALUE)) HealthMarks.write(db, HealthMarks.SEEN, s.source.key, last)
        }
        report
    }

    /**
     * "That's normal" on a quiet line: no quiet verdict for [p]'s source until it keeps something new. Kept in the vault until then (it
     * stops counting at the next capture), and forgotten with the source.
     */
    fun markNormal(p: HealthProblem.Quiet) = synchronized(store.lock) {
        HealthMarks.write(store.db, HealthMarks.OK, p.key, p.rhythm.lastAt ?: 0L)
    }

    /**
     * The sources to watch: every switched-on source that keeps things by itself (its switch is off by default). Notifications are watched
     * app by app (only while the notification switch itself is on); a source with its own sub-switches (calendars) only when at least one of them is on.
     */
    fun watched(): List<WatchedSource> = synchronized(store.lock) {
        val rows = store.db.query("SELECT source, updated_at FROM capture_consents WHERE enabled = 1") { it.getString(0) to it.getLong(1) }.toMap()
        val out = ArrayList<WatchedSource>()
        for ((key, at) in rows) {
            if (key.contains(':') || !HealthMarks.watchable(key)) continue
            val subs = rows.filterKeys { it.startsWith("$key:") }
            when (key) {
                CaptureSource.NOTIFICATION.wire -> subs.forEach { (sub, subAt) ->
                    out += WatchedSource(sub, key, sub.removePrefix("$key:"), maxOf(at, subAt))
                }
                else -> {
                    val anySub = store.db.query("SELECT 1 FROM capture_consents WHERE source LIKE ? LIMIT 1", listOf("$key:%")) { 1 }.isNotEmpty()
                    if (anySub && subs.isEmpty()) continue
                    out += WatchedSource(key, key, null, at, judgeQuiet = key !in NOT_JUDGED)
                }
            }
        }
        out.sortedBy { it.key }
    }

    companion object {
        /**
         * Listed with their last capture but never called quiet: the calendar, calls and places are read only while Engram is open,
         * and Places in "Passive only" is silent wherever no app asks for location (D148). Their lost access is still reported.
         */
        val NOT_JUDGED = setOf(CaptureSource.CALENDAR.wire, CaptureSource.CALL_LOG.wire, CaptureSource.PLACES.wire)

        /**
         * The report from plain data: [times] are capture times by watched key. Pure, so the rules are tested without a database.
         */
        fun build(watched: List<WatchedSource>, times: Map<String, List<Long>>, signals: SystemSignals, now: Long, zone: ZoneId, backlog: Backlog = Backlog.NONE): HealthReport {
            val sources = watched.map { SourceHealth(it, QuietRules.assess(times[it.key].orEmpty(), it.enabledAt, now, zone, signals.seenAt[it.key])) }
            val problems = ArrayList<HealthProblem>()
            val lost = watched.map { it.source }.distinct().filter { it in signals.accessMissing }
            lost.forEach { problems += HealthProblem.AccessLost(it, it) }
            val listenerStopped = signals.listener?.let { l -> l.accessGranted && !l.connected && CaptureSource.NOTIFICATION.wire !in lost && watched.any { it.source == CaptureSource.NOTIFICATION.wire } } == true
            if (listenerStopped) problems += HealthProblem.ListenerStopped(CaptureSource.NOTIFICATION.wire)
            val required = signals.jobs.filter { it.required && it.source !in lost }
            val stoppedJobs = required.mapNotNull { j ->
                // work newer than the last run that has waited longer than Android's batching of content triggers
                val overdueSince = j.workSince?.takeIf { w -> j.lastRunAt == null || w > j.lastRunAt }
                // a loss counts until the job has run again after it
                val recentLoss = j.lostAt?.takeIf { l -> now - l < RECENT_LOSS_MS && (j.lastRunAt == null || j.lastRunAt < l) }
                when {
                    !j.pending -> HealthProblem.JobStopped(j.source, j.name, j.lostAt ?: now, overdue = false)
                    overdueSince != null && now - overdueSince > JOB_GRACE_MS -> HealthProblem.JobStopped(j.source, j.name, overdueSince, overdue = true)
                    recentLoss != null -> HealthProblem.JobStopped(j.source, j.name, recentLoss, overdue = false)
                    else -> null
                }
            }
            problems += stoppedJobs
            if (required.isNotEmpty() && signals.bootMissedSince != null) problems += HealthProblem.BootMissed("boot", signals.bootMissedSince)
            // what was kept but not yet read: the promise is a week, so five days of waiting is said (D191)
            if (backlog.late && backlog.oldestSince != null) {
                problems += HealthProblem.TextWaiting(TEXT_WAITING_KEY, backlog.overdue, backlog.waiting, backlog.oldestSince, signals.ocrReady == true)
            }
            // what could not be read waits for nothing: said too, so it does not drop out of the week's promise unseen
            if (backlog.failed > 0) problems += HealthProblem.TextFailed(TEXT_FAILED_KEY, backlog.failed, signals.ocrReady == true)
            // a job that is waiting with nothing left to handle has missed nothing: its source's silence is the person's own
            val accounted = required.filter { it.pending && it.workSince == null }.map { it.source }.toSet()
            if (signals.inboxWaiting == 0) {
                // a source already explained by a problem above is not also called quiet
                val explained = lost.toSet() + stoppedJobs.map { it.key } + (if (listenerStopped) setOf(CaptureSource.NOTIFICATION.wire) else emptySet())
                sources.filter { it.source.judgeQuiet && (it.rhythm.rhythm == Rhythm.QUIET || it.rhythm.rhythm == Rhythm.SILENT_LONG) }
                    .filter { it.source.source !in explained && it.source.source !in accounted }
                    .filter { s -> signals.quietOk[s.source.key]?.let { ok -> ok < (s.rhythm.lastAt ?: 0L) } ?: true }
                    // a source silent for weeks (maybe never used) is less likely news than one that stopped lately
                    .sortedWith(compareBy<SourceHealth> { it.rhythm.rhythm == Rhythm.SILENT_LONG }.thenByDescending { it.rhythm.silentMs })
                    .forEach { problems += HealthProblem.Quiet(it.source.key, it.source.source, it.source.app, it.rhythm) }
            }
            return HealthReport(now, sources, problems, checking = signals.inboxWaiting > 0)
        }

        /** The key of [HealthProblem.TextWaiting]. */
        const val TEXT_WAITING_KEY = "screenshot_text"
        /** The key of [HealthProblem.TextFailed]. */
        const val TEXT_FAILED_KEY = "screenshot_text_failed"

        /** A job's work may wait this long before its run counts as overdue (Android batches content triggers). */
        const val JOB_GRACE_MS = 15 * 60_000L
        /** A job found missing and armed again within this time, and not run since, still counts as a sign that the phone stops Engram. */
        const val RECENT_LOSS_MS = QuietRules.DAY_MS
    }
}

/**
 * The times the health report keeps per watched key, in the vault's meta table (on this phone only: not in an export). Forgetting a
 * source or everything removes them ([forget], called by the Forgetter); a source that is no longer watched loses them at the next report.
 */
object HealthMarks {
    const val SEEN = "health_seen:"
    const val OK = "health_ok:"
    private val PREFIXES = listOf(SEEN, OK)

    private fun like(prefix: String) = prefix.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"

    fun read(db: SqlDb, prefix: String): Map<String, Long> =
        db.query("SELECT key, value FROM meta WHERE key LIKE ? ESCAPE '!'", listOf(like(prefix))) { it.getString(0).removePrefix(prefix) to it.getString(1) }
            .mapNotNull { (k, v) -> v.toLongOrNull()?.let { k to it } }.toMap()

    fun write(db: SqlDb, prefix: String, key: String, value: Long) {
        db.execute("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", listOf(prefix + key, value.toString()))
    }

    /** Removes the marks of [source] (a wire name: its own key and every "source:..." key), or of every source when null. */
    fun forget(db: SqlDb, source: String?) {
        for (p in PREFIXES) {
            if (source == null) db.execute("DELETE FROM meta WHERE key LIKE ? ESCAPE '!'", listOf(like(p)))
            else db.execute("DELETE FROM meta WHERE key = ? OR key LIKE ? ESCAPE '!'", listOf(p + source, like("$p$source:")))
        }
    }

    /** A capture that is being forgotten: its source, its app (notifications) and when it was made. */
    data class Captured(val source: String, val app: String?, val at: Long)

    /** The watched key a capture counts for. */
    fun keyOf(source: String, app: String?): String = if (source == CaptureSource.NOTIFICATION.wire && app != null) "$source:$app" else source

    /**
     * Called by the Forgetter in its transaction, once [forgotten] are gone from the items: for each source key (of a source the report
     * watches) whose newest capture was among them, the "latest capture seen" becomes [now], the time of the forget. So the exact time
     * of a forgotten capture is not kept, and forgetting the newest items, even ones no report has seen yet, is not read as a silence.
     */
    fun forgotten(db: SqlDb, forgotten: List<Captured>, now: Long) {
        for ((key, items) in forgotten.filter { watchable(it.source) }.groupBy { keyOf(it.source, it.app) }) {
            val newestGone = items.maxOf { it.at }
            val c = items.first()
            val newer = if (c.source == CaptureSource.NOTIFICATION.wire && c.app != null) {
                db.count("SELECT COUNT(*) FROM items WHERE source = ? AND app = ? AND created_at >= ?", listOf(c.source, c.app, newestGone))
            } else {
                db.count("SELECT COUNT(*) FROM items WHERE source = ? AND created_at >= ?", listOf(c.source, newestGone))
            }
            if (newer == 0L) write(db, SEEN, key, now)
        }
    }

    /** A source the report can watch: one that keeps things by itself (off by default), not a linked app. */
    internal fun watchable(source: String) = !CaptureConsents.defaultFor(source) && source != CaptureSource.LINK.wire

    internal fun dropUnwatched(db: SqlDb, watched: Set<String>) {
        for (p in PREFIXES) for (k in read(db, p).keys) if (k !in watched) db.execute("DELETE FROM meta WHERE key = ?", listOf(p + k))
    }
}
