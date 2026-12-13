package io.github.namanwtf.engram.core.health

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The report on the open memory: which sources are watched, the phone's signals, and that it holds nothing a forget must reach. */
class HealthCheckTest {
    private val hour = 3_600_000L
    private val day = QuietRules.DAY_MS

    /** Notifications from one chat app every hour from 9 to 21 for 21 days; screenshots switched on but never used. */
    private fun fixture(): Pair<StoreFixture, List<String>> {
        val f = StoreFixture()
        val start = f.at(2026, 11, 13, 0)
        f.clock = start
        f.store.consents.set("notification", true)
        f.store.consents.set("notification:com.example.chat", true)
        f.store.consents.set("screenshot", true)
        f.store.consents.set("calendar", true)
        f.store.consents.set("calendar:3", true)
        val ids = ArrayList<String>()
        for (d in 0 until 21) for (h in 9..21) {
            ids += f.note("message $d $h", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, createdAt = start + d * day + h * hour, app = "com.example.chat")
        }
        f.clock = f.at(2026, 12, 4, 15) // a Friday, the day after the last day: nothing since 21:00 yesterday
        return f to ids
    }

    @Test fun callsAndPlacesAreListedWithTheirLastCaptureButNeverCalledQuiet() {
        val (f, _) = fixture()
        val now = f.clock
        f.clock = now - 40 * day // switched on 40 days ago
        f.store.consents.set("call_log", true)
        f.store.consents.set("places", true)
        f.clock = now
        val last = f.clock - 30 * day // a month without a call kept
        f.store.capture(io.github.namanwtf.engram.core.calls.CallRules.capture(io.github.namanwtf.engram.core.calls.CallLogRow(1, "+91 98765 43210", null, io.github.namanwtf.engram.core.calls.CallRules.TYPE_INCOMING, last, 60))!!)
        val w = HealthCheck(f.store).watched()
        assertTrue(w.any { it.key == "call_log" && !it.judgeQuiet })
        assertTrue(w.any { it.key == "places" && !it.judgeQuiet })
        val r = HealthCheck(f.store).report(SystemSignals())
        assertEquals(last, r.sources.first { it.source.key == "call_log" }.rhythm.lastAt)
        assertTrue(r.problems.none { it.key == "call_log" || it.key == "places" })
        // a lost access is reported like any other
        assertTrue(HealthCheck(f.store).report(SystemSignals(accessMissing = setOf("places"))).problems.any { it is HealthProblem.AccessLost && it.source == "places" })
    }

    @Test fun watchesEverySourceThatKeepsThingsByItselfAndIsOn() {
        val (f, _) = fixture()
        val w = HealthCheck(f.store).watched()
        assertEquals(listOf("calendar", "notification:com.example.chat", "screenshot"), w.map { it.key })
        assertFalse(w.first { it.key == "calendar" }.judgeQuiet) // read only while Engram is open: its silence says nothing about the phone
        assertEquals("com.example.chat", w.first { it.source == "notification" }.app)
        // the notification switch itself off: no app is watched, though their own switches stay on
        f.store.consents.set("notification", false)
        assertEquals(listOf("calendar", "screenshot"), HealthCheck(f.store).watched().map { it.key })
        // a calendar source with no calendar chosen any more is not watched
        f.store.consents.set("calendar:3", false)
        assertEquals(listOf("screenshot"), HealthCheck(f.store).watched().map { it.key })
    }

    @Test fun aQuietAppIsReportedAndTheHeadlineIsItsFix() {
        val (f, _) = fixture()
        val r = HealthCheck(f.store).report(SystemSignals())
        val q = assertIs<HealthProblem.Quiet>(r.headline)
        assertEquals("notification:com.example.chat", q.key)
        assertEquals(HealthFix.BACKGROUND, q.fix)
        assertEquals(13.0, q.rhythm.perDay)
        assertEquals(7.0, q.rhythm.expected) // 9:00 to 15:00 on comparable weekdays
        assertTrue(q.rhythm.comparable >= QuietRules.MIN_COMPARABLE)
        // screenshots never kept anything: nothing to compare with, so not a problem
        assertEquals(Rhythm.NOTHING_YET, r.sources.first { it.source.key == "screenshot" }.rhythm.rhythm)
        assertEquals(1, r.problems.size)
    }

    @Test fun capturesStillInTheInboxMeanNoQuietVerdict() {
        val (f, _) = fixture()
        val r = HealthCheck(f.store).report(SystemSignals(inboxWaiting = 3))
        assertTrue(r.ok)
        assertTrue(r.checking)
    }

