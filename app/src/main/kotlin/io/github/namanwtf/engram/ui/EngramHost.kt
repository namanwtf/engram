package io.github.namanwtf.engram.ui

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.state.FlowAction

/**
 * What the screens ask of the Activity: things only an Activity can do. The answer to a permission request does not come back through
 * here (the Activity can be recreated while Android's dialog is open); the host reports it to the state that outlives it.
 */
interface EngramHost {
    /** [source] needs a system permission and the person has been told why: show Android's request (or, if it will not be shown again, the way to settings). */
    fun onNeedsPermission(source: CaptureSource)

    /** Opens Android's settings page of this app. */
    fun openAppSettings()

    /** Does what a step of a permission flow asks: Android's dialog, the access page, or this app's settings page. */
    fun perform(source: CaptureSource, action: FlowAction)

    /** Opens the system file picker for the model file [modelId] (no storage permission: the picker grants this one file). */
    fun pickModelFile(modelId: String)

    /** The system photo picker, for one picture (no storage permission: the picker grants that picture). The answer goes to the controller. */
    fun pickPicture()

    /** Android's request to post notifications (13+), for "Remind me". The answer goes to the controller. */
    fun askNotifications()

    /**
     * The backup words are on screen (D100): screenshots are allowed while [allow] is true, whatever the setting of D101. The recents
     * thumbnail stays blank on Android 13+.
     */
    fun allowScreenshots(allow: Boolean)

    /** A field for typing the backup words is on screen (restore, recovery): the window is secure while [typing], whatever the setting. */
    fun typingWords(typing: Boolean)
}

object NoHost : EngramHost {
    override fun onNeedsPermission(source: CaptureSource) = Unit
    override fun openAppSettings() = Unit
    override fun perform(source: CaptureSource, action: FlowAction) = Unit
    override fun pickModelFile(modelId: String) = Unit
    override fun pickPicture() = Unit
    override fun askNotifications() = Unit
    override fun allowScreenshots(allow: Boolean) = Unit
    override fun typingWords(typing: Boolean) = Unit
}

val LocalEngramHost = staticCompositionLocalOf<EngramHost> { NoHost }
