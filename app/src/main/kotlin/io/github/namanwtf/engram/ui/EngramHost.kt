package io.github.namanwtf.engram.ui

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.namanwtf.engram.core.model.CaptureSource

/**
 * What the screens ask of the Activity: things only an Activity can do. The answer to a permission request does not come back through
 * here (the Activity can be recreated while Android's dialog is open); the host reports it to the state that outlives it.
 */
interface EngramHost {
    /** [source] needs a system permission and the person has been told why: show Android's request (or, if it will not be shown again, the way to settings). */
    fun onNeedsPermission(source: CaptureSource)

    /** Opens Android's settings page of this app. */
    fun openAppSettings()
}

object NoHost : EngramHost {
    override fun onNeedsPermission(source: CaptureSource) = Unit
    override fun openAppSettings() = Unit
}

val LocalEngramHost = staticCompositionLocalOf<EngramHost> { NoHost }