    @Test fun aStoppedListenerComesFirstAndExplainsTheQuietApps() {
        val (f, _) = fixture()
        val r = HealthCheck(f.store).report(SystemSignals(listener = ListenerSignal(connected = false, accessGranted = true)))
        assertEquals(listOf<HealthProblem>(HealthProblem.ListenerStopped("notification")), r.problems)
        assertEquals(HealthFix.RECONNECT_LISTENER, r.headline!!.fix)
        // connected: back to the quiet app
        assertIs<HealthProblem.Quiet>(HealthCheck(f.store).report(SystemSignals(listener = ListenerSignal(connected = true, accessGranted = true))).headline)
    }

    @Test fun aLostPermissionComesBeforeEverythingElse() {
        val (f, _) = fixture()
        val r = HealthCheck(f.store).report(
            SystemSignals(
                accessMissing = setOf("notification", "screenshot"),
                listener = ListenerSignal(connected = false, accessGranted = false),
                jobs = listOf(JobSignal("screenshots", "screenshot", required = true, pending = false, lostAt = null, lastRunAt = null, workSince = null)),
            ),
        )
        // the access explains the listener, the job and the silence: two lines, one per source, nothing else
        assertEquals(listOf<HealthProblem>(HealthProblem.AccessLost("notification", "notification"), HealthProblem.AccessLost("screenshot", "screenshot")), r.problems)
        assertEquals(HealthFix.SOURCE_ACCESS, r.headline!!.fix)
        // a permission of a source that is off is nobody's business
        f.store.consents.set("screenshot", false)
        assertFalse(HealthCheck(f.store).report(SystemSignals(accessMissing = setOf("screenshot"))).problems.any { it is HealthProblem.AccessLost })
    }

    @Test fun forgettingTheItemsTakesThemOutOfTheHistory() {
        val (f, ids) = fixture()
        assertEquals(21 * 13, HealthCheck(f.store).report(SystemSignals()).sources.first { it.source.app == "com.example.chat" }.rhythm.captures)
        f.store.forgetter.forgetItems(ids)
        // the report is made from the items each time; of the forgotten ones it keeps only the time of the latest capture it saw
        // (no content), so the source is learning again rather than "quiet"
        val after = HealthCheck(f.store).report(SystemSignals())
        val chat = after.sources.first { it.source.app == "com.example.chat" }
        assertEquals(Rhythm.LEARNING, chat.rhythm.rhythm)
        assertEquals(0, chat.rhythm.captures)
        assertTrue(after.ok)
        // forgetting the whole source switches it off: it is not watched at all any more
        f.store.forgetter.forgetSource(CaptureSource.NOTIFICATION)
        assertFalse(HealthCheck(f.store).watched().any { it.source == "notification" })
    }

    @Test fun forgettingTheNewestItemsIsNotASilence() {
        val (f, _) = fixture()
        val today = (9..14).map { h -> f.note("today $h", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, createdAt = f.at(2026, 12, 4, h), app = "com.example.chat") }
        val before = HealthCheck(f.store).report(SystemSignals())
        val chat = before.sources.first { it.source.app == "com.example.chat" }.rhythm
        assertEquals(Rhythm.NORMAL, chat.rhythm)
        assertEquals(f.at(2026, 12, 4, 14), chat.lastAt)
        assertEquals(chat.lastAt, HealthMarks.read(f.store.db, HealthMarks.SEEN)["notification:com.example.chat"])
        f.store.forgetter.forgetItems(today)
        // the forget is not a silence since 21:00 yesterday, and the time of the forgotten capture is not kept: the mark is the forget's
        val after = HealthCheck(f.store).report(SystemSignals())
        assertTrue(after.ok)
        assertEquals(f.clock, HealthMarks.read(f.store.db, HealthMarks.SEEN)["notification:com.example.chat"])
        assertEquals(f.clock, after.sources.first { it.source.app == "com.example.chat" }.rhythm.lastAt)
        // without that time it would have been one
        HealthMarks.forget(f.store.db, null)
        assertIs<HealthProblem.Quiet>(HealthCheck(f.store).report(SystemSignals()).headline)
    }

