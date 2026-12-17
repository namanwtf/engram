package io.github.namanwtf.engram

import kotlin.test.Test
import kotlin.test.assertEquals

/** The plain copy of the per-app switches keeps only apps that are switched on: no package name of an app that was switched off. */
class PrefsMirrorTest {
    @Test fun onlyEnabledAppsAreWrittenAndStaleOnesRemoved() {
        val stored = setOf("src_notification", "src_notification:com.chat", "src_notification:com.old", "src_share", "lock_delay_ms")
        val (remove, put) = AppPrefs.scopedPlan(stored, "notification:", setOf("notification:com.chat", "notification:com.new"))
        assertEquals(setOf("src_notification:com.old"), remove)
        assertEquals(setOf("src_notification:com.chat", "src_notification:com.new"), put)
    }

    @Test fun forgettingTheSourceLeavesNoAppBehind() {
        val stored = setOf("src_notification", "src_notification:com.chat", "src_notification:com.bank")
        val (remove, put) = AppPrefs.scopedPlan(stored, "notification:", emptySet())
        assertEquals(setOf("src_notification:com.chat", "src_notification:com.bank"), remove)
        assertEquals(emptySet(), put)
    }

    // D261: hiding Engram in screenshots is off unless the person turned it on

    @Test fun hidingIsOffForANewInstall() {
        assertEquals(false, AppPrefs.HIDE_DEFAULT)
        assertEquals(false, AppPrefs.hideFrom(null))
    }

    @Test fun anInstallThatNeverUsedTheSwitchFollowsTheNewDefault() {
        // the value was only ever written by the switch, so nothing stored means the person never chose: off now, as for a new install
        assertEquals(false, AppPrefs.hideFrom(stored = null))
    }

    @Test fun aChoiceThePersonMadeIsKept() {
        assertEquals(true, AppPrefs.hideFrom(stored = true))
        assertEquals(false, AppPrefs.hideFrom(stored = false))
    }
}
