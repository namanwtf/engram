package io.github.namanwtf.engram.capture

import android.Manifest
import android.content.Context
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.state.AccessKind

/** What Android currently allows a source to do, as the Privacy screen shows it. */
enum class AccessState { NOT_NEEDED, GRANTED, NEEDS_PERMISSION, NEEDS_RESTRICTED_SETTINGS }

/** The system access each source needs, in one place: which kind, whether it is granted, and what may block it. */
object SourceAccess {
    fun kind(source: CaptureSource): AccessKind? = when (source) {
        CaptureSource.SCREENSHOT, CaptureSource.CALENDAR -> AccessKind.RUNTIME
        CaptureSource.NOTIFICATION -> AccessKind.SETTINGS_PAGE
        else -> null
    }

    /** The runtime permission behind a source, when it has one. */
    fun permission(source: CaptureSource): String? = when (source) {
        CaptureSource.SCREENSHOT -> ScreenshotWatcher.permission()
        CaptureSource.CALENDAR -> Manifest.permission.READ_CALENDAR
        else -> null
    }

    fun granted(context: Context, source: CaptureSource): Boolean = when (source) {
        CaptureSource.SCREENSHOT -> ScreenshotWatcher.hasAccess(context)
        CaptureSource.CALENDAR -> CalendarSource.hasAccess(context)
        CaptureSource.NOTIFICATION -> NotificationAccess.granted(context)
        else -> true
    }

    fun restrictedPossible(context: Context, source: CaptureSource): Boolean =
        source == CaptureSource.NOTIFICATION && NotificationAccess.restrictedSettingsPossible(context)

    /**
     * Sources whose access flow ended at "blocked by restricted settings" in this run of the app. Kept in memory only: the guess can
     * be wrong (the person may simply have gone back without allowing), so it never sticks past the process.
     */
    private val restrictedSeen = java.util.Collections.synchronizedSet(HashSet<CaptureSource>())

    fun markRestricted(source: CaptureSource, seen: Boolean) { if (seen) restrictedSeen += source else restrictedSeen -= source }

    fun state(context: Context, source: CaptureSource): AccessState = when {
        kind(source) == null -> AccessState.NOT_NEEDED
        granted(context, source) -> AccessState.GRANTED.also { restrictedSeen -= source }
        source in restrictedSeen && restrictedPossible(context, source) -> AccessState.NEEDS_RESTRICTED_SETTINGS
        else -> AccessState.NEEDS_PERMISSION
    }
}
