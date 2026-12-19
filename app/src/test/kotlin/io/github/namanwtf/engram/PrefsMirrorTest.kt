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

    // D372: the three-way AI choice becomes "Use Atom's AI"

    @Test fun atomsAiIsOnForANewInstall() {
        assertEquals(true, AppPrefs.AI_USE_DEFAULT)
        assertEquals(true, AppPrefs.aiUseFrom(stored = null, oldMode = null))
    }

    @Test fun theOldOnDeviceAndCloudChoicesBothBecomeOn() {
        // the cloud is gone: a person who chose it gets the on-device switch on, never a cloud request
        assertEquals(true, AppPrefs.aiUseFrom(stored = null, oldMode = "on_device"))
        assertEquals(true, AppPrefs.aiUseFrom(stored = null, oldMode = "cloud"))
        assertEquals(true, AppPrefs.aiUseFrom(stored = null, oldMode = "something new"))
    }

    @Test fun anOffThePersonChoseStaysOff() {
        // "off" was written only when the person switched AI off after having it on; nothing stored means they never chose
        assertEquals(false, AppPrefs.aiUseFrom(stored = null, oldMode = "off"))
    }

    @Test fun theNewSwitchWinsOverTheOldMode() {
        assertEquals(false, AppPrefs.aiUseFrom(stored = false, oldMode = "cloud"))
        assertEquals(true, AppPrefs.aiUseFrom(stored = true, oldMode = "off"))
    }
}
