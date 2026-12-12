package io.github.namanwtf.engram

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import io.github.namanwtf.engram.capture.NotificationAccess
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.EngramHost
import io.github.namanwtf.engram.ui.EngramRoot
import io.github.namanwtf.engram.ui.common.hardenAgainstOverlays
import io.github.namanwtf.engram.ui.state.FlowAction
import io.github.namanwtf.engram.ui.state.MainViewModel
import io.github.namanwtf.engram.voice.MicSource

/**
 * The one screen of the app. A FragmentActivity because the biometric prompt needs one. Everything it shows is behind FLAG_SECURE, so
 * the recents thumbnail is blank and screenshots and screen recording are blocked. It ignores touches while another window covers it and
 * asks Android to hide overlay windows (API 31+), since its Privacy screen confirms things other apps asked for.
 */
class MainActivity : FragmentActivity(), EngramHost {
    private val model by lazy { ViewModelProvider(this)[MainViewModel::class.java] }

    // registered while the Activity is created, so an answer that arrives after a rotation or a fold finds its way back
    private val photoAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> runtimeAnswer(CaptureSource.SCREENSHOT, granted) }
    private val calendarAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> runtimeAnswer(CaptureSource.CALENDAR, granted) }

    private fun runtimeAnswer(source: CaptureSource, granted: Boolean) {
        val permission = SourceAccess.permission(source) ?: return
        model.sources.permissionResult(source, granted, canAskAgain = ActivityCompat.shouldShowRequestPermissionRationale(this, permission))
    }

    private val micAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val permanent = !granted && !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
        model.controller.voiceNotes.permissionResult(granted, permanent)
    }

    // the system file picker for a model file: Android grants read access to the one file picked, no storage permission is needed
    private val modelFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> model.controller.models.picked(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { EngramRoot(activity = this, host = this) }
        // the Privacy screen has buttons that confirm other apps' requests (forget, card actions): a window drawn on top must not be able to tap them
        window.hardenAgainstOverlays()
    }

    override fun onStart() {
        super.onStart()
        engram.onReturned()
    }

    override fun onStop() {
        super.onStop()
        // folding, unfolding or rotating recreates the Activity: that is not leaving the app
        if (!isChangingConfigurations) {
            model.controller.voiceNotes.stopAndSave() // the microphone is used only while the sheet is on screen
            engram.onLeft()
        }
    }

    override fun onResume() {
        super.onResume()
        model.sources.onHostResumed() // back from Android's settings: look at the access again
    }

    override fun onPause() {
        super.onPause()
        model.sources.onHostLeft()
    }

    /** The person read why and said continue: Android's dialog, its access page, or (when it will not ask again) the advice for settings. */
    override fun onNeedsPermission(source: CaptureSource) {
        if (source == CaptureSource.VOICE) { askMicrophone(); return } // asked at the first tap of the microphone, not by the switch
        val permission = SourceAccess.permission(source)
        val askedBefore = permission != null && (engram.prefs.asked(permission) || (source == CaptureSource.SCREENSHOT && engram.prefs.photoAccessAsked))
        val canAskAgain = permission == null || ActivityCompat.shouldShowRequestPermissionRationale(this, permission)
        perform(source, model.sources.accept(source, askedBefore, canAskAgain))
    }

    override fun perform(source: CaptureSource, action: FlowAction) {
        when (action) {
            FlowAction.NONE -> Unit
            FlowAction.REQUEST_RUNTIME -> {
                val permission = SourceAccess.permission(source) ?: return
                if (SourceAccess.granted(this, source)) { model.sources.permissionResult(source, true, true); return }
                engram.prefs.markAsked(permission)
                if (source == CaptureSource.SCREENSHOT) engram.prefs.photoAccessAsked = true
                (if (source == CaptureSource.CALENDAR) calendarAccess else photoAccess).launch(permission)
            }
            FlowAction.OPEN_ACCESS_SETTINGS -> {
                // the listener has to be enabled for Android's page to list it; it does nothing while the source is off
                runCatching { NotificationAccess.setListening(this, true) }
                if (NotificationAccess.settingsIntents(this).none { runCatching { startActivity(it) }.isSuccess }) startActivity(Intent(Settings.ACTION_SETTINGS))
            }
            FlowAction.OPEN_APP_DETAILS -> openAppSettings()
        }
    }

    private fun askMicrophone() {
        val voice = model.controller.voiceNotes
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
