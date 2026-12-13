package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.capture.NotificationAccess
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.backup.BackupHealth
import io.github.namanwtf.engram.core.health.HealthCheck
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.HealthReport
import io.github.namanwtf.engram.core.health.JobSignal
import io.github.namanwtf.engram.core.health.SystemSignals
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.setup.MakerPageKind
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ocr.OcrRunner
import io.github.namanwtf.engram.remind.Reminders
import io.github.namanwtf.engram.setup.SystemScreens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What "Set up Engram" and the health line show. [labels]: the names the phone gives the apps in [health] (package to label), for the
 * screen only. [makerPages]: the kinds of maker page that resolve on this phone.
 */
data class SetupState(
    val loaded: Boolean = false,
    val steps: List<SetupStep> = emptyList(),
    val health: HealthReport? = null,
    val makerId: String? = null,
    val makerPages: Set<MakerPageKind> = emptySet(),
    val batteryAsked: Boolean = false,
    /** Some models are imported, not all. */
    val modelsSome: Boolean = false,
    val cardShown: Boolean = false,
    val labels: Map<String, String> = emptyMap(),
    /** Whole days since the last automatic backup, when the backups are late (the backup step says so). */
    val backupLateDays: Int? = null,
)

/**
 * The setup guide and the health report (D120, D122). Both are computed while a screen shows them (Home, the guide): when it opens or
 * comes back to the front (the person may have changed something in Android's settings) and when the memory changes meanwhile (a capture
 * filed, the inbox drained). Never by a timer and never in the background: five seconds after the last screen showing them has gone,
 * nothing is computed until one shows them again. Nothing is posted.
 */
