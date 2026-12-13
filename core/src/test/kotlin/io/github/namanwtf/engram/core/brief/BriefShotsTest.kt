package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.shots.ShotsFixture
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Part 8's screenshot lines in the briefs: the backlog waiting five days (morning) and the old images that can go (night). */
class BriefShotsTest {
    private val s = ShotsFixture()

    private fun brief(kind: BriefKind, local: Boolean = false): Brief {
        val feeds = BriefFeeds(OpenLoopsFeed(s.store), backlog = ShotsBacklog(s.store), oldShots = OldShots(s.store))
        val date = Instant.ofEpochMilli(s.now).atZone(s.f.zone).toLocalDate()
        return BriefAssembler(s.store, feeds).assemble(kind, BriefContext(s.now, s.f.zone, date, includeLocal = local))
    }

    @Test fun theMorningSaysWhenScreenshotsWaitedFiveDaysAndTheNightCountsOldImages() {
        assertTrue(brief(BriefKind.MORNING).of(LineKind.SCREENSHOTS_WAITING).isEmpty())
        assertTrue(brief(BriefKind.NIGHT).of(LineKind.OLD_SCREENSHOTS).isEmpty())
        s.shot(2.0, text = null) // waits, but not five days yet
        assertTrue(brief(BriefKind.MORNING).of(LineKind.SCREENSHOTS_WAITING).isEmpty())
        s.shot(6.0, text = null)
        val waiting = brief(BriefKind.MORNING).of(LineKind.SCREENSHOTS_WAITING).single()
        assertEquals(2, waiting.count)
        assertEquals(LineRef.Page(Pages.SCREENSHOTS), waiting.ref)
        s.shot(40.0, "a meme, nothing to do")
        s.shot(45.0, "")
        val old = brief(BriefKind.NIGHT).of(LineKind.OLD_SCREENSHOTS).single()
        assertEquals(2, old.count)
        assertEquals(LineRef.Page(Pages.OLD_SCREENSHOTS), old.ref)
        assertEquals("2 old screenshots can go", BriefWords.line(old, BriefPhrases.English, s.now, s.f.zone))
        val part = DigestPolicy.part(brief(BriefKind.NIGHT), BriefMode.COUNTS, BriefPhrases.English, s.f.zone, s.now)
        assertEquals(2, part.counts[DigestCounts.OLD_SCREENSHOTS])
    }

    @Test fun theCountStopsAtAHundredAndSaysSo() {
        assertEquals("100+ old screenshots can go", BriefPhrases.English.oldScreenshots(OLD_SHOTS_CAP))
        assertEquals("100+ old screenshots can go", BriefPhrases.English.count(DigestCounts.OLD_SCREENSHOTS, OLD_SHOTS_CAP))
        assertEquals("99 old screenshots can go", BriefPhrases.English.oldScreenshots(99))
        repeat(3) { s.shot(40.0 + it, "old $it") }
        assertEquals(3, OldShots(s.store).count(s.now))
    }
}
