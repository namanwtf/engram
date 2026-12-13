package io.github.namanwtf.engram.capture

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.state.AccessKind

/** What Android currently allows a source to do, as Settings, Sources shows it. */
enum class AccessState { NOT_NEEDED, GRANTED, NEEDS_PERMISSION, NEEDS_RESTRICTED_SETTINGS }

/** The system access each source needs, in one place: which kind, whether it is granted, and what may block it. */
object SourceAccess {
    /** Places asks in two steps (D141): location while in use (precise or approximate), then location all the time. */
    const val STAGE_FIRST = 0
    const val STAGE_BACKGROUND = 1

    fun kind(source: CaptureSource): AccessKind? = when (source) {
        CaptureSource.SCREENSHOT, CaptureSource.CALENDAR, CaptureSource.CALL_LOG, CaptureSource.PLACES -> AccessKind.RUNTIME
        CaptureSource.NOTIFICATION -> AccessKind.SETTINGS_PAGE
        else -> null
    }

    /** The runtime permission behind a source (at [stage]), when it has one: the one whose "ask again" state is looked at. */
    @SuppressLint("InlinedApi") // the background step exists, and is asked for, only on Android 10 and later (hasBackgroundStage)
    fun permission(source: CaptureSource, stage: Int = STAGE_FIRST): String? = when (source) {
        CaptureSource.SCREENSHOT -> ScreenshotWatcher.permission()
        CaptureSource.CALENDAR -> Manifest.permission.READ_CALENDAR
        CaptureSource.CALL_LOG -> Manifest.permission.READ_CALL_LOG
        CaptureSource.PLACES -> if (stage == STAGE_BACKGROUND) Manifest.permission.ACCESS_BACKGROUND_LOCATION else Manifest.permission.ACCESS_FINE_LOCATION
        else -> null
    }

    /** Every permission asked for at once at [stage]: places offers precise and approximate together, so the person can choose. */
    fun permissions(source: CaptureSource, stage: Int = STAGE_FIRST): Array<String> = when {
        source == CaptureSource.PLACES && stage == STAGE_FIRST -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        else -> listOfNotNull(permission(source, stage)).toTypedArray()
    }

    /** The step of a two-step access that is still missing ([STAGE_FIRST] for every other source). */
    fun missingStage(context: Context, source: CaptureSource): Int =
        if (source == CaptureSource.PLACES && PlacesSource.hasForeground(context) && !PlacesSource.hasBackground(context)) STAGE_BACKGROUND else STAGE_FIRST

    /** True when the step [stage] of [source]'s access is allowed. */
    fun stageGranted(context: Context, source: CaptureSource, stage: Int): Boolean =
        if (source == CaptureSource.PLACES) (if (stage == STAGE_BACKGROUND) PlacesSource.hasBackground(context) else PlacesSource.hasForeground(context)) else granted(context, source)

    /** True when the background step exists on this phone (Android 10 and newer). */
    fun hasBackgroundStage(source: CaptureSource) = source == CaptureSource.PLACES && Build.VERSION.SDK_INT >= 29

    fun granted(context: Context, source: CaptureSource): Boolean = when (source) {
        CaptureSource.SCREENSHOT -> ScreenshotWatcher.hasAccess(context)
        CaptureSource.CALENDAR -> CalendarSource.hasAccess(context)
        CaptureSource.NOTIFICATION -> NotificationAccess.granted(context)
        CaptureSource.CALL_LOG -> CallLogSource.hasAccess(context)
        CaptureSource.PLACES -> PlacesSource.hasAccess(context)
        else -> true
    }

    /**
     * Android 13 and newer treat notification access (a settings page) and the call log (a runtime permission) as restricted settings
     * for an app installed from a file: refused without a question until "Allow restricted settings" is chosen in App info. For the
     * call log a "don't ask again" looks the same as that block, so the block is detected ([CallLogRestriction]) rather than assumed.
     */
    fun restrictedPossible(context: Context, source: CaptureSource): Boolean = when (source) {
        CaptureSource.NOTIFICATION -> NotificationAccess.restrictedSettingsPossible(context)
        CaptureSource.CALL_LOG -> CallLogRestriction.detected(context)
        else -> false
    }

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
