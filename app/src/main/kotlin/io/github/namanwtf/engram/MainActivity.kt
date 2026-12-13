package io.github.namanwtf.engram

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import io.github.namanwtf.engram.brief.BriefAlarms
import io.github.namanwtf.engram.brief.BriefNotifier
import io.github.namanwtf.engram.ui.state.PendingBrief
import kotlinx.coroutines.Dispatchers
import io.github.namanwtf.engram.remind.Reminders
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import io.github.namanwtf.engram.capture.NotificationAccess
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.EngramHost
import io.github.namanwtf.engram.ui.EngramRoot
import io.github.namanwtf.engram.ui.common.SensitiveClip
import io.github.namanwtf.engram.ui.common.hardenAgainstOverlays
import io.github.namanwtf.engram.ui.state.FlowAction
import io.github.namanwtf.engram.ui.state.MainViewModel
import io.github.namanwtf.engram.voice.MicSource

/**
 * The one screen of the app. A FragmentActivity because the biometric prompt needs one. While "Hide Engram in screenshots and recent
 * apps" is on (the default, D101) everything it shows is behind FLAG_SECURE, so the recents thumbnail is blank and screenshots and screen
 * recording are blocked; the Backup screen lifts it while the words are shown (D100). It ignores touches while another window covers it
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
        model.controller.voiceNotes.permissionResult(granted, permanent)
    }

    // one picture from the system photo picker: no storage permission, Android grants read access to the picture chosen
    private val picture = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        engram.systemScreenClosed()
        if (uri != null) model.controller.pickedPicture.value = uri
    }

    private val notificationAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.controller.notificationAnswer(granted)
    }

    /** The Backup screen shows the words (D100). */
    private val showingWords = MutableStateFlow(false)

    /** Between onPause and onResume (see [onPause]). */
    private var paused = false

    /** A field for typing the backup words is on screen: always secure, whatever the setting (D106). */
    private val typingWords = MutableStateFlow(false)

    // the system file picker for a model file: Android grants read access to the one file picked, no storage permission is needed
    private val modelFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> model.controller.models.picked(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        applySecure(engram.hideInScreenshots.value) // before anything is drawn
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            combine(engram.hideInScreenshots, showingWords, typingWords) { hide, words, typing -> secureFor(hide, words, typing) }
                // while paused the window only ever becomes more secure: the words hidden on pause must not lift it before the recents picture
                .collect { if (!paused || it) applySecure(it) }
        }
        openFromReminder(intent)
        setContent { EngramRoot(activity = this, host = this) }
        // Settings has buttons that confirm other apps' requests (forget, card actions): a window drawn on top must not be able to tap them
        window.hardenAgainstOverlays()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromReminder(intent)
    }

    /** A reminder's notification was tapped: the item opens once the memory is open (the id is all the intent carries). */
    private fun openFromReminder(intent: Intent?) {
        // or a page: the night review's link to the old screenshots (D190)
        io.github.namanwtf.engram.shots.OldScreenshots.pageOf(intent)?.let { page ->
            model.controller.pendingPage.value = page
            intent?.removeExtra(io.github.namanwtf.engram.shots.OldScreenshots.EXTRA_PAGE)
        }
        if (intent?.hasExtra(BriefNotifier.EXTRA_BRIEF) == true) {
            // a brief's notification: only its kind and date travel; the brief of that date is composed once the memory is open
            BriefNotifier.opened(intent)?.let { (kind, date) -> model.controller.pendingBrief.value = PendingBrief(kind.wire, date) }
            intent.removeExtra(BriefNotifier.EXTRA_BRIEF)
            intent.removeExtra(BriefNotifier.EXTRA_BRIEF_DATE)
        }
        val id = intent?.getStringExtra(Reminders.EXTRA_ITEM)?.takeIf { it.isNotBlank() && it.length <= 64 } ?: return
        model.controller.pendingOpen.value = id
        intent.removeExtra(Reminders.EXTRA_ITEM)
    }

    private fun secureFor(hide: Boolean, words: Boolean, typing: Boolean) = (hide && !words) || typing

    private fun applySecure(secure: Boolean) {
        if (secure) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
        paused = false
        // onPause may have made the window secure for the words; back in front, the setting decides again
        applySecure(secureFor(engram.hideInScreenshots.value, showingWords.value, typingWords.value))
        model.sources.onHostResumed() // back from Android's settings: look at the access again
        // notifications may have been allowed meanwhile (or a refused brief left its alarm unarmed): arm the briefs again, off the main thread
        val app = applicationContext
        lifecycleScope.launch(Dispatchers.IO) { BriefAlarms.arm(app) }
    }

    override fun onPause() {
        // leaving while the words are shown: the window is made secure before Android takes the recents picture, whatever the
        // setting, so the picture is blank (below Android 13 there is no other way; 13+ also has setRecentsScreenshotEnabled). The
        // Backup screen hides the words on the same pause.
        paused = true
        if (showingWords.value) applySecure(true)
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

    override fun askNotifications() {
        if (Build.VERSION.SDK_INT < 33 || Reminders.canNotify(this)) { model.controller.notificationAnswer(Reminders.canNotify(this)); return }
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (engram.prefs.asked(permission) && !ActivityCompat.shouldShowRequestPermissionRationale(this, permission)) {
            model.controller.notificationAnswer(false) // Android will not ask again: the screen offers its settings page
            return
        }
        engram.prefs.markAsked(permission)
        notificationAccess.launch(permission)
    }

    override fun typingWords(typing: Boolean) { typingWords.value = typing }

    override fun allowScreenshots(allow: Boolean) {
        showingWords.value = allow
        // the recents thumbnail never shows the words, even when screenshots are allowed (Android 13+)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!allow)
    }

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