    @Test fun aCaptureForgottenBeforeAnyReportIsNotASilenceEither() {
        val (f, _) = fixture()
        // no report has run: a notification comes at 14:00 and is forgotten at 15:00
        val id = f.note("today", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, createdAt = f.at(2026, 12, 4, 14), app = "com.example.chat")
        f.store.forgetter.forgetItem(id)
        assertEquals(f.clock, HealthMarks.read(f.store.db, HealthMarks.SEEN)["notification:com.example.chat"])
        assertTrue(HealthCheck(f.store).report(SystemSignals()).ok)
        // forgetting an older capture, while newer ones of the app stay, changes nothing
        f.clock = f.at(2026, 12, 4, 16)
        val old = f.store.db.query("SELECT id FROM items WHERE app = 'com.example.chat' ORDER BY created_at LIMIT 1") { it.getString(0) }.single()
        f.store.forgetter.forgetItem(old)
        assertEquals(f.at(2026, 12, 4, 15), HealthMarks.read(f.store.db, HealthMarks.SEEN)["notification:com.example.chat"])
        // and a typed note is no watched source: no mark for it
        f.store.forgetter.forgetItem(f.note("a typed note"))
        assertEquals(setOf("notification:com.example.chat"), HealthMarks.read(f.store.db, HealthMarks.SEEN).keys)
    }

    @Test fun aSourceSilentForWeeksComesAfterOneThatStoppedLately() {
        val now = 100 * day
        val w = listOf(
            WatchedSource("notification:com.example.old", "notification", "com.example.old", 0),
            WatchedSource("notification:com.example.chat", "notification", "com.example.chat", 60 * day),
        )
        val chat = (60 until 99).flatMap { d -> (9..21).map { h -> d * day + h * hour } }
        val r = HealthCheck.build(w, mapOf("notification:com.example.chat" to chat), SystemSignals(), now + 15 * hour, java.time.ZoneOffset.UTC)
        assertEquals(listOf("notification:com.example.chat", "notification:com.example.old"), r.problems.map { it.key })
        assertEquals(Rhythm.SILENT_LONG, (r.problems[1] as HealthProblem.Quiet).rhythm.rhythm)
    }

    @Test fun forgettingASourceOrEverythingRemovesTheKeptTimes() {
        val (f, _) = fixture()
        val q = assertIs<HealthProblem.Quiet>(HealthCheck(f.store).report(SystemSignals()).headline)
        HealthCheck(f.store).markNormal(q)
        f.store.forgetter.forgetItem(f.note("a typed note", createdAt = f.at(2026, 12, 4, 14)))
        assertEquals(setOf("notification:com.example.chat"), HealthMarks.read(f.store.db, HealthMarks.SEEN).keys)
        assertEquals(setOf("notification:com.example.chat"), HealthMarks.read(f.store.db, HealthMarks.OK).keys)
        f.store.forgetter.forgetSource(CaptureSource.NOTIFICATION)
        val left = f.store.db.query("SELECT key FROM meta WHERE key LIKE 'health%'") { it.getString(0) }
        assertEquals(emptyList(), left, "nothing of the forgotten source is left, not even its key")
        // and everything: the screenshot source's mark goes too
        HealthMarks.write(f.store.db, HealthMarks.SEEN, "screenshot", f.at(2026, 12, 4, 10))
        f.store.forgetter.forgetAll()
        assertEquals(emptyList(), f.store.db.query("SELECT key FROM meta WHERE key LIKE 'health%'") { it.getString(0) })
    }

    @Test fun thatsNormalHoldsUntilTheNextCapture() {
        val (f, _) = fixture()
        val q = assertIs<HealthProblem.Quiet>(HealthCheck(f.store).report(SystemSignals()).headline)
        HealthCheck(f.store).markNormal(q)
        assertTrue(HealthCheck(f.store).report(SystemSignals()).ok)
        f.clock = f.at(2026, 12, 7, 15) // still nothing, days later: the person's word still holds
        assertTrue(HealthCheck(f.store).report(SystemSignals()).ok)
        // something new came, then a long silence again: judged again
        f.note("monday", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, createdAt = f.at(2026, 12, 7, 9), app = "com.example.chat")
        f.clock = f.at(2026, 12, 7, 18)
        assertIs<HealthProblem.Quiet>(HealthCheck(f.store).report(SystemSignals()).headline)
    }

    @Test fun aSourceSilentForWeeksIsReported() {
        val w = listOf(WatchedSource("notification:com.example.chat", "notification", "com.example.chat", 0))
        val now = 100 * day
        val r = HealthCheck.build(w, emptyMap(), SystemSignals(), now, java.time.ZoneOffset.UTC)
        val q = assertIs<HealthProblem.Quiet>(r.headline)
        assertEquals(Rhythm.SILENT_LONG, q.rhythm.rhythm)
        // switched on three weeks ago and nothing yet: no verdict
        val young = HealthCheck.build(listOf(w[0].copy(enabledAt = now - 21 * day)), emptyMap(), SystemSignals(), now, java.time.ZoneOffset.UTC)
        assertTrue(young.ok)
        assertEquals(Rhythm.NOTHING_YET, young.sources[0].rhythm.rhythm)
        // "That's normal" with no capture at all
        assertTrue(HealthCheck.build(w, emptyMap(), SystemSignals(quietOk = mapOf(w[0].key to 0L)), now, java.time.ZoneOffset.UTC).ok)
    }

