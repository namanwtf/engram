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
    val item = ItemModel(controller, scope)
    /** The Memory screen (D419): its lists, its own search and the backup card. */
    val memory = MemoryModel(controller, scope)
    /** The Home screen (D445, the start screen): the People, To-dos, Recent and On-this-day cards, each read only when Home opens. */
    val home = HomeModel(controller, scope)
    /** The People screen (D445): everyone the notes mention, read only when that screen opens. */
    val people = PeopleModel(controller, scope)
    /** The note web (#28, D453): the notes the person linked, laid out, read only while the graph screen is on. */
    val graph = GraphModel(controller, scope)
    val privacy = PrivacyModel(controller, scope)
    /** Look settings (D446): the "Translucent bars" switch, read by the shell to turn the glass blur on or off. */
    val appearance = AppearanceStore(controller.prefs)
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
     * A name tapped on a note or a capture (D340): Memory's search for it, as if typed. [ShellContent] then shows Memory, where the
     * search is.
     */
    fun searchFor(name: String) {
        val q = name.trim()
        if (q.isEmpty()) return
        memory.search.query = q
        ai.queryChanged(q)
    }

    /** Pictures for the lists and the item screen, decoded from the encrypted files when shown; nothing is cached on disk. */
    val pictures = PictureLoader { id, max -> item.picture(id, max) }
}
