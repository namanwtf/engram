package io.github.namanwtf.engram.capture

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import io.github.namanwtf.engram.core.model.CaptureSource

/**
 * What an app shortcut asks for (D292). [ShortcutActivity] is exported (a launcher opens it), so any app can start it with any
 * intent: all that is read is one string extra, [EXTRA_MODE], which must be exactly a [QuickMode]'s name. Nothing else of the intent
 * (its data, clip, other extras, flags) is read or passed on.
 */
object ShortcutRequest {
    const val EXTRA_MODE = "mode"

    /** The mode in [value], the extra as it was read: only a [String] naming a mode exactly. */
    fun parse(value: Any?): QuickMode? = (value as? String)?.let(QuickMode::parse)

    /**
     * The mode [intent] asks for, or null. Reading an extra unpacks every extra of the intent, and another app may have put in one
     * that cannot be unpacked here: that is no mode, never a crash.
     */
    fun modeOf(intent: Intent?): QuickMode? = runCatching { parse(intent?.getStringExtra(EXTRA_MODE)) }.getOrNull()
}

/**
 * The door of the app shortcuts (Note, Record, Picture, D293): it opens the capture pill ([QuickCaptureActivity], not exported) with a
 * new intent that carries the mode and nothing of the one it was given, then goes away. It has no window of its own.
 */
class ShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = ShortcutRequest.modeOf(intent)
        if (mode != null) runCatching { startActivity(QuickCaptureActivity.intent(this, mode, CaptureSource.MANUAL)) }
        finish()
    }
}
