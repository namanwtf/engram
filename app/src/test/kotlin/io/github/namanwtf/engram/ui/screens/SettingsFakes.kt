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
import io.github.namanwtf.engram.core.matters.Goal
import io.github.namanwtf.engram.core.matters.ImportantPerson
import io.github.namanwtf.engram.core.matters.Label
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.models.ModelCatalog
import io.github.namanwtf.engram.core.models.ModelStatus
import io.github.namanwtf.engram.core.shots.Backlog
import io.github.namanwtf.engram.core.shots.ExpiryAfter
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.Place
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.ui.state.AppCaller
import io.github.namanwtf.engram.ui.state.AppLabelRow
import io.github.namanwtf.engram.ui.state.CalendarChoice
import io.github.namanwtf.engram.ui.state.CallsPlacesState
import io.github.namanwtf.engram.ui.state.LinkApp
import io.github.namanwtf.engram.ui.state.LinkClass
import io.github.namanwtf.engram.ui.state.LockSettings
import io.github.namanwtf.engram.ui.state.MattersState
import io.github.namanwtf.engram.ui.state.MetricsSummary
import io.github.namanwtf.engram.ui.state.ModelRow
import io.github.namanwtf.engram.ui.state.ModelsState
import io.github.namanwtf.engram.ui.state.NotificationApp
import io.github.namanwtf.engram.ui.state.PersonLabelRow
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.state.SetupState
import io.github.namanwtf.engram.ui.state.SetupStep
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
        audit = listOf(
            AuditEntry(3, now - HOUR, "io.github.cosmos.atom", AuditAction.SEARCH, DataClass.READ_GENERAL, "", 4, true),
            AuditEntry(1, now - DAY, "io.github.cosmos.atom", AuditAction.REFUSED, DataClass.READ_SENSITIVE, "", 0, false),
            // the first opening by a version with the extras (D302): one row each, which extra and why
            AuditEntry(0, now - 2 * DAY, "engram", "extra_set", "none", "matters=off;was=unused", 0, true),
        ),
        callers = listOf(AppCaller("io.github.cosmos.atom", 6, 21)),
        metrics = MetricsSummary(shown = 42, acted = 17, dismissed = 9, waited = 13),
        itemCount = 1284,
        keyProtection = "Hardware-backed (StrongBox)",
        linkApps = listOf(
            LinkApp("io.github.cosmos.atom", listOf(LinkClass(DataClass.READ_GENERAL, true), LinkClass(DataClass.READ_PERSONAL, false), LinkClass(DataClass.CARDS, true))),
        ),
        pending = listOf(Confirmations.Pending("p1", "card.act", "io.github.cosmos.atom", now - 600_000, "Mark \"Pay the electricity bill\" done")),
    )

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

    val shots = ShotsState(loaded = true, setting = ExpiryAfter.DAYS_60, backlog = Backlog(waiting = 7, overdue = 2, oldestSince = now - 6 * DAY), candidates = 23, ocrReady = true, followUp = true, sourceOn = true)

    val setup = SetupState(
        loaded = true,
        steps = listOf(
            SetupStep(StepId.CHOOSE_SOURCES, StepStatus.DONE),
            SetupStep(StepId.SOURCE_ACCESS, StepStatus.NEEDED, source = CaptureSource.NOTIFICATION, restrictedPossible = true),
            SetupStep(StepId.NOTIFICATIONS, StepStatus.DONE),
            SetupStep(StepId.BATTERY, StepStatus.NEEDED),
            SetupStep(StepId.MODELS, StepStatus.NEEDED),
            SetupStep(StepId.BACKUP_FOLDER, StepStatus.NEEDED),
            SetupStep(StepId.SCREEN_LOCK, StepStatus.DONE),
            SetupStep(StepId.BACKUP_WORDS, StepStatus.DONE),
        ),
        health = HealthReport(now, emptyList(), listOf(HealthProblem.AccessLost("notification", "notification"))),
        batteryAsked = false,
    )

    val matters = MattersState(
        loaded = true,
        people = listOf(ImportantPerson("m1", "Riya", "e-riya", setOf("riya")), ImportantPerson("m2", "Arjun Mehta", "e-arjun", setOf("arjun mehta"))),
        goals = listOf(Goal("g1", "Finish the Q1 launch", Fakes.today + 40 * DAY, now - 10 * DAY), Goal("g2", "Health", null, now - 30 * DAY)),
        apps = listOf(AppLabelRow("com.example.mail", "Work mail", Label.WORK), AppLabelRow("com.example.chat", "Chat", null)),
        labelledPeople = listOf(PersonLabelRow("Riya", "e-riya", Label.PERSONAL)),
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
