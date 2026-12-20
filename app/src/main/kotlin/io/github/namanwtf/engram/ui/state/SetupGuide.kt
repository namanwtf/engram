package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.CaptureSource

/** Where one row of "Keep Engram running" stands. */
enum class StepStatus {
    DONE,
    NEEDED,

    /** This phone cannot say (it does not tell whether Engram is held back). */
    NOT_POSSIBLE,
}

/**
 * The rows of "Keep Engram running" (D417), in the order they are shown. What was the setup checklist (D120) is gone: the first run
 * asks for photo access itself, and the sources, the models, the backup and the screen lock have their own pages. What stays is what
 * keeps Engram running in the background, opened from the problem on Home that says the phone stopped it, and from the briefs' page.
 */
enum class StepId {
    /** Engram may post notifications: shown only while a brief is on and Android blocks them. */
    NOTIFICATIONS,

    /** Android's battery optimisation is off for Engram. */
    BATTERY,

    /** The maker's own app-launch and battery settings (Honor, Huawei, Xiaomi, Oppo, Vivo, Samsung and others). */
    MAKER,
}

/** One row of the page. */
data class SetupStep(val id: StepId, val status: StepStatus)

/**
 * Everything the rows are decided from, gathered by [SetupModel] (Android's answers). [notifyWanted]: something the person turned on
 * needs notifications (a brief). [makerId]: this phone's maker in the table, null when it adds nothing of its own.
 */
data class SetupFacts(
    val notifyWanted: Boolean = false,
    val canNotify: Boolean = false,
    val batteryIgnored: Boolean? = null,
    val makerId: String? = null,
    val makerDone: Boolean = false,
)

/** The page as plain rules, tested on the JVM: one list of rows, each with its status. */
object SetupGuide {
    /** Sources that keep things by themselves and need an access from Android, in the order of Settings > Sources (for the health check). */
    val accessSources = listOf(CaptureSource.SCREENSHOT, CaptureSource.NOTIFICATION, CaptureSource.CALENDAR)

    fun steps(f: SetupFacts): List<SetupStep> = buildList {
        // only where something is broken: a brief that cannot reach the person
        if (f.notifyWanted && !f.canNotify) add(SetupStep(StepId.NOTIFICATIONS, StepStatus.NEEDED))
        add(SetupStep(StepId.BATTERY, when (f.batteryIgnored) { true -> StepStatus.DONE; false -> StepStatus.NEEDED; null -> StepStatus.NOT_POSSIBLE }))
        // a phone whose maker adds nothing: done; else the person's word that they changed it, for this maker
        add(SetupStep(StepId.MAKER, if (f.makerId == null || f.makerDone) StepStatus.DONE else StepStatus.NEEDED))
    }
}
