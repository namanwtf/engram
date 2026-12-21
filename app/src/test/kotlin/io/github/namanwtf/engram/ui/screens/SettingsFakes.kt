package io.github.namanwtf.engram.ui.screens

import io.github.namanwtf.engram.capture.AccessState
import io.github.namanwtf.engram.core.ai.AiInfo
import io.github.namanwtf.engram.core.ai.AiModelInfo
import io.github.namanwtf.engram.core.ai.AiWhere
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.HealthReport
import io.github.namanwtf.engram.core.link.Confirmations
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.models.ModelCatalog
import io.github.namanwtf.engram.core.models.ModelStatus
import io.github.namanwtf.engram.core.setup.MakerPageKind
import io.github.namanwtf.engram.core.shots.Backlog
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.Place
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.ui.state.AppCaller
import io.github.namanwtf.engram.ui.state.CalendarChoice
import io.github.namanwtf.engram.ui.state.CallsPlacesState
import io.github.namanwtf.engram.ui.state.LinkApp
import io.github.namanwtf.engram.ui.state.LinkClass
import io.github.namanwtf.engram.ui.state.LockSettings
import io.github.namanwtf.engram.ui.state.MetricsSummary
import io.github.namanwtf.engram.ui.state.ModelRow
import io.github.namanwtf.engram.ui.state.ModelsState
import io.github.namanwtf.engram.ui.state.NotificationApp
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.state.SetupState
import io.github.namanwtf.engram.ui.state.SetupStep
import io.github.namanwtf.engram.core.retention.RetentionCandidate
import io.github.namanwtf.engram.core.retention.RetentionReport
import io.github.namanwtf.engram.ui.state.ShotsState
import io.github.namanwtf.engram.ui.state.StepId
import io.github.namanwtf.engram.ui.state.StepStatus

/** Made-up data for the pictures of Settings and its pages (redesign part 3). Nothing here is a real person's or phone's. */
object SettingsFakes {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    private val now get() = Fakes.today + 11 * HOUR

    private val on = setOf(CaptureSource.SHARE, CaptureSource.TILE, CaptureSource.VOICE, CaptureSource.SCREENSHOT, CaptureSource.NOTIFICATION, CaptureSource.CALENDAR)

    val privacy = PrivacyState(
        loaded = true,
        consents = ToggleableSources.associateWith { it in on },
        notificationApps = listOf(
            NotificationApp("com.example.chat", "Chat", true),
            NotificationApp("com.example.bank", "Bank", true),
            NotificationApp("com.example.shop", "Shop", false),
        ),
        calendars = listOf(
            CalendarChoice("1", "Personal", "me@example.com", true),
            CalendarChoice("2", "Holidays in India", "me@example.com", false),
        ),
        lastCaptured = mapOf("notification" to now - 2 * HOUR, "screenshot" to now - DAY, "calendar" to now - 3 * HOUR),
        audit = log,
        // as the model reads it, apart from the log; here the whole log, so the pictures prove Apps and AIs drops the person's own rows
        access = log,
        callers = listOf(AppCaller("io.github.cosmos.atom", 6, 21)),
        metrics = MetricsSummary(shown = 42, acted = 17, dismissed = 9, waited = 13),
        itemCount = 1284,
        keyProtection = "Hardware-backed (StrongBox)",
        linkApps = listOf(
            LinkApp("io.github.cosmos.atom", listOf(LinkClass(DataClass.READ_GENERAL, true), LinkClass(DataClass.READ_PERSONAL, false), LinkClass(DataClass.CARDS, true))),
        ),
        pending = listOf(Confirmations.Pending("p1", "card.act", "io.github.cosmos.atom", now - 600_000, "Mark \"Pay the electricity bill\" done")),
    )

    /**
     * The log as a phone that keeps things writes it: the person's own captures (logged with their source as the actor) and a refused
     * capture between an app's reads (D422: only the reads and the app turned away show on Apps and AIs).
     */
    private val log get() = listOf(
        AuditEntry(5, now - 20 * 60_000, "screenshot", "write", "personal", "screenshot", 1, true),
        AuditEntry(4, now - 40 * 60_000, "notification", "capture_refused", "notification", "source is off", 0, true),
        AuditEntry(3, now - HOUR, "io.github.cosmos.atom", AuditAction.SEARCH, DataClass.READ_GENERAL, "", 4, true),
        AuditEntry(1, now - DAY, "io.github.cosmos.atom", AuditAction.REFUSED, DataClass.READ_SENSITIVE, "", 0, false),
        // the first opening by a version with the extras (D302): one row each, which extra and why
        AuditEntry(0, now - 2 * DAY, "engram", "extra_set", "none", "matters=off;was=unused", 0, true),
    )

    /** A new memory: every source off, nothing kept, no other app allowed or asking, nothing in the log. */
    val privacyEmpty = PrivacyState(loaded = true, consents = ToggleableSources.associateWith { false }, keyProtection = "Hardware-backed (StrongBox)")

