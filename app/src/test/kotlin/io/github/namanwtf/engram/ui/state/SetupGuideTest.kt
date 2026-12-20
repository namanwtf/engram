package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.setup.MakerSettings
import io.github.namanwtf.engram.ui.setup.MakerText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Keep Engram running" (D416): what keeps Engram running in the background, and notifications only while a brief cannot reach the person. */
class SetupGuideTest {
    private fun status(steps: List<SetupStep>, id: StepId) = steps.single { it.id == id }.status

    @Test fun onlyWhatKeepsEngramRunningIsLeft() {
        val steps = SetupGuide.steps(SetupFacts())
        assertEquals(listOf(StepId.BATTERY, StepId.MAKER), steps.map { it.id }, "no sources, models, backup, screen lock or words: they have their own pages")
        assertEquals(StepStatus.NOT_POSSIBLE, status(steps, StepId.BATTERY), "no answer from Android: not offered")
        assertEquals(StepStatus.DONE, status(steps, StepId.MAKER), "a maker that adds nothing of its own")
    }

    @Test fun batteryAndMakerFollowTheirAnswers() {
        val f = SetupFacts(batteryIgnored = false, makerId = "honor")
        assertEquals(StepStatus.NEEDED, status(SetupGuide.steps(f), StepId.BATTERY))
        assertEquals(StepStatus.NEEDED, status(SetupGuide.steps(f), StepId.MAKER))
        val done = SetupGuide.steps(f.copy(batteryIgnored = true, makerDone = true))
        assertTrue(done.all { it.status == StepStatus.DONE })
    }

    @Test fun notificationsAreARowOnlyWhileABriefCannotReachThePerson() {
        assertTrue(SetupGuide.steps(SetupFacts(notifyWanted = false, canNotify = false)).none { it.id == StepId.NOTIFICATIONS }, "nothing that posts is on")
        assertTrue(SetupGuide.steps(SetupFacts(notifyWanted = true, canNotify = true)).none { it.id == StepId.NOTIFICATIONS }, "nothing is broken")
        val blocked = SetupGuide.steps(SetupFacts(notifyWanted = true, canNotify = false))
        assertEquals(StepId.NOTIFICATIONS, blocked.first().id)
        assertEquals(StepStatus.NEEDED, blocked.first().status)
    }

    @Test fun everyMakerInTheTableHasItsWords() {
        for (m in MakerSettings.table) {
            val words = assertNotNull(MakerText.of(m.id), "maker ${m.id} needs maker_${m.id}_name and maker_${m.id}_steps")
            assertTrue(words.first != 0 && words.second != 0)
        }
        assertEquals(MakerSettings.table.size, MakerSettings.table.mapNotNull { MakerText.of(it.id) }.toSet().size, "two makers share their words")
        assertNull(MakerText.of("unknown"))
    }
}
