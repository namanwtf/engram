package io.github.namanwtf.engram.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle

/**
 * The backup words on the clipboard (D100). They are marked sensitive on every Android version (13 and up keep them out of the
 * clipboard preview; keyboards that read the extra keep them out of their suggestions), and cleared after a minute, but only while the
 * clipboard still holds Engram's clip: something the person copied since is left alone. Android does not let an app look at the
 * clipboard while it is in the background; then Engram cannot tell whose clip it is, and clears it the next time it is in front, if it
 * is still Engram's.
 */
object SensitiveClip {
    const val LABEL = "engram-backup-words"
    /** ClipDescription.EXTRA_IS_SENSITIVE, by name, so it is set below Android 13 as well. */
    const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    const val CLEAR_AFTER_MS = 60_000L

    enum class Verdict { OURS, NOT_OURS, UNKNOWN }

    /**
     * Whose clip is on the clipboard. [label] is the label Android reports, null when it reports none; [inFront] whether Engram has the
     * focus, so that Android answers truthfully (in front, null means nothing Engram put there).
     */
    fun verdict(label: String?, inFront: Boolean): Verdict = when {
        label == LABEL -> Verdict.OURS
        label != null || inFront -> Verdict.NOT_OURS
        else -> Verdict.UNKNOWN
    }

    /** Whether Engram's window has the focus (set by the Activity). */
    @Volatile var inFront = false

    /** The minute is over and Engram could not look: clear at the next focus if the clip is still Engram's. */
    @Volatile private var clearDue = false
    @Volatile private var copied = false

    fun copy(context: Context, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(LABEL, text)
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        cm.setPrimaryClip(clip)
        copied = true
        clearDue = false
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ tryClear(app) }, CLEAR_AFTER_MS)
    }

    /** Engram has the focus again: a clear that was put off is done now, if the clip is still Engram's. */
    fun onFocus(context: Context) { if (clearDue) tryClear(context) }

    private fun tryClear(context: Context) {
        if (!copied) return
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val label = runCatching { cm.primaryClipDescription?.label?.toString() }.getOrNull()
        when (verdict(label, inFront)) {
            Verdict.OURS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { cm.clearPrimaryClip() }
                else runCatching { cm.setPrimaryClip(ClipData.newPlainText("", "")) }
                copied = false; clearDue = false
            }
            Verdict.NOT_OURS -> { copied = false; clearDue = false }
            Verdict.UNKNOWN -> clearDue = true
        }
    }
}