    /** An app allowed every kind of read, sensitive memories too, and to add to the memory; it read today. */
    val privacySensitive = privacy.copy(
        pending = emptyList(),
        linkApps = listOf(
            LinkApp("com.example.notes", listOf(
                LinkClass(DataClass.READ_GENERAL, true), LinkClass(DataClass.READ_PERSONAL, true), LinkClass(DataClass.READ_SENSITIVE, true),
                LinkClass(DataClass.WRITE, true), LinkClass(DataClass.CARDS, false),
            )),
        ),
        callers = listOf(AppCaller("com.example.notes", 3, 9)),
        audit = listOf(AuditEntry(5, now - 2 * HOUR, "com.example.notes", AuditAction.GET, DataClass.READ_SENSITIVE, "", 1, true)),
        access = listOf(AuditEntry(5, now - 2 * HOUR, "com.example.notes", AuditAction.GET, DataClass.READ_SENSITIVE, "", 1, true)),
    )

    /** Every source Android may allow is allowed. */
    val accessAllowed: Map<CaptureSource, AccessState> = ToggleableSources.associateWith {
        if (it == CaptureSource.SHARE || it == CaptureSource.TILE) AccessState.NOT_NEEDED else AccessState.GRANTED
    }

    /** Notifications lost their access in Android's settings: the row says so in red, with "Fix". */
    val access: Map<CaptureSource, AccessState> = ToggleableSources.associateWith {
        when (it) {
            CaptureSource.NOTIFICATION -> AccessState.NEEDS_RESTRICTED_SETTINGS
            CaptureSource.SHARE, CaptureSource.TILE -> AccessState.NOT_NEEDED
            CaptureSource.CALL_LOG, CaptureSource.PLACES -> AccessState.NEEDS_PERMISSION
            else -> AccessState.GRANTED
        }
    }

    val lock = LockSettings(delayMs = 60_000, lockOnScreenOff = true, hideInScreenshots = false)

    /** "Use Atom's AI" as a new install has it: on (D370). */
    val aiSettings = AiSettings(on = true)

    /** What Atom said: one on-device model ready (a cloud one it also lists is never used). */
    val atomInfo = AiInfo(
        listOf(AiModelInfo("gemma-3n", "Gemma 3n", AiWhere.ON_DEVICE, null), AiModelInfo("cloud-1", "Cloud model", AiWhere.CLOUD, "Example AI")),
        default = "gemma-3n", accepts = listOf("text"),
    )

    /** Atom answered but has only a cloud model: not set up for on-device AI. */
    val atomCloudOnly = AiInfo(listOf(AiModelInfo("cloud-1", "Cloud model", AiWhere.CLOUD, "Example AI")), default = null, accepts = listOf("text"))

    val callsPlaces = CallsPlacesState(
        places = listOf(
            Place("pl-home", "Home", "home", 12.97, 77.59, 80.0, false, now - 30 * DAY, now - 30 * DAY),
            Place("pl-work", "Office", "work", 12.93, 77.62, 120.0, false, now - 20 * DAY, now - 20 * DAY),
        ),
        pausedUntil = mapOf(CaptureSource.PLACES.wire to now + 2 * HOUR),
        precise = true, gps = false,
    )

    /** Screenshots off, and nothing waiting: Sources shows no screenshots' group. */
    val shotsEmpty = ShotsState(loaded = true, ocrReady = true, sourceOn = false)

    val shots = ShotsState(loaded = true, backlog = Backlog(waiting = 7, overdue = 2, oldestSince = now - 6 * DAY), ocrReady = true, sourceOn = true)

    /** With the trial run of the retention of originals (D427): 186 originals, 391 MB, would go; 820 MB held. */
    val shotsOriginals = shots.copy(
        originals = RetentionReport(
            List(186) { RetentionCandidate("o$it", now - (100 + it) * DAY, if (it < 6) 4_500_000L else 2_060_000L, 1, byBudget = false) },
            heldBytes = 820L * 1024 * 1024, budgetUnmet = false, dryRun = true,
        ),
    )

    val setup = SetupState(
        loaded = true,
        steps = listOf(
            SetupStep(StepId.BATTERY, StepStatus.NEEDED),
            SetupStep(StepId.MAKER, StepStatus.NEEDED),
        ),
        health = HealthReport(now, emptyList(), listOf(HealthProblem.JobStopped("screenshot", "screenshots", now - 3 * HOUR, overdue = false))),
        makerId = "honor",
        makerPages = setOf(MakerPageKind.LAUNCH),
        batteryAsked = false,
    )

    val models: ModelsState by lazy {
        val specs = ModelCatalog.builtIn().models
        ModelsState(
            loaded = true,
            rows = specs.map { ModelRow(it, ModelStatus.NotInstalled, fits = true) },
            ocr = ModelPacks.OcrAvailability.NeedsModels(specs.take(2).map { it.id }),
            totalRamMb = 8_192,
        )
    }

    /** What reads text in pictures is ready (English); no voice model is imported yet. */
    val reading: ModelsState by lazy { models.copy(ocr = ModelPacks.OcrAvailability.Ready(listOf(OcrScript.LATIN))) }
}
