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
}