    @Test fun aHealthyScreenshotJobAccountsForTheSilence() {
        // screenshots every day at 10, 13, 16 and 19 for four weeks, then none for two days
        val w = listOf(WatchedSource("screenshot", "screenshot", null, 0))
        val times = (0 until 28).flatMap { d -> listOf(10, 13, 16, 19).map { d * day + it * hour } }
        val now = 30 * day + 15 * hour
        fun build(j: JobSignal?) = HealthCheck.build(w, mapOf("screenshot" to times), SystemSignals(jobs = listOfNotNull(j)), now, java.time.ZoneOffset.UTC)
        assertIs<HealthProblem.Quiet>(build(null).headline) // nothing known of the job: the silence is judged
        val healthy = JobSignal("screenshots", "screenshot", required = true, pending = true, lostAt = null, lastRunAt = 27 * day + 19 * hour, workSince = null)
        assertTrue(build(healthy).ok, "the job waits and no screenshot waits for it: none was taken")
    }

    @Test fun aRestartThatDidNotStartEngramIsReported() {
        val now = 1_000 * day
        val w = listOf(WatchedSource("screenshot", "screenshot", null, now - 2 * day))
        val job = JobSignal("screenshots", "screenshot", required = true, pending = true, lostAt = null, lastRunAt = now - hour, workSince = null)
        val r = HealthCheck.build(w, emptyMap(), SystemSignals(jobs = listOf(job), bootMissedSince = now - hour), now, java.time.ZoneOffset.UTC)
        assertEquals(listOf<HealthProblem>(HealthProblem.BootMissed("boot", now - hour)), r.problems)
        assertEquals(HealthFix.AUTO_LAUNCH, r.headline!!.fix)
        // nothing that needs the boot receiver is on: not a problem
        assertTrue(HealthCheck.build(w, emptyMap(), SystemSignals(jobs = listOf(job.copy(required = false)), bootMissedSince = now - hour), now, java.time.ZoneOffset.UTC).ok)
    }

    @Test fun jobs() {
        val now = 1_000 * day
        val w = listOf(WatchedSource("screenshot", "screenshot", null, now - 2 * day))
        fun problems(j: JobSignal) = HealthCheck.build(w, emptyMap(), SystemSignals(jobs = listOf(j)), now, java.time.ZoneOffset.UTC).problems
        val fine = JobSignal("screenshots", "screenshot", required = true, pending = true, lostAt = null, lastRunAt = now - hour, workSince = null)
        assertTrue(problems(fine).isEmpty())
        // missing: dropped by the phone
        assertEquals(listOf<HealthProblem>(HealthProblem.JobStopped("screenshot", "screenshots", now, overdue = false)), problems(fine.copy(pending = false)))
        // found missing this morning and armed again: still a sign, for a day, until the job has run again
        assertEquals(1, problems(fine.copy(lostAt = now - 2 * hour, lastRunAt = now - 3 * hour)).size)
        assertTrue(problems(fine.copy(lostAt = now - 2 * hour, lastRunAt = now - hour)).isEmpty())
        assertTrue(problems(fine.copy(lostAt = now - 2 * day, lastRunAt = now - 3 * day)).isEmpty())
        // a screenshot newer than the last run, waiting for an hour: overdue
        val overdue = problems(fine.copy(workSince = now - hour, lastRunAt = now - 3 * hour))
        assertEquals(listOf<HealthProblem>(HealthProblem.JobStopped("screenshot", "screenshots", now - hour, overdue = true)), overdue)
        // taken five minutes after the last run and waiting for two hours: overdue too (the grace is counted once)
        val late = problems(fine.copy(workSince = now - 2 * hour, lastRunAt = now - 2 * hour - 5 * 60_000L))
        assertEquals(listOf<HealthProblem>(HealthProblem.JobStopped("screenshot", "screenshots", now - 2 * hour, overdue = true)), late)
        // waiting for five minutes: Android batches content triggers, give it time
        assertTrue(problems(fine.copy(workSince = now - 5 * 60_000L, lastRunAt = now - 3 * hour)).isEmpty())
        // a job whose source is off is not required
        assertTrue(problems(fine.copy(required = false, pending = false)).isEmpty())
    }
}
