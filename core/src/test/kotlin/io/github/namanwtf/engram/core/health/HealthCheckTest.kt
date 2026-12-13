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

    /** Notifications from one chat app every hour from 9 to 21 for 14 days, and screenshots now and then; switched on 15 days ago. */
    private fun fixture(): Pair<StoreFixture, List<String>> {
        val f = StoreFixture()
        val start = f.at(2026, 11, 20, 0)
        f.clock = start
        f.store.consents.set("notification", true)
        f.store.consents.set("notification:com.example.chat", true)
        f.store.consents.set("screenshot", true)
        f.store.consents.set("calendar", true)
        f.store.consents.set("calendar:3", true)
        val ids = ArrayList<String>()
        for (d in 0 until 14) for (h in 9..21) {
            ids += f.note("message $d $h", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, createdAt = start + d * day + h * hour, app = "com.example.chat")
        }
        f.clock = f.at(2026, 12, 4, 15) // the day after the last day: nothing since 21:00 yesterday
        return f to ids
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
        assertEquals(14 * 13, HealthCheck(f.store).report(SystemSignals()).sources.first { it.source.app == "com.example.chat" }.rhythm.captures)
        f.store.forgetter.forgetItems(ids)
        // the report is made from the items each time; nothing of the forgotten ones is kept anywhere for it
        val after = HealthCheck(f.store).report(SystemSignals())
        val chat = after.sources.first { it.source.app == "com.example.chat" }
        assertEquals(Rhythm.NOTHING_YET, chat.rhythm.rhythm)
        assertEquals(0, chat.rhythm.captures)
        assertTrue(after.ok)
        // forgetting the whole source switches it off: it is not watched at all any more
        f.store.forgetter.forgetSource(CaptureSource.NOTIFICATION)
        assertFalse(HealthCheck(f.store).watched().any { it.source == "notification" })
    }

    @Test fun jobs() {
        val now = 1_000 * day
        val w = listOf(WatchedSource("screenshot", "screenshot", null, 0))
        fun problems(j: JobSignal) = HealthCheck.build(w, emptyMap(), SystemSignals(jobs = listOf(j)), now, java.time.ZoneOffset.UTC).problems
        val fine = JobSignal("screenshots", "screenshot", required = true, pending = true, lostAt = null, lastRunAt = now - hour, workSince = null)
        assertTrue(problems(fine).isEmpty())
        // missing: dropped by the phone
        assertEquals(listOf<HealthProblem>(HealthProblem.JobStopped("screenshot", "screenshots", now, overdue = false)), problems(fine.copy(pending = false)))
        // found missing this morning and armed again: still a sign, for a day
        assertEquals(1, problems(fine.copy(lostAt = now - 2 * hour)).size)
        assertTrue(problems(fine.copy(lostAt = now - 2 * day)).isEmpty())
        // a screenshot newer than the last run, waiting for an hour: overdue
        val overdue = problems(fine.copy(workSince = now - hour, lastRunAt = now - 3 * hour))
        assertEquals(listOf<HealthProblem>(HealthProblem.JobStopped("screenshot", "screenshots", now - hour, overdue = true)), overdue)
        // waiting for five minutes: Android batches content triggers, give it time
        assertTrue(problems(fine.copy(workSince = now - 5 * 60_000L, lastRunAt = now - 3 * hour)).isEmpty())
        // a job whose source is off is not required
        assertTrue(problems(fine.copy(required = false, pending = false)).isEmpty())
    }
}
