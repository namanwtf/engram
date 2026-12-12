package io.github.namanwtf.engram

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
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.EngramHost
import io.github.namanwtf.engram.ui.EngramRoot
import io.github.namanwtf.engram.ui.common.hardenAgainstOverlays
import io.github.namanwtf.engram.ui.state.MainViewModel

/**
 * The one screen of the app. A FragmentActivity because the biometric prompt needs one. Everything it shows is behind FLAG_SECURE, so
 * the recents thumbnail is blank and screenshots and screen recording are blocked. It ignores touches while another window covers it and
 * asks Android to hide overlay windows (API 31+), since its Privacy screen confirms things other apps asked for.
 */
class MainActivity : FragmentActivity(), EngramHost {
    private val model by lazy { ViewModelProvider(this)[MainViewModel::class.java] }

    // registered while the Activity is created, so an answer that arrives after a rotation or a fold finds its way back
    private val photoAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val permanent = !granted && !ActivityCompat.shouldShowRequestPermissionRationale(this, ScreenshotWatcher.permission())
        model.sources.permissionResult(CaptureSource.SCREENSHOT, granted, permanent)
    }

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
        if (!isChangingConfigurations) engram.onLeft()
    }

    /** The person read why and said continue. Only screenshots need a system permission so far (photo access, to read the Screenshots folder). */
    override fun onNeedsPermission(source: CaptureSource) {
        if (source != CaptureSource.SCREENSHOT) return
        val permission = ScreenshotWatcher.permission()
        when {
            ScreenshotWatcher.hasAccess(this) -> model.sources.permissionResult(source, true, false)
            // asked before and Android no longer offers "ask again": its request would return at once without a dialog
            engram.prefs.photoAccessAsked && !ActivityCompat.shouldShowRequestPermissionRationale(this, permission) -> model.sources.needsSettings(source)
            else -> { engram.prefs.photoAccessAsked = true; photoAccess.launch(permission) }
        }
    }

    override fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        try { startActivity(intent) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
}
