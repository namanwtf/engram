package io.github.namanwtf.engram.ui

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.namanwtf.engram.core.model.CaptureSource

/**
 * What the screens ask of the Activity. Per-permission flows (photo access, notification access, calendar access) live outside the
 * UI package; the UI only switches the consent and tells the host that [source] now needs a system permission.
 */
interface EngramHost {
    fun onNeedsPermission(source: CaptureSource)
}

object NoHost : EngramHost {
    override fun onNeedsPermission(source: CaptureSource) = Unit
}

val LocalEngramHost = staticCompositionLocalOf<EngramHost> { NoHost }
