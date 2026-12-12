package io.github.namanwtf.engram.models

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import io.github.namanwtf.engram.core.models.DeviceFit
import io.github.namanwtf.engram.core.models.ModelCatalog
import io.github.namanwtf.engram.core.models.ModelInventory
import io.github.namanwtf.engram.core.models.ModelSpec
import io.github.namanwtf.engram.core.ocr.CtcDictionary
import io.github.namanwtf.engram.core.ocr.OcrReadiness
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.ocr.RecognizerFacts
import java.io.File

/**
 * The model files imported on this phone, for every feature (OCR here; speech and embeddings register their ids in `models.json`).
 *
 * The API other features use is small: [fileFor] gives the checked file of a model id (or null), [usable] says whether the phone may
 * run it, [spec] gives its pin-table entry. Files live in `noBackupFilesDir/models`: never in a backup or a device transfer, removed
 * by "delete the vault", not encrypted (they are public files; see docs/threat-model.md).
 */
class ModelPacks(private val context: Context) {
    val catalog: ModelCatalog = ModelCatalog.builtIn()
    val inventory = ModelInventory(dir(context), catalog)

    fun spec(id: String): ModelSpec? = catalog[id]

    /** The checked file of [id], or null when it is not installed (or damaged, or no longer matches the pin). */
    fun fileFor(id: String): File? = inventory.fileFor(id)

    /** Total RAM and Android version of this phone. */
    fun device(): DeviceFit {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        return DeviceFit(info.totalMem / (1024 * 1024), Build.VERSION.SDK_INT)
    }

    /** True when the phone has enough RAM and a new enough Android for [id]. */
    fun usable(id: String): Boolean = spec(id)?.let { device().fits(it) } ?: false

    // ---- OCR ------------------------------------------------------------------------------------------------------------

    /** What opening each installed OCR model showed (keyed by its stored file name, so a new import starts with no record). */
    val probes = ModelProbes(context)

    sealed interface OcrAvailability {
        /** OCR can run for [scripts]; [unusable] were chosen and installed but cannot be used (shown on the Models screen). */
        data class Ready(val scripts: List<OcrScript>, val unusable: List<OcrScript> = emptyList()) : OcrAvailability
        /** Files to import: the detector, the recognisers, or the dictionary of a recogniser that carries none. */
        data class NeedsModels(val missing: List<String>) : OcrAvailability
        /** Every installed recogniser and its dictionary do not fit together. */
        data class Mismatch(val scripts: List<OcrScript>) : OcrAvailability
        /** ONNX Runtime could not open these files. */
        data class Broken(val ids: List<String>) : OcrAvailability
        /** The phone is below the models' RAM or Android minimum. */
        data class DeviceTooSmall(val needRamMb: Int, val haveRamMb: Long, val needSdk: Int) : OcrAvailability
    }

    fun ocr(scripts: List<OcrScript>): OcrAvailability {
        val det = spec(OCR_DETECTOR) ?: return OcrAvailability.NeedsModels(listOf(OCR_DETECTOR))
        val d = device()
        val wanted = listOf(det) + scripts.mapNotNull { spec(recognizerId(it)) }
        val tooBig = wanted.firstOrNull { !d.fits(it) }
        if (tooBig != null) return OcrAvailability.DeviceTooSmall(wanted.maxOf { it.minRamMb }, d.totalRamMb, wanted.maxOf { it.minSdk })
        val detFile = fileFor(OCR_DETECTOR)
        val facts = scripts.map { s ->
            val rec = fileFor(recognizerId(s))
            RecognizerFacts(s, rec != null, dictionary(s)?.let { it.size - 2 }, rec?.let { probes.get(it.name) })
        }
        return when (val r = OcrReadiness.of(detFile != null, detFile?.let { probes.get(it.name) }, facts, OCR_DETECTOR, ::recognizerId, ::dictionaryId)) {
            is OcrReadiness.Ready -> OcrAvailability.Ready(r.scripts, r.unusable)
            is OcrReadiness.Missing -> OcrAvailability.NeedsModels(r.ids)
            is OcrReadiness.Mismatch -> OcrAvailability.Mismatch(r.scripts)
            is OcrReadiness.Broken -> OcrAvailability.Broken(r.ids)
        }
    }

    private val dictionaries = HashMap<String, CtcDictionary?>()

    /** The imported dictionary of [script], parsed (cached by stored file name); null when none is installed or it cannot be read. */
    fun dictionary(script: OcrScript): CtcDictionary? {
        val f = fileFor(dictionaryId(script)) ?: return null
        synchronized(dictionaries) {
            return dictionaries.getOrPut(f.name) { runCatching { CtcDictionary.parse(f.readBytes().toString(Charsets.UTF_8)) }.getOrNull() }
        }
    }

    /** Opens every installed OCR model that was not opened yet, so the screens can tell whether it fits (a few seconds; off the main thread). */
    fun probeNew() {
        for (id in listOf(OCR_DETECTOR) + OcrScript.entries.map { recognizerId(it) }) {
            val f = fileFor(id) ?: continue
            if (probes.get(f.name) != null) continue
            io.github.namanwtf.engram.ocr.OcrEngine.probe(f)?.let { probes.put(f.name, it) }
        }
    }

    companion object {
        const val OCR_DETECTOR = "ocr-det-ppocrv4"

        fun recognizerId(s: OcrScript) = when (s) {
            OcrScript.LATIN -> "ocr-rec-latin-ppocrv4"
            OcrScript.DEVANAGARI -> "ocr-rec-devanagari-ppocrv3"
        }

        fun dictionaryId(s: OcrScript) = when (s) {
            OcrScript.LATIN -> "ocr-dict-latin"
            OcrScript.DEVANAGARI -> "ocr-dict-devanagari"
        }

        fun dir(context: Context) = File(context.noBackupFilesDir, "models")

        /** Removes every imported model (part of "delete the vault"). Works without the catalog, so it cannot fail on a bad table. */
        fun deleteAll(context: Context) { dir(context).deleteRecursively(); ModelProbes.clear(context) }
    }
}
