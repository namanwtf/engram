package io.github.namanwtf.engram

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.EngramHost
import io.github.namanwtf.engram.ui.EngramRoot

/**
 * The one screen of the app. A FragmentActivity because the biometric prompt needs one. Everything it shows is behind FLAG_SECURE, so
 * the recents thumbnail is blank and screenshots and screen recording are blocked.
 */
class MainActivity : FragmentActivity(), EngramHost {
    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { EngramRoot(activity = this, host = this) }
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

    /** A source that needs a system permission was just switched on. The guided permission flows are not part of this screen set yet. */
    override fun onNeedsPermission(source: CaptureSource) = Unit
}
