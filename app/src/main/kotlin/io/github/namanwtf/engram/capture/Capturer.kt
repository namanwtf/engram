package io.github.namanwtf.engram.capture

import android.content.Context
import android.widget.Toast
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureConsents
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.vault.VaultState

/** One door for every capture that starts outside the main screen. It seals the capture into the inbox, which works while locked. */
object Capturer {
    sealed interface Outcome {
        data object Saved : Outcome
        data object NotSetUp : Outcome
        data object SourceOff : Outcome
        data class Failed(val why: String) : Outcome
    }

    /** Why a capture from [source] would be refused before anything is recorded or typed, or null when it would be kept. */
    fun refusal(context: Context, source: CaptureSource): Outcome? {
        val app = context.engram
        if (app.vault.state.value == VaultState.UNINITIALIZED) return Outcome.NotSetUp
        if (!app.prefs.sourceOn(source.wire, CaptureConsents.defaultFor(source.wire))) return Outcome.SourceOff
        return null
    }

    fun submit(context: Context, capture: NewCapture): Outcome {
        val app = context.engram
        refusal(context, capture.source)?.let { return it }
        if (!allowed(capture, app.prefs::sourceOn)) return Outcome.SourceOff
        return try {
            app.vault.enqueue(capture)
            Outcome.Saved
        } catch (e: Exception) {
            Outcome.Failed(e.javaClass.simpleName)
        }
    }

    /**
     * What the plain copy of the switches lets in: the source's switch and, for a notification, its app's own switch as well (the real
     * consent is checked again when the inbox is opened). [flag] reads one copied switch with its default.
     */
    fun allowed(capture: NewCapture, flag: (key: String, default: Boolean) -> Boolean): Boolean {
        if (!flag(capture.source.wire, CaptureConsents.defaultFor(capture.source.wire))) return false
        if (capture.source == CaptureSource.NOTIFICATION && (capture.app.isNullOrBlank() || !flag("notification:${capture.app}", false))) return false
        return true
    }

    fun toast(context: Context, o: Outcome) {
        val msg = when (o) {
            Outcome.Saved -> R.string.capture_saved
            Outcome.NotSetUp -> R.string.capture_not_set_up
            Outcome.SourceOff -> R.string.capture_source_off
            is Outcome.Failed -> R.string.capture_failed
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    fun now() = System.currentTimeMillis()

}
