package io.github.namanwtf.engram.setup

import android.content.Context
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.capture.NotificationAccess
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.health.JobSignal
import io.github.namanwtf.engram.core.health.SystemSignals
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ocr.OcrRunner
import io.github.namanwtf.engram.ui.state.SetupGuide

/**
 * What Android says about the sources, for the health check (D122): read outside the store's lock (it asks Android's services). Used by
 * "Keep Engram running", Home and the morning brief's digest (D164), so all of them see the same quiet sources.
 */
object HealthSignals {
    class Read(val on: Set<CaptureSource>, val granted: Set<CaptureSource>, val signals: SystemSignals)

    fun read(context: Context, inboxWaiting: Int): Read {
        val prefs = AppPrefs(context)
        val on = SetupGuide.accessSources.filter { prefs.sourceOn(it.wire, false) }.toSet()
        val granted = SetupGuide.accessSources.filter { SourceAccess.granted(context, it) }.toSet()
        // calls and places (D148) are not setup steps, but a lost access of theirs is a health problem like any other
        val localLost = listOf(CaptureSource.CALL_LOG, CaptureSource.PLACES).filter { prefs.sourceOn(it.wire, false) && !SourceAccess.granted(context, it) }
        val screenshotOn = CaptureSource.SCREENSHOT in on && CaptureSource.SCREENSHOT in granted
        val signals = SystemSignals(
            accessMissing = ((on - granted) + localLost).map { it.wire }.toSet(),
            listener = NotificationAccess.listenerSignal(context),
            jobs = listOf(
                JobSignal(
                    name = "screenshots", source = CaptureSource.SCREENSHOT.wire, required = screenshotOn,
                    pending = ScreenshotWatcher.pending(context),
                    lostAt = prefs.screenshotJobLostAt.takeIf { it > 0 }, lastRunAt = prefs.screenshotJobRanAt.takeIf { it > 0 },
                    workSince = if (screenshotOn) ScreenshotWatcher.oldestWaiting(context) else null,
                ),
            ),
            inboxWaiting = inboxWaiting,
            bootMissedSince = ScreenshotWatcher.bootMissedSince(context),
            // screenshots waiting five days for their text: "Read now" when pictures can be read here, else the models page (D191)
            ocrReady = runCatching { OcrRunner.availability(context) is ModelPacks.OcrAvailability.Ready }.getOrNull(),
        )
        return Read(on, granted, signals)
    }

    /** An app's name as the phone shows it; the package when the app is gone. */
    fun appLabel(context: Context, pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
    }.getOrDefault(pkg)
}
