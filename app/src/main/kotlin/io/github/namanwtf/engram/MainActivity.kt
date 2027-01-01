package io.github.namanwtf.engram

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import io.github.namanwtf.engram.capture.NotificationAccess
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.EngramHost
import io.github.namanwtf.engram.ui.EngramRoot
import io.github.namanwtf.engram.ui.common.SensitiveClip
import io.github.namanwtf.engram.ui.common.MainWindowSecurity
import io.github.namanwtf.engram.ui.common.hardenAgainstOverlays
import io.github.namanwtf.engram.ui.state.FlowAction
import io.github.namanwtf.engram.ui.state.MainViewModel
import io.github.namanwtf.engram.voice.MicSource
import io.github.namanwtf.engram.voice.VoiceNotes

/**
 * The one screen of the app. A FragmentActivity because the biometric prompt needs one. While "Hide Engram in screenshots and recent
 * apps" is on (off unless the person turns it on, D261) everything it shows is behind FLAG_SECURE, so the recents thumbnail is blank and
 * screenshots and screen recording are blocked. The backup words are never captured, whatever the switch says (D435, [MainWindowSecurity]): the
 * window is secure while the Backup screen shows them and while a field where they or the export phrase are typed is on screen (D106,
 * D416). It ignores touches while another window covers it
 * and asks Android to hide overlay windows (API 31+), since its Settings confirm things other apps asked for.
 */
class MainActivity : FragmentActivity(), EngramHost {
    private val model by lazy { ViewModelProvider(this)[MainViewModel::class.java] }

