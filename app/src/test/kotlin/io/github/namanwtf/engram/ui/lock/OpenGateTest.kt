package io.github.namanwtf.engram.ui.lock

import io.github.namanwtf.engram.AppPrefs
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * "Ask to unlock Engram" (D436): off by default, the lock screen opens the memory without a prompt; on, it asks as before; it governs
 * only that gate.
 */
class OpenGateTest {
    private val both = AuthAvailability.entries

    @Test fun byDefaultOpeningAsksNothing() {
        assertFalse(AppPrefs.ASK_TO_UNLOCK_DEFAULT)
        for (a in both) assertEquals(LockStart.OPEN, lockStart(AppPrefs.ASK_TO_UNLOCK_DEFAULT, firstTime = true, availability = a), a.name)
    }

    @Test fun turnedOnOpeningAsks() {
        assertEquals(LockStart.PROMPT, lockStart(askToUnlock = true, firstTime = true, availability = AuthAvailability.READY))
        // no screen lock at all (D20): nobody to ask, the grey "Continue without a lock check" waits for a tap
        assertEquals(LockStart.WAIT, lockStart(askToUnlock = true, firstTime = true, availability = AuthAvailability.NO_SCREEN_LOCK))
    }

    @Test fun onlyTheFirstTimeByItself() {
        // after a refusal or a failure the screen waits for a tap, on or off
        for (ask in listOf(false, true)) for (a in both) assertEquals(LockStart.WAIT, lockStart(ask, firstTime = false, availability = a))
    }

    @Test fun turningItOffChecksThePersonFirst() {
        val set = mutableListOf<Boolean>()
        var checks = 0
        changeAskToUnlock(true, check = { checks++ }, set = { set += it })
        assertEquals(listOf(true), set, "on: at once")
        assertEquals(0, checks)
        changeAskToUnlock(false, check = { checks++ }, set = { set += it })
        assertEquals(1, checks)
        assertEquals(listOf(true), set, "off: nothing until the check passes")
        changeAskToUnlock(false, check = { proceed -> proceed() }, set = { set += it })
        assertEquals(listOf(true, false), set)
    }

    /**
     * The setting reaches nothing but the open gate. The vault, its key and the backup words do not read it (encryption at rest is the
     * same either way); the backup words, export, restore and the approval of another app keep their own fresh check; locking after
     * Engram is left, or the screen turns off, does not read it.
     */
    @Test fun itGovernsOnlyTheOpenGate() {
        val src = File("src/main/kotlin/io/github/namanwtf/engram")
        val code = src.walk().filter { it.isFile && it.name.endsWith(".kt") }.associate { it.relativeTo(src).path to it.readText() }
        val readers = code.filter { (_, text) -> "asktounlock" in text.lowercase() || "ask_to_unlock" in text }.keys.sorted()
        assertEquals(
            listOf("AppPrefs.kt", "ui/lock/LockScreen.kt", "ui/lock/OpenGate.kt", "ui/privacy/LockSection.kt", "ui/privacy/PrivacyActions.kt", "ui/privacy/PrivacyPages.kt", "ui/state/PrivacyModel.kt"),
            readers,
        )
        // the fresh checks are still there, untouched by the setting
        assertTrue("auth.checkOwner(" in code.getValue("ui/settings/BackupScreen.kt"), "the backup words")
        assertEquals(2, Regex("auth[.]checkOwner[(]").findAll(code.getValue("ui/privacy/ExportSection.kt")).count(), "export and restore")
        assertTrue("auth.authenticate(" in code.getValue("link/LinkApprovalActivity.kt"), "the approval of another app, while locked")
        // the Keystore key wraps the master key whatever the setting
        assertTrue("keystore.wrap(master)" in code.getValue("vault/Vault.kt"))
        // the lock screen: off opens, on asks
        val lock = code.getValue("ui/lock/LockScreen.kt")
        assertTrue("LockStart.OPEN -> model.unlock()" in lock)
        assertTrue("LockStart.PROMPT -> ask()" in lock)
        assertTrue("onUnlock = { if (askToUnlock) ask() else model.unlock() }" in lock)
    }
}
