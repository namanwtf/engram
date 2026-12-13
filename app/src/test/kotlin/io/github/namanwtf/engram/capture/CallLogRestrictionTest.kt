package io.github.namanwtf.engram.capture

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Blocked by restricted settings" is said only when it is detected, never for every "don't ask again". */
class CallLogRestrictionTest {
    private val file = NotificationRules.PACKAGE_SOURCE_LOCAL_FILE
    private val allowed = 0 // AppOpsManager.MODE_ALLOWED
    private val errored = 2 // AppOpsManager.MODE_ERRORED

    @Test fun detectedOnlyForAFileInstallOnThirteenWithTheOpHeldBack() {
        assertTrue(CallLogRestriction.detected(33, file, errored))
        assertTrue(CallLogRestriction.detected(34, NotificationRules.PACKAGE_SOURCE_DOWNLOADED_FILE, 1))
    }

    @Test fun notDetectedOtherwise() {
        assertFalse(CallLogRestriction.detected(33, file, allowed)) // "Allow restricted settings" was chosen: a refusal is a refusal
        assertFalse(CallLogRestriction.detected(33, file, null)) // Android does not say: not guessed
        assertFalse(CallLogRestriction.detected(32, file, errored)) // no restricted settings before Android 13
        assertFalse(CallLogRestriction.detected(33, 2, errored)) // installed by a store
        assertFalse(CallLogRestriction.detected(33, null, errored))
    }
}