    // registered while the Activity is created, so an answer that arrives after a rotation or a fold finds its way back
    private val photoAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> runtimeAnswer(CaptureSource.SCREENSHOT, granted) }
    private val calendarAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> runtimeAnswer(CaptureSource.CALENDAR, granted) }

    private val callLogAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> runtimeAnswer(CaptureSource.CALL_LOG, granted) }
    // places (D141): precise and approximate asked together, so Android lets the person choose; then "all the time" on its own
    private val locationAccess = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> runtimeAnswer(CaptureSource.PLACES, r.values.any { it }) }
    private val backgroundLocationAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> runtimeAnswer(CaptureSource.PLACES, granted) }

    private fun runtimeAnswer(source: CaptureSource, granted: Boolean) {
        val stage = model.sources.stageOf(source)
        val permissions = SourceAccess.permissions(source, stage).takeIf { it.isNotEmpty() } ?: return
        model.sources.permissionResult(source, granted, canAskAgain = permissions.any { ActivityCompat.shouldShowRequestPermissionRationale(this, it) })
    }

    private val micAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val permanent = !granted && !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
        // which recorder asked is kept on the view model, so the answer still lands right if the Activity was recreated while the dialog was up
        val target = if (model.micForMeeting) model.controller.meetings else model.controller.voiceNotes
        model.micForMeeting = false
        target.permissionResult(granted, permanent)
    }

    // one picture from the system photo picker: no storage permission, Android grants read access to the picture chosen
    private val picture = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        engram.systemScreenClosed()
        if (uri != null) model.controller.pickedPicture.value = uri
    }

    /** The switch, and the backup words on screen or being typed (D100, D106): the window's rule (D435). */
    private val security by lazy { MainWindowSecurity(this, engram.hideInScreenshots) }

    // the system file picker for a model file: Android grants read access to the one file picked, no storage permission is needed
    private val modelFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> model.controller.models.picked(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        security.start() // before anything is drawn
        super.onCreate(savedInstanceState)
        takeNudge(intent)
        enableEdgeToEdge()
        setContent { EngramRoot(activity = this, host = this) }
        // Settings has buttons that confirm other apps' requests (forget, card actions asked over Cosmos Link): a window drawn on top must not be able to tap them
        window.hardenAgainstOverlays()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeNudge(intent)
    }

    /**
     * A reminder's notification was tapped (D469): remember which reminder, so the shell opens it once the memory is unlocked and up. The
     * extra is read once and cleared off the intent, so folding or rotating does not open it again (within this process; after process
     * death the task's intent is re-delivered and the reminder opens again on the next unlock — still only ever unlocked). Only the id
     * travels — never memory text.
     */
    private fun takeNudge(intent: Intent?) {
        val id = intent?.getStringExtra(io.github.namanwtf.engram.nudge.NudgeNotifications.EXTRA_NUDGE) ?: return
        intent.removeExtra(io.github.namanwtf.engram.nudge.NudgeNotifications.EXTRA_NUDGE)
        engram.pendingNudge.value = id
    }

    override fun onStart() {
        super.onStart()
        engram.onReturned()
    }

    override fun onStop() {
        super.onStop()
        // folding, unfolding or rotating recreates the Activity: that is not leaving the app
        if (!isChangingConfigurations) {
            model.controller.voiceNotes.stopAndSave() // a plain voice note's microphone is used only while the sheet is on screen
            // a meeting is NOT stopped here (D451 fix): it keeps recording with the screen off in its microphone foreground service
            // until the person taps Stop (in the app or on its notification), so locking the phone no longer ends the meeting.
            engram.onLeft()
        }
    }

    override fun onResume() {
        super.onResume()
        // onPause may have made the window secure for the words; back in front, the setting decides again
        security.resumed()
        model.sources.onHostResumed() // back from Android's settings: look at the access again
    }

    override fun onPause() {
        // leaving while the words are shown: the window is made secure before Android takes the recents picture, whatever the
        // setting, so the picture is blank (below Android 13 there is no other way; 13+ also has setRecentsScreenshotEnabled). The
        // Backup screen hides the words on the same pause.
        security.paused()
        super.onPause()
        model.sources.onHostLeft()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        SensitiveClip.inFront = hasFocus
        if (hasFocus) SensitiveClip.onFocus(this) // Android lets an app look at the clipboard only while it has the focus
    }

    override fun pickPicture() {
        // the photo picker is a system screen that stops Engram: the short grace of D95 applies until it answers
        engram.allowSystemScreen()
        try { picture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        catch (_: android.content.ActivityNotFoundException) { engram.systemScreenClosed(); model.controller.message(R.string.capture_no_picker) }
    }

    override fun typingWords(typing: Boolean) = security.typingWords(typing)

    override fun wordsOnScreen(shown: Boolean) = security.wordsOnScreen(shown)

    /** The person read why and said continue: Android's dialog, its access page, or (when it will not ask again) the advice for settings. */
    override fun onNeedsPermission(source: CaptureSource) {
        if (source == CaptureSource.VOICE) { askMicrophone(); return } // asked at the first tap of the microphone, not by the switch
        val stage = model.sources.stageOf(source)
        val permission = SourceAccess.permission(source, stage)
        val askedBefore = permission != null && (engram.prefs.asked(permission) || (source == CaptureSource.SCREENSHOT && engram.prefs.photoAccessAsked))
        val canAskAgain = permission == null || SourceAccess.permissions(source, stage).any { ActivityCompat.shouldShowRequestPermissionRationale(this, it) }
        perform(source, model.sources.accept(source, askedBefore, canAskAgain))
    }

    override fun perform(source: CaptureSource, action: FlowAction) {
        when (action) {
            FlowAction.NONE -> Unit
            FlowAction.REQUEST_RUNTIME -> {
                val stage = model.sources.stageOf(source)
                val permission = SourceAccess.permission(source, stage) ?: return
                if (SourceAccess.stageGranted(this, source, stage)) { model.sources.permissionResult(source, true, true); return }
                engram.prefs.markAsked(permission)
                if (source == CaptureSource.SCREENSHOT) engram.prefs.photoAccessAsked = true
                when {
                    source == CaptureSource.CALENDAR -> calendarAccess.launch(permission)
                    source == CaptureSource.CALL_LOG -> callLogAccess.launch(permission)
                    source == CaptureSource.PLACES && stage == SourceAccess.STAGE_BACKGROUND -> backgroundLocationAccess.launch(permission)
                    source == CaptureSource.PLACES -> locationAccess.launch(SourceAccess.permissions(source, stage))
                    else -> photoAccess.launch(permission)
                }
            }
            FlowAction.OPEN_ACCESS_SETTINGS -> {
                // the listener has to be enabled for Android's page to list it; it does nothing while the source is off
                runCatching { NotificationAccess.setListening(this, true) }
                if (NotificationAccess.settingsIntents(this).none { runCatching { startActivity(it) }.isSuccess }) startActivity(Intent(Settings.ACTION_SETTINGS))
            }
            FlowAction.OPEN_APP_DETAILS -> openAppSettings()
        }
    }

    /** Opens the meeting recorder's microphone request (D451): the same flow as the voice mic, but the answer goes to the meeting recorder. */
    override fun onNeedsMeetingPermission() = askMicrophone(model.controller.meetings)

    private fun askMicrophone(voice: VoiceNotes = model.controller.voiceNotes) {
        model.micForMeeting = voice === model.controller.meetings
        val permission = Manifest.permission.RECORD_AUDIO
        when {
            MicSource.hasPermission(this) -> voice.permissionResult(true, false)
            engram.prefs.micAccessAsked && !ActivityCompat.shouldShowRequestPermissionRationale(this, permission) -> voice.needsSettings()
            else -> { engram.prefs.micAccessAsked = true; micAccess.launch(permission) }
        }
    }

    override fun pickModelFile(modelId: String) {
        model.controller.models.picking = modelId
        // ONNX files have no registered type, so every file is offered; the import checks what it is
        try { modelFile.launch(arrayOf("*/*")) } catch (_: android.content.ActivityNotFoundException) {
            model.controller.models.picking = null
            model.controller.message(R.string.models_no_picker)
        }
    }

    override fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        try { startActivity(intent) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
}
