package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.setup.MakerSettings
import io.github.namanwtf.engram.ui.setup.MakerText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupGuideTest {
    private fun status(steps: List<SetupStep>, id: StepId, source: CaptureSource? = null) = steps.single { it.id == id && it.source == source }.status

    @Test fun aNewVaultNeedsTheFirstStepsAndBackupIsComing() {
        val steps = SetupGuide.steps(SetupFacts())
        assertEquals(
            listOf(StepId.CHOOSE_SOURCES, StepId.NOTIFICATIONS, StepId.BATTERY, StepId.MAKER, StepId.MODELS, StepId.BACKUP_FOLDER, StepId.SCREEN_LOCK, StepId.BACKUP_WORDS),
            steps.map { it.id },
        )
        assertEquals(StepStatus.NEEDED, status(steps, StepId.CHOOSE_SOURCES))
        assertEquals(StepStatus.NOT_POSSIBLE, status(steps, StepId.BATTERY), "no answer from Android: not offered")
        assertEquals(StepStatus.DONE, status(steps, StepId.MAKER), "a maker that adds nothing of its own")
        assertEquals(StepStatus.COMING, status(steps, StepId.BACKUP_FOLDER))
        assertFalse(SetupGuide.done(steps))
        assertEquals(2 to 7, SetupGuide.progress(steps), "the coming step is not counted")
    }

    @Test fun eachChosenSourceHasItsAccessStep() {
        val f = SetupFacts(
            sourcesOn = setOf(CaptureSource.SCREENSHOT, CaptureSource.NOTIFICATION, CaptureSource.MANUAL),
            accessGranted = setOf(CaptureSource.SCREENSHOT), restrictedPossible = true,
        )
        val steps = SetupGuide.steps(f)
        assertEquals(StepStatus.DONE, status(steps, StepId.CHOOSE_SOURCES))
        assertEquals(StepStatus.DONE, status(steps, StepId.SOURCE_ACCESS, CaptureSource.SCREENSHOT))
        val notif = steps.single { it.id == StepId.SOURCE_ACCESS && it.source == CaptureSource.NOTIFICATION }
        assertEquals(StepStatus.NEEDED, notif.status)
        assertTrue(notif.restrictedPossible, "notification access may be a restricted setting on a sideloaded app")
        assertFalse(steps.single { it.source == CaptureSource.SCREENSHOT }.restrictedPossible)
        assertEquals(StepStatus.NEEDED, status(steps, StepId.NOTIFICATION_APPS, CaptureSource.NOTIFICATION), "no app picked yet")
        assertTrue(steps.none { it.source == CaptureSource.CALENDAR || it.source == CaptureSource.MANUAL })
        assertTrue(SetupGuide.steps(f.copy(notificationApps = 3)).none { it.id == StepId.NOTIFICATION_APPS })
    }

    @Test fun everythingDoneHidesTheCard() {
        val f = SetupFacts(
            sourcesOn = setOf(CaptureSource.CALENDAR), accessGranted = setOf(CaptureSource.CALENDAR), canNotify = true, batteryIgnored = true,
            makerId = "honor", makerDone = true, models = ModelsReady.TOO_SMALL, screenLock = true, wordsSaved = true,
        )
        val steps = SetupGuide.steps(f)
        assertEquals(StepStatus.NOT_POSSIBLE, status(steps, StepId.MODELS))
        assertTrue(SetupGuide.done(steps))
        assertEquals(8 to 8, SetupGuide.progress(steps))
        assertFalse(setupCardShown(steps, snoozedUntil = 0, now = 1_000))
        val maker = SetupGuide.steps(f.copy(makerDone = false))
        assertEquals(StepStatus.NEEDED, status(maker, StepId.MAKER))
        assertTrue(setupCardShown(maker, snoozedUntil = 0, now = 1_000))
        assertEquals(StepStatus.DONE, status(SetupGuide.steps(f.copy(backupFolder = StepStatus.DONE)), StepId.BACKUP_FOLDER), "the hook for automatic backup")
    }

    @Test fun notNowHoldsForAWeek() {
        val steps = SetupGuide.steps(SetupFacts())
        val now = 1_000_000L
        assertFalse(setupCardShown(steps, snoozedUntil = now + SETUP_CARD_SNOOZE_MS, now = now))
        assertTrue(setupCardShown(steps, snoozedUntil = now + SETUP_CARD_SNOOZE_MS, now = now + SETUP_CARD_SNOOZE_MS))
        assertFalse(setupCardShown(emptyList(), snoozedUntil = 0, now = now), "nothing loaded yet: no card")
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
