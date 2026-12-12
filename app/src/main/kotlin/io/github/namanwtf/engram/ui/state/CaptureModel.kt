package io.github.namanwtf.engram.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The note being typed, shared by the quick field on Home and the capture sheet, so nothing typed is lost when one is closed. Dropped at lock. */
class CaptureModel(private val c: AppController, private val scope: CoroutineScope) {
    var text by mutableStateOf("")
    var saving by mutableStateOf(false)
        private set

    /** The microphone (it lives in the controller, so a recording survives a rotation and is saved even if Engram locks). */
    val voice get() = c.voiceNotes

    fun save(onSaved: () -> Unit = {}) {
        val t = text
        if (t.isBlank() || saving) return
        saving = true
        scope.launch {
            val ok = c.captureNote(t)
            saving = false
            if (ok) { text = ""; onSaved() }
        }
    }
}
