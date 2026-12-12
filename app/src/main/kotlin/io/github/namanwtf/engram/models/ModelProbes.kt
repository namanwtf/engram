package io.github.namanwtf.engram.models

import android.content.Context
import io.github.namanwtf.engram.core.ocr.ModelProbe
import io.github.namanwtf.engram.core.voice.SpeechFit

/**
 * What opening an imported model showed, per stored file name (which contains the file's hash, so a replaced file has no record yet).
 * Plain preferences: these are facts about public files, nothing about the person. Cleared with the models.
 */
class ModelProbes(context: Context) {
    private val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun get(storedName: String): ModelProbe? {
        val v = p.getString(storedName, null) ?: return null
        val parts = v.split('|')
        if (parts.size != 3) return null
        return ModelProbe(parts[0] == "1", parts[1].toIntOrNull(), parts[2].toIntOrNull())
    }

    fun put(storedName: String, probe: ModelProbe) {
        p.edit().putString(storedName, "${if (probe.opened) 1 else 0}|${probe.embeddedTokens ?: ""}|${probe.classes ?: ""}").apply()
    }

    /** Forgets what was learnt about a file (it was removed or imported again): it is opened afresh before OCR uses it. */
    fun remove(storedName: String) {
        val e = p.edit().remove(storedName)
        p.all.keys.filter { it.startsWith(SPEECH) && storedName in it.removePrefix(SPEECH).split(',') }.forEach { e.remove(it) }
        e.apply()
    }

    /**
     * What opening a speech model's files together showed (decisions D83), keyed by their stored names (which carry their hashes), so a
     * new import of any of them starts with no record. Null when they have not been opened together yet.
     */
    fun speech(storedNames: List<String>): SpeechFit? {
        val v = p.getString(speechKey(storedNames), null) ?: return null
        return when {
            v == "ok" -> SpeechFit.Fits
            v.startsWith("mismatch:") -> SpeechFit.Mismatch(v.removePrefix("mismatch:"))
            v.startsWith("unopenable:") -> SpeechFit.Unopenable(v.removePrefix("unopenable:"))
            else -> null
        }
    }

    fun putSpeech(storedNames: List<String>, fit: SpeechFit) {
        val v = when (fit) {
            SpeechFit.Fits -> "ok"
            is SpeechFit.Mismatch -> "mismatch:" + fit.why.take(200)
            is SpeechFit.Unopenable -> "unopenable:" + fit.why.take(200)
        }
        p.edit().putString(speechKey(storedNames), v).apply()
    }

    private fun speechKey(storedNames: List<String>) = SPEECH + storedNames.joinToString(",")

    companion object {
        private const val FILE = "model_probes"
        /** Speech records live in the same file under this prefix; OCR records are keyed by a bare stored name, which never has it. */
        private const val SPEECH = "speech:"
        fun clear(context: Context) { context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().commit() }
    }
}