class SetupModel(private val c: AppController, private val scope: CoroutineScope) {
    private val tick = MutableStateFlow(0)

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val state: StateFlow<SetupState> = combine(c.version, c.pendingInbox, tick) { _, n, _ -> n }
        .debounce(300) // the inbox drains in steps after an unlock: one report once it settles
        .mapLatest { load(it) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), SetupState())

    /** A screen showing the guide came back to the front: look at Android's answers again. */
    fun refresh() { tick.value++ }

    fun snoozeCard() { c.prefs.setupCardSnoozedUntil = System.currentTimeMillis() + SETUP_CARD_SNOOZE_MS; refresh() }

    /** "I changed these settings" for this phone's maker (or undone). Engram cannot read the maker's settings: it is the person's word. */
    fun markMakerDone(done: Boolean) {
        c.prefs.makerStepDone = if (done) SystemScreens.maker?.id.orEmpty() else ""
        if (done) ScreenshotWatcher.settled(c.app) // a dropped job or a missed restart seen before is now the past
        refresh()
    }

    /** "That's normal" on a quiet line: no verdict for that source until it keeps something new (kept in the vault, D122). */
    fun markNormal(p: HealthProblem.Quiet) {
        scope.launch { c.change { HealthCheck(this).markNormal(p) } }
    }

    fun batteryAsked() { c.prefs.batteryAsked = true }

    /** "Read now" on the health line of screenshots waiting for their text (D191); set to the screenshot model's by [SessionModels]. */
    var readScreenshots: () -> Unit = {}

    /** "Read again" on the health line of screenshots that could not be read (D191); set like [readScreenshots]. */
    var readScreenshotsAgain: () -> Unit = {}

    /** "Leave it" on that line: the person gives up on those screenshots; set like [readScreenshots]. */
    var leaveFailedScreenshots: () -> Unit = {}

    /** The guided flow of a source whose access is missing (restricted settings included). */
    fun fixAccess(source: CaptureSource) = c.sources.fix(source)

    /** Asks Android to connect the notification listener again, then looks again once it had a moment. */
    fun reconnectListener() {
        scope.launch {
            withContext(Dispatchers.IO) { NotificationAccess.reconnect(c.app) }
            delay(RECONNECT_WAIT_MS)
            refresh()
        }
    }

    private suspend fun load(inboxWaiting: Int): SetupState {
        val app = c.app
        val prefs = c.prefs
        // Android's answers first, outside the store's lock
        val android = withContext(Dispatchers.IO) {
            val on = SetupGuide.accessSources.filter { prefs.sourceOn(it.wire, false) }.toSet()
            val granted = SetupGuide.accessSources.filter { SourceAccess.granted(app, it) }.toSet()
            // calls and places (D148) are not setup steps, but a lost access of theirs is a health problem like any other
            val localLost = listOf(CaptureSource.CALL_LOG, CaptureSource.PLACES).filter { prefs.sourceOn(it.wire, false) && !SourceAccess.granted(app, it) }
            val screenshotOn = CaptureSource.SCREENSHOT in on && CaptureSource.SCREENSHOT in granted
            val signals = SystemSignals(
                accessMissing = ((on - granted) + localLost).map { it.wire }.toSet(),
                listener = NotificationAccess.listenerSignal(app),
                jobs = listOf(
                    JobSignal(
                        name = "screenshots", source = CaptureSource.SCREENSHOT.wire, required = screenshotOn,
                        pending = ScreenshotWatcher.pending(app),
                        lostAt = prefs.screenshotJobLostAt.takeIf { it > 0 }, lastRunAt = prefs.screenshotJobRanAt.takeIf { it > 0 },
                        workSince = if (screenshotOn) ScreenshotWatcher.oldestWaiting(app) else null,
                    ),
                ),
                inboxWaiting = inboxWaiting,
                bootMissedSince = ScreenshotWatcher.bootMissedSince(app),
                // screenshots waiting five days for their text: "Read now" when pictures can be read here, else the models page (D191)
                ocrReady = runCatching { OcrRunner.availability(app) is ModelPacks.OcrAvailability.Ready }.getOrNull(),
            )
            val maker = SystemScreens.maker
            val batteryIgnored = SystemScreens.ignoringBatteryOptimizations(app)
            // the person has just turned battery saving off for Engram: what the phone did before is settled
            if (batteryIgnored == true && !prefs.batteryIgnoredSeen) ScreenshotWatcher.settled(app)
            if (batteryIgnored != null) prefs.batteryIgnoredSeen = batteryIgnored
            // automatic backup (part 2, D135): plain preferences only, read without the memory
            val backup = runCatching { app.backups.health() }.getOrNull()
            Android(
                granted, signals, backup?.takeIf { it.first == BackupHealth.Status.LATE }?.second,
                facts = SetupFacts(
                    restrictedPossible = NotificationAccess.restrictedSettingsPossible(app),
                    canNotify = Reminders.canNotify(app),
                    batteryIgnored = batteryIgnored,
                    makerId = maker?.id,
                    makerDone = maker != null && prefs.makerStepDone == maker.id,
                    models = models(app.models),
                    screenLock = SystemScreens.hasScreenLock(app),
                    wordsSaved = prefs.backupCardGone,
                    backupFolder = backup?.let { backupSetupStatus(it.first) },
                ),
                makerPages = MakerPageKind.entries.filter { SystemScreens.hasMakerPage(app, it, maker) }.toSet(),
            )
        }
        val r = c.attempt {
            val apps = consents.notificationApps()
            val sourcesOn = SetupGuide.accessSources.filter { consents.isEnabled(it.wire) }.toSet()
            Triple(sourcesOn, apps.size, HealthCheck(this).report(android.signals))
        }
        val (sourcesOn, appCount, report) = (r as? Outcome.Ok)?.value ?: return SetupState()
        val steps = SetupGuide.steps(android.facts.copy(sourcesOn = sourcesOn, accessGranted = android.granted, notificationApps = appCount))
        val labels = withContext(Dispatchers.IO) { report.sources.mapNotNull { it.source.app }.associateWith { appLabel(it) } }
        return SetupState(
            loaded = true, steps = steps, health = report, makerId = android.facts.makerId, makerPages = android.makerPages,
            batteryAsked = prefs.batteryAsked, modelsSome = android.facts.models == ModelsReady.SOME, cardShown = setupCardShown(steps, prefs.setupCardSnoozedUntil, System.currentTimeMillis()), labels = labels,
            backupLateDays = android.backupLateDays,
        )
    }

    private class Android(val granted: Set<CaptureSource>, val signals: SystemSignals, val backupLateDays: Int?, val facts: SetupFacts, val makerPages: Set<MakerPageKind>)

    private fun models(packs: ModelPacks): ModelsReady = runCatching {
        val ocr = OcrRunner.availability(c.app)
        val speech = packs.speechStates().values
        val ram = packs.device().totalRamMb
        val ocrReady = ocr is ModelPacks.OcrAvailability.Ready
        val speechReady = speech.any { it is SpeechModelState.Ready }
        when {
            ocrReady && speechReady -> ModelsReady.ALL
            ocrReady || speechReady -> ModelsReady.SOME
            ocr is ModelPacks.OcrAvailability.DeviceTooSmall && SpeechModels.all.none { ram >= it.minRamMb } -> ModelsReady.TOO_SMALL
            else -> ModelsReady.NONE
        }
    }.getOrDefault(ModelsReady.NONE)

    private fun appLabel(pkg: String): String = runCatching {
        val pm = c.app.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
    }.getOrDefault(pkg)

    private companion object {
        const val RECONNECT_WAIT_MS = 3_000L
    }
}
