package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.shots.ShotsFixture
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Part 8's screenshot line in the briefs: the backlog waiting five days (morning). Nothing offers to clear old screenshots (D416). */
class BriefShotsTest {
    private val s = ShotsFixture()

    private fun brief(kind: BriefKind, local: Boolean = false): Brief {
        val feeds = BriefFeeds(OpenLoopsFeed(s.store), backlog = ShotsBacklog(s.store))
        val date = Instant.ofEpochMilli(s.now).atZone(s.f.zone).toLocalDate()
        return BriefAssembler(s.store, feeds).assemble(kind, BriefContext(s.now, s.f.zone, date, includeLocal = local))
    }

    @Test fun theMorningSaysWhenScreenshotsWaitedFiveDays() {
        assertTrue(brief(BriefKind.MORNING).of(LineKind.SCREENSHOTS_WAITING).isEmpty())
        s.shot(2.0, text = null) // waits, but not five days yet
        assertTrue(brief(BriefKind.MORNING).of(LineKind.SCREENSHOTS_WAITING).isEmpty())
        s.shot(6.0, text = null)
        val waiting = brief(BriefKind.MORNING).of(LineKind.SCREENSHOTS_WAITING).single()
        assertEquals(2, waiting.count)
        assertEquals(LineRef.Page(Pages.SCREENSHOTS), waiting.ref)
        // old screenshots nothing keeps say nothing at night: no line, no count (D416)
        s.shot(40.0, "a meme, nothing to do")
        s.shot(45.0, "")
        val night = brief(BriefKind.NIGHT)
        assertTrue(night.lines.none { it.ref == LineRef.Page("old_screenshots") })
        val part = DigestPolicy.part(night, BriefMode.COUNTS, BriefPhrases.English, s.f.zone, s.now)
        assertTrue("old_screenshots" !in part.counts)
    }
}
