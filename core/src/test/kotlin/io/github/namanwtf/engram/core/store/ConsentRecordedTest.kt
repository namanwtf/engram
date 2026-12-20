package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.model.CaptureSource
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A consent never recorded reads as its default; one switched on or off is recorded, so screenshots kept by default never override it (D415). */
class ConsentRecordedTest {
    @Test fun aChoiceOnOrOffIsRecordedAndADefaultIsNot() {
        val f = StoreFixture()
        val shots = CaptureSource.SCREENSHOT.wire
        assertFalse(f.store.consents.isSet(shots))
        assertFalse(f.store.consents.isEnabled(shots)) // off until switched on: the app switches it on once photo access is allowed
        f.store.consents.set(shots, false, "switched off")
        assertTrue(f.store.consents.isSet(shots))
        f.store.consents.set(shots, true)
        assertTrue(f.store.consents.isSet(shots))
        assertFalse(f.store.consents.isSet(CaptureSource.CALENDAR.wire))
    }

    @Test fun aNewMemoryKeepsWhatIsSharedAndWhatThePillCatchesFromTheStart() {
        // one-step setup (D416): share, the tiles and the capture pill, and notes typed in the app, work with no switch to flip;
        // what keeps things by itself waits for its access (screenshots: photo access, asked right after Start)
        val f = StoreFixture()
        for (s in listOf(CaptureSource.SHARE, CaptureSource.TILE, CaptureSource.MANUAL)) {
            assertTrue(f.store.consents.isEnabled(s.wire), "${s.wire} is on for a new memory")
            assertTrue(CaptureConsents.defaultFor(s.wire))
        }
        for (s in listOf(CaptureSource.SCREENSHOT, CaptureSource.NOTIFICATION, CaptureSource.CALENDAR)) assertFalse(f.store.consents.isEnabled(s.wire))
    }
}
