package io.github.namanwtf.engram.shots

import io.github.namanwtf.engram.core.shots.PreviewResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** D192: a screenshot is marked "no preview possible" only for a real decode failure that was recorded; anything else is retried. */
class ShotPreviewWorkTest {
    private val made = PreviewResult.Made("image/webp", ByteArray(10))

    @Test fun aMadePreviewThatIsStoredIsMade() {
        assertEquals(ShotPreviewWork.Done.MADE, ShotPreviewWork.outcome(made) { true })
    }

    @Test fun anUndecodablePictureIsRecordedAsSuch() {
        var recorded: PreviewResult? = null
        assertEquals(ShotPreviewWork.Done.UNDECODABLE, ShotPreviewWork.outcome(PreviewResult.Undecodable) { recorded = it; true })
        assertEquals(PreviewResult.Undecodable, recorded)
    }

    @Test fun anythingThatMayPassIsRetriedAndNothingIsRecorded() {
        var asked = false
        assertEquals(ShotPreviewWork.Done.RETRY_LATER, ShotPreviewWork.outcome(PreviewResult.RetryLater("memory")) { asked = true; true })
        assertFalse(asked, "a passing failure is never stored")
        // the store failed or the session changed: tried again later, whatever the picture was
        assertEquals(ShotPreviewWork.Done.RETRY_LATER, ShotPreviewWork.outcome(made) { false })
        assertEquals(ShotPreviewWork.Done.RETRY_LATER, ShotPreviewWork.outcome(PreviewResult.Undecodable) { false })
    }
}
