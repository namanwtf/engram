package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.ai.AtomDigests
import io.github.namanwtf.engram.ai.DigestQueue
import io.github.namanwtf.engram.link.AiClient
import io.github.namanwtf.engram.ui.common.PictureLoader
import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine

/** Everything the signed-in screens read and do. Created at unlock, cancelled and dropped at lock. */
class SessionModels(val controller: AppController, val scope: CoroutineScope) {
    val capture = CaptureModel(controller, scope)
    val home = HomeModel(controller, scope)
    val search = SearchModel(controller, scope)
    val item = ItemModel(controller, scope)
    /** The new Memory screen (D419), built beside Home: its lists and its own search. */
    val memory = MemoryModel(controller, scope)
    val privacy = PrivacyModel(controller, scope)
    val export = ExportModel(controller, scope)
    val backup = BackupModel(controller, scope)
    /** Automatic backup into the folder the person picked (D130). */
    val autoBackup = AutoBackupModel(controller, scope)
    /** "Use Atom's AI" (D370 to D373): the switch, the status, and the requests made with a tap. */
    val ai = AiModel(controller, scope)
    /**
     * Atom's digests of captures (D390, D391): asked for only while Engram is open, unlocked and in the foreground with the switch on,
     * at most twenty each time it is opened, and stopped the moment any of that ends.
     */
    val digests = DigestQueue(
        scope,
        active = combine(controller.app.foreground, controller.vaultState, ai.settings) { fg, v, s -> fg && v == VaultState.UNLOCKED && s.on },
        nudges = controller.version,
        worker = AtomDigests(controller, AiClient(controller.app)) { ai.settings.value },
        afterRun = { controller.changed(); ai.refreshSummaries() },
    )
    /** "Keep Engram running" and the health of the sources (D122, D417): computed when the memory changes, and on return to a screen. */
    val setup = SetupModel(controller, scope)
    /** Calls and places (D140 to D146): pauses, deletes, naming. */
    val local = CallsPlacesModel(controller, scope)
    /** "What matters to me" (D170 to D174): important people, goals, work and personal, and what the taps taught. */
    val matters = MattersModel(controller, scope)
    /** The morning brief and the night review (D160 to D169): the Brief screen, composed live, and the briefs' settings. */
    val brief = BriefModel(controller, scope)
    /** Settings, Extras (D300, D301): the briefs and What matters, each off until the person turns it on. */
    val extras = ExtrasModel(controller, scope)

    /** Screenshots (D190 to D192): the image setting, "Read now" for the ones that wait, and the review of old images. */
    val shots = ShotsModel(controller, scope)

    init {
        ai.useChanged = { on -> if (!on) digests.pause() }
        ai.cloudChanged = digests::restart
        setup.readScreenshots = shots::readNow
        setup.readScreenshotsAgain = shots::readAgain
        setup.leaveFailedScreenshots = shots::leaveFailed
    }

    /**
     * A name tapped on a capture (D340): Home's search for it, as if typed. [ShellContent] then shows Home, where the search is.
     */
    fun searchFor(name: String) {
        val q = name.trim()
        if (q.isEmpty()) return
        search.query = q
        ai.queryChanged(q)
    }

    /** Pictures for the lists and the item screen, decoded from the encrypted files when shown; nothing is cached on disk. */
    val pictures = PictureLoader { id, max -> item.picture(id, max) }
}
