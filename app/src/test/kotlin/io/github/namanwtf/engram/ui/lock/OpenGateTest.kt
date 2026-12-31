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
     * The setting reaches nothing but the open gate and the checks that stand in for it. The vault, its key and the backup words do not
     * read it (encryption at rest is the same either way); the backup words, export and restore keep their own fresh check; locking
     * after Engram is left, or the screen turns off, does not read it. And with it off, the three changes that give lasting access ask
     * "confirm it's you" first: Allow on another app's approval, turning a refused app back on, and online AI on.
     */
    @Test fun itGovernsOnlyTheOpenGate() {
        val src = File("src/main/kotlin/io/github/namanwtf/engram")
        val code = src.walk().filter { it.isFile && it.name.endsWith(".kt") }.associate { it.relativeTo(src).path to it.readText() }
        val readers = code.filter { (_, text) -> "asktounlock" in text.lowercase() || "ask_to_unlock" in text }.keys.sorted()
        assertEquals(
            listOf(
                "AppPrefs.kt", "ui/lock/OpenGate.kt", "ui/privacy/LockSection.kt",
                "ui/privacy/PrivacyActions.kt", "ui/privacy/PrivacyPages.kt", "ui/state/LockModel.kt", "ui/state/LockSettingsStore.kt",
                "ui/state/PrivacyModel.kt",
            ),
            readers,
        )
        // the fresh checks are still there, untouched by the setting
        assertTrue("auth.checkOwner(" in code.getValue("ui/settings/BackupScreen.kt"), "the backup words")
        assertEquals(2, Regex("auth[.]checkOwner[(]").findAll(code.getValue("ui/privacy/ExportSection.kt")).count(), "export and restore")
        assertTrue("onUnlock = { gated.auth?.authenticate(title, subtitle) }" in code.getValue("link/LinkApprovalActivity.kt"), "the approval of another app, while locked")
        // the Keystore key wraps the master key whatever the setting
        assertTrue("keystore.wrap(master)" in code.getValue("vault/Vault.kt"))
        // the lock screen asks its model (LockModelTest)
        val lock = code.getValue("ui/lock/LockScreen.kt")
        assertTrue("if (model.start(availability) == LockStart.PROMPT) ask()" in lock)
        assertTrue("onUnlock = { if (model.tap()) ask() }" in lock)
        // the three changes that give lasting access go through the gate (OwnerGateTest), and nowhere else
        val link = code.getValue("link/LinkApprovalActivity.kt")
        assertTrue("onAllow = { gate.run { answer(pkg, certs, dataClass, allow = true) } }" in link)
        assertTrue("covered = { allowCovered(openedThroughACheck(app.checkedSession), checkedHere) }" in link)
        assertTrue("if (!failed) { checkedHere = true; app.checkedSession.openedViaCheck() }" in link)
        // a gate's default is a checked opening of this session, never what the switch says now (OwnerGateTest, LockModelTest)
        val gates = code.getValue("ui/lock/OwnerGate.kt")
        assertTrue("rememberUpdatedState(covered ?: { openedThroughACheck(app?.checkedSession) })" in gates)
        assertTrue("router.prompt = auth" in gates)
        assertTrue("askToUnlock" !in gates.substringAfter("fun openedThroughACheck"), "the gates never read the switch")
        assertTrue("rememberOwnerGate(stringResource(R.string.grant_prompt_title))\n" in code.getValue("ui/privacy/LinkSection.kt"), "the default")
        assertTrue("rememberOwnerGate(stringResource(R.string.grant_prompt_title))\n" in code.getValue("ui/settings/AiReadingScreen.kt"), "the default")
        // only an opening through a check counts: the prompt's yes, or going on with no screen lock (D20)
        assertTrue("AuthOutcome.Success -> model.unlock(checked = true)" in lock)
        assertTrue("NO_SCREEN_LOCK) model.unlock(checked = true) }" in lock)
        assertEquals(2, Regex("checked = true").findAll(lock).count())
        val model = code.getValue("ui/state/LockModel.kt")
        assertTrue("try { openVault(); if (checked) openedViaCheck(); UnlockProblem.NONE }" in model)
        assertTrue("checked = true" !in model, "the model opens by itself only unchecked")
        val access = code.getValue("ui/privacy/LinkSection.kt")
        assertTrue("gate.grant(on) { actions.setLinkClass(app.packageName, c.dataClass, it) }" in access)
        assertTrue("gate.grant(on, aiActions::setAllowCloud)" in access)
        assertTrue("onAllowCloud = { on -> gate.grant(on, ai::setAllowCloud) }" in code.getValue("ui/settings/AiReadingScreen.kt"))
        assertTrue("rememberOwnerGate(stringResource(R.string.lock_ask_off_prompt), covered = { false })" in code.getValue("ui/privacy/LockSection.kt"))
        // Android's biometric prompt answers only the last one made in an activity: a screen makes one, shared by its gate and its
        // own use (the approval screen's unlock, through rememberGatedAuth)
        assertTrue("rememberDeviceAuth(" !in link)
        val makers = Regex("remember(DeviceAuth|OwnerGate|GatedAuth)[(]")
        for ((path, text) in code) {
            if (path == "ui/lock/OwnerGate.kt" || path == "ui/lock/DeviceAuth.kt") continue
            assertTrue(makers.findAll(text).count() <= 1, "$path makes one prompt at most")
        }
        val ui = code.filterKeys { it.startsWith("ui/") || it.startsWith("link/") }
        val callers = { call: String -> ui.filter { (_, text) -> call in text }.keys.sorted() }
        assertEquals(listOf("ui/privacy/LinkSection.kt", "ui/privacy/PrivacyActions.kt", "ui/state/PrivacyModel.kt"), callers("setLinkClass("))
        // a grant happens on the approval screen, and in PrivacyModel.setLinkClass, whose only caller on screen is gated above
        assertEquals(listOf("link/LinkApprovalActivity.kt", "ui/state/PrivacyModel.kt"), callers(".grant(pkg, cert, dataClass)"))
        assertEquals(listOf("ui/privacy/LinkSection.kt", "ui/privacy/PrivacyPages.kt", "ui/settings/AiReadingScreen.kt", "ui/shell/ShellContent.kt", "ui/state/AiModel.kt"), callers("setAllowCloud"))
        // the reminder opt-in (D475) turns online AI on through the owner gate, the same bar as the Settings toggle — never ungated
        val nudgeShell = code.getValue("ui/shell/ShellContent.kt")
        assertTrue("rememberOwnerGate(stringResource(R.string.grant_prompt_title))" in nudgeShell, "the reminder opt-in's gate is an owner gate")
        assertTrue("cloudGate.grant(true) { on -> models.ai.setAllowCloud(on)" in nudgeShell, "the reminder opt-in flips online AI only through that gate")
    }
}
