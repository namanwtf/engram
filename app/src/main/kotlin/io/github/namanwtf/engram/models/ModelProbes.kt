package io.github.namanwtf.engram.models

import android.content.Context
import io.github.namanwtf.engram.core.ocr.ModelProbe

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
    fun remove(storedName: String) { p.edit().remove(storedName).apply() }

    companion object {
        private const val FILE = "model_probes"
        fun clear(context: Context) { context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().commit() }
    }
}
