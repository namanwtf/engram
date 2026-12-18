package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.CaptureSource

/** Where one step of the setup guide stands. */
enum class StepStatus {
    DONE,
    NEEDED,

    /** This phone cannot do it (too little memory for the models, no such setting). */
    NOT_POSSIBLE,

    /** Not built yet (a later part of the program fills it in). */
    COMING,
}

/** The steps of "Set up Engram", in the order they are shown. */
enum class StepId {
    /** At least one source that keeps things by itself is switched on. */
    CHOOSE_SOURCES,

    /** One chosen source and its access ([SetupStep.source] says which). */
    SOURCE_ACCESS,

    /** Notifications are switched on but no app is picked yet. */
    NOTIFICATION_APPS,

    /** Engram may post notifications: the reminders today, the morning brief and night review later. */
    NOTIFICATIONS,

    /** Android's battery optimisation is off for Engram. */
    BATTERY,

    /** The maker's own app-launch and battery settings (Honor, Huawei, Xiaomi, Oppo, Vivo, Samsung and others). */
    MAKER,

    MODELS,

    /** Automatic encrypted backup to a folder: part 2 of the program fills it in; until then "coming". */
    BACKUP_FOLDER,
    SCREEN_LOCK,
    BACKUP_WORDS,
}

/** Which models are imported: both kinds, some, none, or the phone is too small for any. */
enum class ModelsReady { ALL, SOME, NONE, TOO_SMALL }

/** One row of the guide. [source]: for [StepId.SOURCE_ACCESS]. [restrictedPossible]: Android may block it as a restricted setting. */
data class SetupStep(val id: StepId, val status: StepStatus, val source: CaptureSource? = null, val restrictedPossible: Boolean = false)

/**
 * Everything the guide is decided from, gathered by [SetupModel] (Android's answers and the open memory). [makerId]: this phone's maker in
 * the table, null when it adds nothing of its own. [backupFolder]: the status of automatic backup, null until a part of the program that
 * builds it says (the step then shows "coming").
 */
data class SetupFacts(
    val sourcesOn: Set<CaptureSource> = emptySet(),
    val accessGranted: Set<CaptureSource> = emptySet(),
    val notificationApps: Int = 0,
    val restrictedPossible: Boolean = false,
    val canNotify: Boolean = false,
    val batteryIgnored: Boolean? = null,
    val makerId: String? = null,
    val makerDone: Boolean = false,
    val models: ModelsReady = ModelsReady.NONE,
    val backupFolder: StepStatus? = null,
    val screenLock: Boolean = false,
    val wordsSaved: Boolean = false,
)

/** The guide as plain rules, tested on the JVM: one list of steps, each with its status. */
object SetupGuide {
    /** Sources that keep things by themselves and need an access from Android, in the order of Settings > Sources. */
    val accessSources = listOf(CaptureSource.SCREENSHOT, CaptureSource.NOTIFICATION, CaptureSource.CALENDAR)

    fun steps(f: SetupFacts): List<SetupStep> = buildList {
        val chosen = accessSources.filter { it in f.sourcesOn }
        add(SetupStep(StepId.CHOOSE_SOURCES, if (chosen.isEmpty()) StepStatus.NEEDED else StepStatus.DONE))
        for (s in chosen) {
            add(SetupStep(StepId.SOURCE_ACCESS, if (s in f.accessGranted) StepStatus.DONE else StepStatus.NEEDED, s, f.restrictedPossible && s == CaptureSource.NOTIFICATION))
            if (s == CaptureSource.NOTIFICATION && f.notificationApps == 0) add(SetupStep(StepId.NOTIFICATION_APPS, StepStatus.NEEDED, s))
        }
        add(SetupStep(StepId.NOTIFICATIONS, if (f.canNotify) StepStatus.DONE else StepStatus.NEEDED))
        add(SetupStep(StepId.BATTERY, when (f.batteryIgnored) { true -> StepStatus.DONE; false -> StepStatus.NEEDED; null -> StepStatus.NOT_POSSIBLE }))
        // a phone whose maker adds nothing: done; else the person's word that they changed it, for this maker
        add(SetupStep(StepId.MAKER, if (f.makerId == null || f.makerDone) StepStatus.DONE else StepStatus.NEEDED))
        add(SetupStep(StepId.MODELS, when (f.models) { ModelsReady.ALL -> StepStatus.DONE; ModelsReady.TOO_SMALL -> StepStatus.NOT_POSSIBLE; else -> StepStatus.NEEDED }))
        add(SetupStep(StepId.BACKUP_FOLDER, f.backupFolder ?: StepStatus.COMING))
        add(SetupStep(StepId.SCREEN_LOCK, if (f.screenLock) StepStatus.DONE else StepStatus.NEEDED))
        add(SetupStep(StepId.BACKUP_WORDS, if (f.wordsSaved) StepStatus.DONE else StepStatus.NEEDED))
    }

    /** Nothing is left that the person can do: the Home card goes. */
    fun done(steps: List<SetupStep>): Boolean = steps.none { it.status == StepStatus.NEEDED }

    /** How many steps are done or cannot be done, of those that exist now (for "3 of 9 done"). */
    fun progress(steps: List<SetupStep>): Pair<Int, Int> {
        val counted = steps.filter { it.status != StepStatus.COMING }
        return counted.count { it.status != StepStatus.NEEDED } to counted.size
    }
}

/** "Not now" on the Home card puts it away for a week. */
const val SETUP_CARD_SNOOZE_MS = 7L * 24 * 3_600_000

/** Whether Home shows the "Set up Engram" card: while something is needed and "Not now" does not hold. */
fun setupCardShown(steps: List<SetupStep>, snoozedUntil: Long, now: Long): Boolean = steps.isNotEmpty() && !SetupGuide.done(steps) && !snoozeHolds(snoozedUntil, now, SETUP_CARD_SNOOZE_MS)
